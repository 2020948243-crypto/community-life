package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 秒杀券订单。
 * <p>
 * 唯一索引 uk_voucher_user(voucher_id, user_id) 是「一人一单」的最终裁判。
 * Redis 的 set 只拦得住正常流量，拦不住：缓存被清、Redis 重启、消息重投。
 * 所以真正的一致性要落在这条唯一索引上 —— 应用层判重永远只是优化，不是保证。
 */
@Data
@TableName("t_voucher_order")
public class VoucherOrder implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long voucherId;
    private Long userId;
    private String orderNo;

    /** CREATED / PAID / CANCELLED */
    private String status;

    private LocalDateTime createTime;
}
