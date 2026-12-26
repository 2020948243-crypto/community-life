package com.community.life.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * RabbitMQ 统一消息信封。
 * <p>
 * payload 保持原 t_local_message.payload 的 JSON 字符串不变，
 * 信封只负责携带 messageId/topic 供消费端做状态回写与幂等。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MqEnvelope {

    private String messageId;
    private String topic;
    private String payload;
}
