package com.community.life.dto;

import lombok.Data;

/**
 * 秒杀券订单的异步落库消息体。
 * <p>
 * 它被序列化后写进 t_local_message.payload，
 * 由定时任务投递、消费者执行落库。
 */
@Data
public class VoucherOrderMessage {

    private Long voucherId;
    private Long userId;
    private String orderNo;

    public VoucherOrderMessage() {
    }

    public VoucherOrderMessage(Long voucherId, Long userId, String orderNo) {
        this.voucherId = voucherId;
        this.userId = userId;
        this.orderNo = orderNo;
    }
}
