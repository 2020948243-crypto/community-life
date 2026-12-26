package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 优惠券（秒杀券）。
 * <p>
 * 这里的 stock 是「账面库存」，只在异步落库时扣减，用于对账；
 * 真正拦流量的库存在 Redis 里，靠 Lua 脚本原子扣减。
 * 两者数量对不上时以 DB 为准，通过定时任务修正 Redis 缓存。
 */
@Data
@TableName("t_voucher")
public class Voucher implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long shopId;
    private String title;

    /** 账面库存 */
    private Integer stock;

    private LocalDateTime beginTime;
    private LocalDateTime endTime;

    /** 0停用 1上架 */
    private Integer status;

    private LocalDateTime createTime;
}
