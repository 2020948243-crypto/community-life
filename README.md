# community-life · 面向社区用户的生活服务平台

一个**单机可跑、零外部服务依赖（除 MySQL/Redis/RabbitMQ）**的本地生活服务平台后端。
把三个真实的高并发场景做透：

| 场景 | 核心问题 | 解法 |
|---|---|---|
| 下单 | 库存超卖、重复下单 | 条件更新扣库存 + 客户端幂等键 + 唯一索引兜底 |
| 超时关单 | 库存被永久占住 | Redisson 延时队列（准时）+ 定时扫表（兜底），CAS 保证只关一次 |
| 秒杀抢券 | 高并发下的一致性 | Lua 原子预扣 + 本地消息表 outbox → RabbitMQ 异步落库（手动 ack + 死信）+ 唯一索引做最终裁判 |

外加**两级缓存**（Caffeine + Redis）、**JWT + RBAC** 权限控制、社区笔记、签到积分、商户商品/库存管理，以及订单状态机（支付 → 接单 → 完成）。

> 设计原则：所有一致性保证都落在**数据库约束**上，应用层的判断只当优化。

---

## 一、技术栈

| 分类 | 选型 | 为什么 |
|---|---|---|
| 框架 | Spring Boot 3.3.5 / JDK 21 | JDK 21 有虚拟线程，消费者线程几乎零成本 |
| 持久层 | MyBatis-Plus 3.5.7 | 单表 CRUD 不用写 XML，复杂 SQL 用注解；比 JPA 更贴国内团队习惯 |
| 缓存 | Redis 7.2 + Caffeine | 两级缓存：进程内挡热点，Redis 做共享层 |
| 锁 / 延时队列 | Redisson 3.32 | 看门狗续期、可重入、延时队列一体，不用自己造 |
| 认证 | jjwt 0.12.5 | 无状态 token，多实例部署不用共享 session |
| 消息 | RabbitMQ 3.13 + Spring AMQP | 秒杀券异步落库的传输层；本地消息表做 outbox，DB 管重试/退避/死信，消费端手动 ack |
| 数据库 | MySQL 8 | 唯一索引、条件更新、行锁，全靠它 |

**没有引入的东西及原因**（面试常问「为什么不用 X」）：
- 不用 Kafka：秒杀异步落库用「本地消息表 outbox + RabbitMQ」——消息表负责持久化、重试、指数退避、死信判断，RabbitMQ 负责传输，消费端手动 ack，失败 nack(requeue=false) 进死信队列。换 Kafka 只需替换 `VoucherOrderPublisher` / `VoucherOrderListener`。
- 不用 Spring Cloud：单机项目上微服务只是把远程调用变成分布式事务，反而更难讲清一致性。
- 不用 `@Version` 乐观锁：库存用「update ... where stock >= ?」一条 SQL 解决，比版本号重试更直接。

---

## 二、目录结构

```
community-life
├── sql/init.sql                  建库建表 + 演示数据（11 张表）
├── docker-compose.yml            只跑 MySQL + Redis + RabbitMQ，应用在 IDE 里跑
└── src/main/java/com/community/life
    ├── annotation/RequireRole    接口级角色声明
    ├── common/                   Result / BizException / 全局异常 / UserContext
    ├── config/                   MyBatis-Plus / Redisson / Caffeine / WebMvc / RabbitMqConfig
    ├── controller/               Auth / Shop / Order / MerchantOrder / Voucher / Note / Sign / Item
    ├── dto/                      请求与响应对象（含 MqEnvelope / NoteVO / SignInVO 等）
    ├── entity/                   User / Shop / Item / ItemStock / ShopOrder / Voucher / VoucherOrder
    │                             LocalMessage / Note / NoteLike / SignRecord
    ├── enums/                    OrderStatus（状态机）/ UserRole
    ├── interceptor/AuthInterceptor   登录 + 角色校验，afterCompletion 清理 ThreadLocal
    ├── job/                      延时队列消费者 / 扫表兜底 / 本地消息投递 / 卡住消息回收
    ├── mapper/                   注解 SQL，条件更新都写在这里
    ├── mq/                       VoucherOrderPublisher / VoucherOrderListener / VoucherOrderConsumer
    ├── service/                  OrderService / OrderCloseService / OrderCloseTxService / VoucherOrderService
    │                             ShopService / ItemService / MerchantOrderService / NoteService / SignService
    └── util/                     JwtUtil / OrderNoGenerator
```

