-- =====================================================================
-- 面向社区用户的生活服务平台 · 表结构（MySQL 8）
--
-- 设计原则：
--   1. 金额一律用 bigint 存「分」，不用 decimal（对账不会有浮点误差）
--   2. 所有唯一性约束落在数据库层，不靠应用层「先查再插」
--   3. 订单状态单向流转，用条件更新（WHERE status=?）保证 CAS
-- =====================================================================

create database if not exists community_life
    default character set utf8mb4
    default collate utf8mb4_general_ci;

use community_life;

drop table if exists t_sign_record;
drop table if exists t_note_like;
drop table if exists t_note;
drop table if exists t_local_message;
drop table if exists t_voucher_order;
drop table if exists t_voucher;
drop table if exists t_shop_order;
drop table if exists t_item_stock;
drop table if exists t_item;
drop table if exists t_shop;
drop table if exists t_user;

-- ---------------------------------------------------------------------
-- 用户（三端角色放在同一张表，用 role 区分）
-- ---------------------------------------------------------------------
create table t_user
(
    id          bigint       not null auto_increment primary key,
    phone       varchar(20)  not null comment '手机号，登录账号',
    nickname    varchar(32)  not null,
    avatar      varchar(255)          default null,
    role        varchar(16)  not null default 'USER' comment 'USER/MERCHANT/ADMIN',
    points      int          not null default 0 comment '签到积分',
    create_time datetime     not null default current_timestamp,
    update_time datetime     not null default current_timestamp on update current_timestamp,
    constraint uk_user_phone unique (phone)
) engine = InnoDB comment '用户';

-- ---------------------------------------------------------------------
-- 店铺（商户入驻，需管理员审核）
-- ---------------------------------------------------------------------
create table t_shop
(
    id          bigint       not null auto_increment primary key,
    merchant_id bigint       not null comment '归属商户 t_user.id',
    name        varchar(64)  not null,
    type_id     int          not null comment '分类：1美食 2生鲜 3日用 4服务',
    address     varchar(255) not null,
    x           double       not null default 0 comment '经度，GEO 用',
    y           double       not null default 0 comment '纬度，GEO 用',
    status      tinyint      not null default 0 comment '0待审核 1正常 2封禁',
    score       int          not null default 0 comment '累计评分',
    create_time datetime     not null default current_timestamp,
    update_time datetime     not null default current_timestamp on update current_timestamp,
    index idx_shop_type (type_id, status),
    index idx_shop_merchant (merchant_id)
) engine = InnoDB comment '店铺';

-- ---------------------------------------------------------------------
-- 商品
-- ---------------------------------------------------------------------
create table t_item
(
    id            bigint       not null auto_increment primary key,
    shop_id       bigint       not null,
    name          varchar(64)  not null,
    price_in_cent bigint       not null comment '单价（分）',
    image         varchar(255)          default null,
    status        tinyint      not null default 1 comment '0下架 1上架',
    create_time   datetime     not null default current_timestamp,
    update_time   datetime     not null default current_timestamp on update current_timestamp,
    index idx_item_shop (shop_id, status)
) engine = InnoDB comment '商品';

-- ---------------------------------------------------------------------
-- 库存
-- 单独成表的原因：库存是高并发写热点，与商品信息（读多写少）分离，
-- 避免商品详情查询被行锁阻塞；同时便于单独做条件更新扣减。
-- ---------------------------------------------------------------------
create table t_item_stock
(
    item_id     bigint   not null primary key,
    stock       int      not null default 0,
    version     int      not null default 0 comment '乐观锁版本号',
    update_time datetime not null default current_timestamp on update current_timestamp,
    constraint ck_stock_non_negative check (stock >= 0)
) engine = InnoDB comment '商品库存';

-- ---------------------------------------------------------------------
-- 订单
-- uk_order_no      : 业务单号唯一，防重复下单的第一道闸
-- uk_order_idem    : (user_id, idem_key) 幂等键，同一请求重放只会落一条
-- idx_close        : 超时关单扫描用（status + create_time）
-- ---------------------------------------------------------------------
create table t_shop_order
(
    id            bigint      not null auto_increment primary key,
    order_no      varchar(40) not null comment '订单号，雪花或日期+序列',
    idem_key      varchar(64) not null comment '客户端幂等键',
    user_id       bigint      not null,
    shop_id       bigint      not null,
    item_id       bigint      not null,
    quantity      int         not null default 1,
    amount_in_cent bigint     not null comment '订单金额（分）',
    status        varchar(20) not null comment 'CREATED/PAID/ACCEPTED/COMPLETED/CANCELLED/CLOSED',
    create_time   datetime    not null default current_timestamp,
    pay_time      datetime             default null,
    accept_time   datetime             default null comment '商户接单时间',
    complete_time datetime             default null comment '商户完成时间',
    close_time    datetime             default null,
    update_time   datetime    not null default current_timestamp on update current_timestamp,
    constraint uk_order_no unique (order_no),
    constraint uk_order_idem unique (user_id, idem_key),
    index idx_order_user (user_id, status),
    index idx_order_close (status, create_time)
) engine = InnoDB comment '商品订单';

