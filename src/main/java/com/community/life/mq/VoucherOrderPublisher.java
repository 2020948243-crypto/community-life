package com.community.life.mq;

import com.community.life.config.RabbitMqConfig;
import com.community.life.dto.MqEnvelope;
import com.community.life.entity.LocalMessage;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * 秒杀券消息发布器。
 * <p>
 * 只负责把本地消息表里的记录发到 RabbitMQ 并等待 broker confirm；
 * 返回值交给 LocalMessageRelayJob 决定保持 SENT 还是回退重试，这里不向外抛异常。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class VoucherOrderPublisher {

    private static final long CONFIRM_TIMEOUT_SECONDS = 3;

    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;

    /**
     * @return true 仅在 broker 明确 ack 时返回；nack/超时/异常均返回 false
     */
    public boolean publish(LocalMessage msg) {
        try {
            MqEnvelope envelope = new MqEnvelope(
                    msg.getMessageId(), msg.getTopic(), msg.getPayload());
            String json = objectMapper.writeValueAsString(envelope);
            CorrelationData correlationData = new CorrelationData(msg.getMessageId());

            rabbitTemplate.convertAndSend(
                    RabbitMqConfig.VOUCHER_ORDER_EXCHANGE,
                    RabbitMqConfig.VOUCHER_ORDER_ROUTING_KEY,
                    json,
                    correlationData);

            CorrelationData.Confirm confirm = correlationData.getFuture()
                    .get(CONFIRM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (confirm != null && confirm.isAck()) {
                return true;
            }
            log.warn("RabbitMQ 发布未确认 messageId={} ack={} reason={}",
                    msg.getMessageId(),
                    confirm != null && confirm.isAck(),
                    confirm == null ? "null" : confirm.getReason());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("RabbitMQ 发布等待确认被中断 messageId={}", msg.getMessageId(), e);
            return false;
        } catch (Exception e) {
            log.error("RabbitMQ 发布失败 messageId={}", msg.getMessageId(), e);
            return false;
        }
    }
}