### 接口一览

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/auth/login` | 公开 | 登录拿 JWT |
| GET | `/api/auth/me` | 登录 | 当前用户信息 |
| GET | `/api/shop/{id}` | 公开 | 店铺详情（两级缓存） |
| PUT | `/api/shop/{id}` | MERCHANT/ADMIN + 归属 | 修改店铺（非 ADMIN 只能改自己的店） |
| GET | `/api/shop/{id}/items` | 公开 | 店铺上架商品 + 库存（不加缓存） |
| POST | `/api/item` | MERCHANT/ADMIN + 归属 | 新增商品，同时插入库存行 |
| PUT | `/api/item/{id}` | MERCHANT/ADMIN + 归属 | 修改商品基础信息（不含库存） |
| PUT | `/api/item/{id}/stock` | MERCHANT/ADMIN + 归属 | 绝对值设置库存 |
| POST | `/api/order` | 登录 | 下单（幂等键 + 条件扣库存） |
| GET | `/api/order/{orderNo}` | 登录 + 归属 | 订单详情（含 acceptTime/completeTime） |
| POST | `/api/order/{orderNo}/pay` | 公开（演示） | 模拟支付回调，CAS 幂等 |
| POST | `/api/order/{orderNo}/accept` | MERCHANT/ADMIN + 归属 | 商户接单 PAID → ACCEPTED |
| POST | `/api/order/{orderNo}/complete` | MERCHANT/ADMIN + 归属 | 商户完成 ACCEPTED → COMPLETED |
| GET | `/api/merchant/orders` | MERCHANT/ADMIN | 商户订单列表（游标分页、status 可选） |
| POST | `/api/voucher/{voucherId}/seckill` | 登录 | 抢券（Lua 预扣 + 本地消息表 outbox） |
| POST | `/api/voucher/{voucherId}/warmup` | ADMIN | 预热券库存 |
| GET | `/api/voucher/cache/stats` | ADMIN | Caffeine 本地缓存统计 |
| POST | `/api/note` | 登录 | 发布笔记 |
| GET | `/api/note/list` | 公开 | 笔记游标分页（limit 1~50，默认 10） |
| GET | `/api/note/{id}` | 公开 | 笔记详情（带 liked） |
| DELETE | `/api/note/{id}` | 登录 + 作者/ADMIN | 逻辑删除笔记 |
| POST | `/api/note/{id}/like` | 登录 | 点赞（唯一索引判重，幂等） |
| DELETE | `/api/note/{id}/like` | 登录 | 取消点赞（幂等） |
| POST | `/api/sign/in` | 登录 | 今日签到（5 分/连续 7 天 25 分） |
| GET | `/api/sign/status` | 登录 | 签到状态（连续天数、本月次数、积分） |

---

## 三、快速开始

### 1. 起中间件

```bash
docker compose up -d
docker compose ps          # 等 mysql / redis / rabbitmq 都变成 healthy
```

`sql/init.sql` 会在 MySQL 首次启动时自动执行（建库 + 建表 + 演示数据）。
RabbitMQ 管理台：<http://localhost:15672>，账号 `community` / 密码 `community123`。

> 本地私有配置：`src/main/resources/application-private.yml` 已在 `.gitignore` 中忽略，
> 用于覆盖本机数据库密码等敏感配置；公开仓库默认使用 `docker-compose` 的 `root/root`。
> `application.yml` 通过 `spring.config.import: optional:classpath:application-private.yml` 自动加载本机覆盖文件，不存在时自动跳过。

### 2. 启动应用

```bash
mvn spring-boot:run
# 或 IDEA 里跑 CommunityLifeApplication
```

端口 `8080`。启动日志里应该能看到「延时关单消费者已启动」。

浏览器打开 <http://localhost:8080/> 可以使用内置的最小前端页面（店铺与下单、秒杀、社区笔记、签到、商户订单），无需额外构建或 CORS 配置。

### 3. 登录拿 token

```bash
curl -s -X POST localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"phone":"13800000001","password":"any"}'
```

返回 `data.token`，后续请求带上 `-H "Authorization: Bearer <token>"`。

### 4. 自动化测试（需要 Docker）

Testcontainers 会自动启动临时的 MySQL 8、Redis 7、RabbitMQ 3.13，随机端口，不和本机 `3306/6379/5672` 的中间件冲突：

```bash
mvn test
```

当前共 **61 个用例**：

- **37 个集成测试**：下单幂等/并发不超卖、关单幂等/支付后不关单/扫表事务回滚、秒杀 200 用户抢 100 张 + RabbitMQ 异步落库一致性、消息卡住回收、笔记游标分页/并发点赞/删除鉴权、签到连续天数/并发签到、商品归属/库存对下单的影响、商户接单/完成与并发幂等；
- **24 个单元测试**：幂等分支、唯一索引冲突、Lua 返回值映射、消息落库失败时 Redis 回补、RabbitMQ 消费端手动 ack/nack/退避/死信、发布确认失败重试、订单状态机迁移。

> Docker Engine 29+ 需要 Testcontainers 1.21.x（内置 docker-java 3.4+）；项目已在 `pom.xml` 中显式覆盖版本。

---

## 四、五条链路验证

按顺序跑，每条都在验证一个具体的并发/异常场景。

### 链路 1：正常下单

```bash
curl -s -X POST localhost:8080/api/order \
  -H 'Content-Type: application/json' -H "Authorization: Bearer $TOKEN" \
  -d '{"itemId":1,"quantity":2,"idemKey":"idem-001"}'
