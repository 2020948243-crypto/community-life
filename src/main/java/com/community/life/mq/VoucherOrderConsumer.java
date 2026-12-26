package com.community.life.mq;

import com.community.life.dto.VoucherOrderMessage;
import com.community.life.entity.VoucherOrder;
import com.community.life.mapper.VoucherMapper;
import com.community.life.mapper.VoucherOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 秒杀券订单的落库消费者。
 * <p>
 * 这里相当于「MQ 的一个消费者」，只是消息来自本地消息表而不是 Kafka。
 * 换成 Kafka 时这个类基本不用改，只是调用方从「定时扫表」换成「@KafkaListener」。
 * <p>
 * 必须做到幂等：本地消息表只能保证「至少一次」投递，
 * 同一条消息被消费两次是常态（重试、重复投递、消费者重启后重放）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VoucherOrderConsumer {

    private final VoucherOrderMapper voucherOrderMapper;
    private final VoucherMapper voucherMapper;

    @Transactional(rollbackFor = Exception.class)
    public void handle(VoucherOrderMessage msg) {
        VoucherOrder order = new VoucherOrder();
        order.setVoucherId(msg.getVoucherId());
        order.setUserId(msg.getUserId());
        order.setOrderNo(msg.getOrderNo());
        order.setStatus("CREATED");
        order.setCreateTime(java.time.LocalDateTime.now());

        try {
            voucherOrderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 唯一索引拦住了 —— 说明这条消息之前消费过。
            // 这是「幂等成功」而不是失败：直接返回，让调用方把消息标记为已消费。
            //
            // 如果这里抛异常，消息会一直重试到进死信，白白占用资源，
            // 监控上还会报一堆假故障。
            log.info("券单已存在，幂等跳过 voucherId={} userId={}", msg.getVoucherId(), msg.getUserId());
            return;
        }

        int affected = voucherMapper.deductStock(msg.getVoucherId());
        if (affected == 0) {
            // 账面库存扣不动 = Redis 和 DB 对不上（通常是把库存重置过、或者有人直接改库）。
            // 这种情况必须告警：继续跑下去，账面库存会一直是 0 而 Redis 还在放券。
            log.error("账面库存不足，Redis 与 DB 不一致 voucherId={}", msg.getVoucherId());
        }
    }
}