-- ---------------------------------------------------------------------
-- 优惠券（秒杀券）
-- ---------------------------------------------------------------------
create table t_voucher
(
    id         bigint      not null auto_increment primary key,
    shop_id    bigint      not null,
    title      varchar(64) not null,
    stock      int         not null default 0 comment '库存，真实扣减在 Redis',
    begin_time datetime    not null,
    end_time   datetime    not null,
    status     tinyint     not null default 1 comment '0停用 1上架',
    create_time datetime   not null default current_timestamp
) engine = InnoDB comment '优惠券';

-- ---------------------------------------------------------------------
-- 秒杀券订单
-- uk_voucher_user : 一人一单，交给数据库拦，不靠应用判断
-- ---------------------------------------------------------------------
create table t_voucher_order
(
    id          bigint      not null auto_increment primary key,
    voucher_id  bigint      not null,
    user_id     bigint      not null,
    order_no    varchar(40) not null,
    status      varchar(20) not null default 'CREATED' comment 'CREATED/PAID/CANCELLED',
    create_time datetime    not null default current_timestamp,
    constraint uk_voucher_order_no unique (order_no),
    constraint uk_voucher_user unique (voucher_id, user_id)
) engine = InnoDB comment '秒杀券订单';

-- ---------------------------------------------------------------------
-- 本地消息表
-- 与业务写在同一个本地事务里，再由定时任务投递，
-- 解决「业务落库成功但异步消息丢了」的不一致。
-- ---------------------------------------------------------------------
create table t_local_message
(
    id              bigint       not null auto_increment primary key,
    message_id      varchar(64)  not null comment '消息唯一ID，消费端据此幂等',
    topic           varchar(64)  not null,
    payload         text         not null comment '消息体 JSON',
    status          tinyint      not null default 0 comment '0待投递 1已发布到MQ待消费 2已消费 3死信',
    retry_count     int          not null default 0,
    next_retry_time datetime     not null default current_timestamp,
    create_time     datetime     not null default current_timestamp,
    update_time     datetime     not null default current_timestamp on update current_timestamp,
    constraint uk_message_id unique (message_id),
    index idx_msg_retry (status, next_retry_time)
) engine = InnoDB comment '本地消息表';

-- ---------------------------------------------------------------------
-- 社区笔记
-- ---------------------------------------------------------------------
create table t_note
(
    id          bigint       not null auto_increment primary key,
    user_id     bigint       not null comment '作者 t_user.id',
    title       varchar(100) not null,
    content     text         not null,
    images      varchar(1000) default null comment '图片 URL 数组 JSON',
    like_count  int          not null default 0,
    status      tinyint      not null default 1 comment '0删除 1正常',
    create_time datetime     not null default current_timestamp,
    update_time datetime     not null default current_timestamp on update current_timestamp,
    index idx_note_user (user_id, id),
    index idx_note_list (status, id)
) engine = InnoDB comment '社区笔记';

create table t_note_like
(
    id          bigint   not null auto_increment primary key,
    note_id     bigint   not null,
    user_id     bigint   not null,
    create_time datetime not null default current_timestamp,
    constraint uk_note_like unique (note_id, user_id),
    index idx_note_like_user (user_id)
) engine = InnoDB comment '笔记点赞';

-- ---------------------------------------------------------------------
-- 每日签到记录
-- uk_sign_user_date : 同一用户同一天只能签到一次，交给数据库拦
-- ---------------------------------------------------------------------
create table t_sign_record
(
    id          bigint   not null auto_increment primary key,
    user_id     bigint   not null,
    sign_date   date     not null,
    reward      int      not null default 0 comment '本次获得积分',
    create_time datetime not null default current_timestamp,
    constraint uk_sign_user_date unique (user_id, sign_date)
) engine = InnoDB comment '每日签到记录';

-- =====================================================================
-- 演示数据
-- =====================================================================
insert into t_user (phone, nickname, role, points)
values ('13800000001', '张三', 'USER', 0),
       ('13800000002', '李四', 'USER', 0),
       ('13900000001', '王掌柜', 'MERCHANT', 0),
       ('13700000001', '平台管理员', 'ADMIN', 0);

insert into t_shop (merchant_id, name, type_id, address, x, y, status, score)
values (3, '老王生鲜', 2, '天津市南开区卫津路 92 号', 117.17, 39.10, 1, 120),
       (3, '楼下便利店', 3, '天津市南开区卫津路 94 号', 117.18, 39.11, 1, 88);

insert into t_item (shop_id, name, price_in_cent, status)
values (1, '本地草莓 500g', 2990, 1),
       (1, '有机鸡蛋 10 枚', 1590, 1),
       (1, '现杀草鱼 1 条', 3580, 1),
       (2, '矿泉水 550ml', 200, 1),
       (2, '抽纸 3 包', 990, 1);

insert into t_item_stock (item_id, stock)
values (1, 100),
       (2, 100),
       (3, 50),
       (4, 500),
       (5, 200);

insert into t_voucher (shop_id, title, stock, begin_time, end_time, status)
values (1, '满 30 减 10 券', 100, '2026-01-01 00:00:00', '2027-12-31 23:59:59', 1);

insert into t_note (user_id, title, content, images)
values (1, '周末社区市集分享', '今天去社区市集买了新鲜草莓，摊主还送了小葱，邻里氛围很好。', '["https://example.com/note-1.jpg"]'),
       (2, '楼下新开的便利店', '小区门口新开了一家 24 小时便利店，晚上买水很方便。', null);