```

查库存应看到 `100 -> 98`。

### 链路 2：幂等（重复点击）

同一条命令再跑一次，`idemKey` 不变。

预期：返回**同一个 orderNo**，库存**仍是 98**。
如果库存变成 96，说明幂等没生效。

### 链路 3：超时关单 + 库存回滚

下单后等 `app.order.timeout-seconds`（默认 30 秒），再查订单。

预期：`status` 从 `CREATED` 变成 `CLOSED`，库存加回去。
日志里能看到 `订单 X 超时关闭，库存已回滚`。

**再等 60 秒**（触发扫表兜底），库存不应该再变化 —— 验证关单幂等。

### 链路 4：支付后不被关单

下单后立刻调用：

```bash
curl -s -X POST localhost:8080/api/order/<orderNo>/pay -H "Authorization: Bearer $TOKEN"
```

等过 30 秒查订单：应该是 `PAID`，库存**不回滚**。
这是关单逻辑最容易写错的地方（CAS 失败仍去 restore 就会超卖）。

### 链路 5：秒杀 + 一人一单

```bash
# 管理员预热库存（voucherId=1，库存 100）
curl -s -X POST localhost:8080/api/voucher/1/warmup -H "Authorization: Bearer $ADMIN_TOKEN"

# 用普通用户抢两次
curl -s -X POST localhost:8080/api/voucher/1/seckill -H "Authorization: Bearer $TOKEN"
curl -s -X POST localhost:8080/api/voucher/1/seckill -H "Authorization: Bearer $TOKEN"
```

预期：第一次返回 orderNo，第二次返回「每人限领一张」。
本地消息表每 2 秒投递一次：`t_local_message` → `VoucherOrderPublisher` 发布到 RabbitMQ
`voucher.order.exchange`（routing key `voucher.order.create`）→ `VoucherOrderListener` 手动 ack 消费落库；
查 `t_voucher_order` 应只有一条记录，且 `t_local_message.status = 2`。消费失败会 nack(requeue=false) 进
`voucher.order.create.dlq`，同时消息表状态退回 0 按 1/2/4/8/16 秒退避重试，超 5 次进死信；卡在
status=1 超过 60 秒的消息由 `LocalMessageRecoverJob` 回收重投。

**验证异步落库**：把 Redis 的 `voucher:users:1` 集合删掉再抢，Redis 会放行，
但 DB 的唯一索引 `uk_voucher_user` 会拦住 —— 这就是「应用层判重只是优化」的实证。

---

## 五、压测方案（简历数字的来源）

**必须自己压，不要抄别人的数字。** 面试官会问口径。

### 口径七要素（报数字时一并说明）

| 要素 | 本次取值 |
|---|---|
| 工具 | JMeter 5.6 |
| 并发 | 500 线程，Ramp-up 5s |
| 启动方式 | IDE 内启动（非 jar），JVM 默认参数 |
| 请求量 | 单轮 500 请求，循环 1 次 |
| 数据前提 | `t_voucher.stock = 100`，已执行 warmup |
| 环境 | 本机 Windows 11 / i7-12700H / 16G，MySQL 与 Redis 跑在 Docker |
| 结果 | 记录：平均 RT、P99、成功数、成交单数、Redis 库存最终值 |

### 两个必测对比（简历上的「优化前后」）

**对比 A：直接查库 vs 两级缓存**
1. 注释掉 `ShopService` 的缓存逻辑，压 `GET /api/shop/1`，记录平均 RT 与 P99；
2. 恢复缓存，同参数再压一遍。
3. 同时记录 `cache.stats().hitRate()`（接口：`GET /api/voucher/cache/stats`）。

**对比 B：同步落库 vs Lua + 本地消息表 outbox + RabbitMQ**
1. 把 `VoucherOrderService.seckill` 改成同步 `insert`，压测，记录 RT 与超卖数；
2. 换回异步版本（本地消息表 → RabbitMQ → 手动 ack 消费），同参数再压。
3. 校验：`select count(*) from t_voucher_order` 必须 ≤ 100，且 Redis 剩余库存为 0。

> 判超卖的口径：`count(*) > 初始库存` 就是超卖。
> 只报「没超卖」不够，要报「成交 N 单 / 库存 M，误差 0」。

---

## 六、简历怎么写

三条 bullet，每条都是「机制 + 策略 + 指标」三段式。
**`{}` 里的数字全部要自己压测后填，不能编。**

> - **秒杀一致性**：基于 Redis + Lua 脚本实现库存原子预扣，将 500 并发下的重复下单与超卖拦截在缓存层；配合本地消息表 outbox → RabbitMQ 异步落库（手动 ack + 死信 + 指数退避），最终由唯一索引 `uk_voucher_user` 兜底保证一人一单，实测 500 并发下成交 {N} 单、库存 {M} 张，零超卖。
> - **下单可靠性**：以客户端幂等键 + 联合唯一索引 `(user_id, idem_key)` 实现下单幂等，重复请求直接返回首次结果；库存扣减采用 `update ... where stock >= ?` 条件更新，避免「先查再改」的超卖问题；超时关单使用 Redisson 延时队列精准触发 + 定时扫表兜底，通过状态 CAS 保证关单与库存回滚只执行一次。
> - **缓存与查询性能**：设计 Caffeine + Redis 两级缓存（Cache-Aside），按空值缓存、TTL 随机抖动、分布式锁回源分别应对穿透/雪崩/击穿；店铺详情接口平均 RT 从 {X}ms 降至 {Y}ms，P99 从 {A}ms 降至 {B}ms，本地缓存命中率 {Z}%。

**注意**：第四条「JWT + RBAC」可以加，但技术含量偏低，位置不够就砍掉。
简历上宁可三条写透，也不要四条都写一半 —— 面试官一定会挑一条往下挖。

---

## 七、面试可能被追问的点

1. **为什么库存不用乐观锁 `@Version`？**
   条件更新一条 SQL 搞定判断 + 扣减，比「读出来 → 比版本 → 写回」少一次往返，也没有版本冲突重试。乐观锁适合「内存里改多个字段再整体写回」。
2. **幂等为什么不能只靠应用层先查？**
   两个请求同时到达都会查不到。唯一索引是数据库层的最终裁判，应用层判断只是省一次 insert 的优化。
3. **延时队列可靠吗？**
   不可靠（Redis 重启可能丢 key）。所以有扫表兜底。延时队列负责准时率，扫表负责正确性。
4. **为什么消息表写库和 Redis 扣减不能放在一个事务里？**
   Redis 和 MySQL 是两个资源，没有跨资源的本地事务。所以顺序必须是「先扣 Redis（快、可回滚）→ 再写消息表（持久）」，失败时反向补偿 Redis。
5. **缓存为什么删而不是改？**
   并发下「改缓存」会被旧值覆盖，留下长期脏数据；删除最多让下一个请求多读一次 DB。
6. **`@Transactional` 为什么在同类内部调用会失效？**
   AOP 代理。`this.foo()` 不走代理，事务注解不生效。本项目把消息写入拆成 `LocalMessageService` 就是为了避开这一点。
