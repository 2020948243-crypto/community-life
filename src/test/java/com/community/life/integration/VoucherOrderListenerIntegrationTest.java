package com.community.life.integration;

import com.community.life.dto.MqEnvelope;
import com.community.life.dto.VoucherOrderMessage;
import com.community.life.mq.VoucherOrderListener;
import com.community.life.service.LocalMessageService;
import com.community.life.support.AbstractIntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class VoucherOrderListenerIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private VoucherOrderListener listener;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void onMessage_whenBusinessUniqueIndexConflicts_acksAndMarksConsumed() throws Exception {
        // 先造一条同用户同券的订单，模拟 Redis 已购集合丢失后重复抢到的消息
        jdbc.update("insert into t_voucher_order(voucher_id, user_id, order_no, status) "
                + "values (1, 1, 'VO-EXIST', 'CREATED')");
        String payload = objectMapper.writeValueAsString(
                new VoucherOrderMessage(1L, 1L, "VO-DUP"));
        jdbc.update("insert into t_local_message"
                + "(message_id, topic, payload, status, retry_count, next_retry_time) "
                + "values ('m-dup', ?, ?, 1, 0, now())",
                LocalMessageService.TOPIC_VOUCHER_ORDER, payload);

        String body = objectMapper.writeValueAsString(new MqEnvelope(
                "m-dup", LocalMessageService.TOPIC_VOUCHER_ORDER, payload));
        Channel channel = mock(Channel.class);

        listener.onMessage(body, channel, 11L);

        verify(channel).basicAck(11L, false);
        verify(channel, never()).basicNack(11L, false, false);
        assertThat(voucherOrderCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "select status from t_local_message where message_id = 'm-dup'",
                Integer.class)).isEqualTo(2);
        // 幂等命中后不再扣账面库存
        assertThat(jdbc.queryForObject(
                "select stock from t_voucher where id = 1", Integer.class)).isEqualTo(100);
    }
}
