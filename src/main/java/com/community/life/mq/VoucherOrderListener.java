package com.community.life.mq;

import com.community.life.config.RabbitMqConfig;
import com.community.life.dto.MqEnvelope;
import com.community.life.dto.VoucherOrderMessage;
import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.service.LocalMessageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 秒杀券消息消费端（RabbitMQ，手动 ack）。
 * <p>
 * 独立成 Bean，避免和 VoucherOrderConsumer 同类自调用导致 @Transactional 失效。
 * 业务落库仍委托给 {@link VoucherOrderConsumer#handle}，这里只负责：
 * 1. 重复投递判断（status 已是 2 直接 ack）；
 * 2. 业务成功后 CAS 1 -> 2 并 ack；
 * 3. 业务失败时 nack(requeue=false) 到 DLQ，同时把消息表退回待投递按退避重试。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VoucherOrderListener {

    private final LocalMessageMapper localMessageMapper;
    private final VoucherOrderConsumer voucherOrderConsumer;
    private final ObjectMapper objectMapper;

    @RabbitListener(queues = RabbitMqConfig.VOUCHER_ORDER_QUEUE)
    public void onMessage(String body, Channel channel,
                          @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag) {
        MqEnvelope envelope;
        try {
            envelope = objectMapper.readValue(body, MqEnvelope.class);
        } catch (Exception e) {
            // 连信封都解析不了，没有 messageId 可回写，只能 nack 到死信队列留存
            log.error("消息信封解析失败，nack 到死信队列 body={}", body, e);
            nackSafely(channel, deliveryTag);
            return;
        }

        String messageId = envelope.getMessageId();
        try {
            LocalMessage current = messageId == null
                    ? null : localMessageMapper.selectByMessageId(messageId);
            if (current != null
                    && Integer.valueOf(LocalMessage.STATUS_CONSUMED).equals(current.getStatus())) {
                log.info("消息已是已消费状态，重复投递直接 ack messageId={}", messageId);
                ackSafely(channel, deliveryTag);
                return;
            }

            VoucherOrderMessage payload = objectMapper.readValue(
                    envelope.getPayload(), VoucherOrderMessage.class);
            voucherOrderConsumer.handle(payload);

            if (messageId != null) {
                int updated = localMessageMapper.casStatusByMessageId(
                        messageId, LocalMessage.STATUS_SENT, LocalMessage.STATUS_CONSUMED);
                if (updated == 0) {
                    log.warn("消息状态未按预期从 SENT 推进到 CONSUMED messageId={}", messageId);
                }
            }
            ackSafely(channel, deliveryTag);
        } catch (Exception e) {
            // 不向外抛：已经手动 nack，抛出去会触发容器重复 nack
            log.error("秒杀券消息消费失败，nack 到死信队列并按消息表退避重试 messageId={}",
                    messageId, e);
            nackSafely(channel, deliveryTag);
            handleConsumeFailure(messageId);
        }
    }

    /**
     * 消费失败：消息表状态退回待投递并按指数退避重试；超过最大次数直接死信。
     * 注意：重投由 LocalMessageRelayJob 扫描消息表完成，DLQ 只做留存，不自动重投。
     */
    private void handleConsumeFailure(String messageId) {
        if (messageId == null) {
            return;
        }
        try {
            LocalMessage current = localMessageMapper.selectByMessageId(messageId);
            if (current == null) {
                log.warn("消息记录不存在，无法回写重试状态 messageId={}", messageId);
                return;
            }
            int retry = current.getRetryCount() == null ? 0 : current.getRetryCount();
            if (retry + 1 > LocalMessageService.MAX_RETRY) {
                localMessageMapper.markDeadByMessageId(messageId);
                log.error("消息消费重试超限进入死信 messageId={}", messageId);
            } else {
                long backoffSeconds = 1L << retry;
                localMessageMapper.markRetryByMessageId(
                        messageId, LocalDateTime.now().plusSeconds(backoffSeconds));
                log.warn("消息消费失败，{}s 后重新投递 messageId={} retry={}",
                        backoffSeconds, messageId, retry + 1);
            }
        } catch (Exception e) {
            log.error("回写消息重试状态失败 messageId={}", messageId, e);
        }
    }

    private void ackSafely(Channel channel, long deliveryTag) {
        try {
            channel.basicAck(deliveryTag, false);
        } catch (Exception e) {
            // 重复 ack / 连接已关闭（AlreadyClosedException 等）只记日志，不覆盖业务结果
            log.warn("basicAck 失败，可能连接已关闭 deliveryTag={}", deliveryTag, e);
        }
    }

    private void nackSafely(Channel channel, long deliveryTag) {
        try {
            channel.basicNack(deliveryTag, false, false);
        } catch (Exception e) {
            log.warn("basicNack 失败，可能连接已关闭 deliveryTag={}", deliveryTag, e);
        }
    }
}
