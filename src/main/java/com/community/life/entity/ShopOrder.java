package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 商品订单。
 * <p>
 * 注意这里【没有】version 字段：
 * 订单状态机是单向的（CREATED 只能去 PAID / CANCELLED / CLOSED，终态不再回退），
 * 所以直接拿 status 本身做 CAS 条件就够了 —— update ... where id=? and status='CREATED'。
 * 加 version 反而多一层无意义的判断。
 * <p>
 * 反例是库存：stock 是一个会加减的数字，ABA 问题真实存在，那种场景才需要 version。
 */
@Data
@TableName("t_shop_order")
public class ShopOrder implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 业务单号，唯一索引 uk_order_no */
    private String orderNo;

    /** 客户端幂等键，唯一索引 uk_order_idem(user_id, idem_key) 与 orderNo 形成双保险 */
    private String idemKey;

    private Long userId;
    private Long shopId;
    private Long itemId;

    private Integer quantity;

    /** 订单金额，单位分 */
    private Long amountInCent;

    /** CREATED / PAID / ACCEPTED / COMPLETED / CANCELLED / CLOSED，见 OrderStatus */
    private String status;

    private LocalDateTime createTime;
    private LocalDateTime payTime;
    private LocalDateTime acceptTime;
    private LocalDateTime completeTime;
    private LocalDateTime closeTime;
    private LocalDateTime updateTime;
}
