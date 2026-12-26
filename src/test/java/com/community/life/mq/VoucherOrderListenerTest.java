package com.community.life.mq;

import com.community.life.dto.MqEnvelope;
import com.community.life.dto.VoucherOrderMessage;
import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.service.LocalMessageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VoucherOrderListenerTest {

    @Mock
    private LocalMessageMapper localMessageMapper;

    @Mock
    private VoucherOrderConsumer voucherOrderConsumer;

    @Mock
    private Channel channel;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private VoucherOrderListener listener;

    @BeforeEach
    void setUp() {
        listener = new VoucherOrderListener(localMessageMapper, voucherOrderConsumer, objectMapper);
    }

    @Test
    void onMessage_whenBusinessSucceeds_casToConsumedAndAcks() throws Exception {
        when(localMessageMapper.selectByMessageId("m1")).thenReturn(message(1, 0));
        when(localMessageMapper.casStatusByMessageId(
                "m1", LocalMessage.STATUS_SENT, LocalMessage.STATUS_CONSUMED)).thenReturn(1);

        listener.onMessage(body("m1"), channel, 9L);

        verify(voucherOrderConsumer).handle(any(VoucherOrderMessage.class));
        verify(localMessageMapper).casStatusByMessageId(
                "m1", LocalMessage.STATUS_SENT, LocalMessage.STATUS_CONSUMED);
        verify(channel).basicAck(9L, false);
        verify(channel, never()).basicNack(9L, false, false);
    }

    @Test
    void onMessage_whenBusinessThrows_nacksAndRetriesWithBackoff() throws Exception {
        when(localMessageMapper.selectByMessageId("m1")).thenReturn(message(1, 0));
        doThrow(new RuntimeException("db down"))
                .when(voucherOrderConsumer).handle(any(VoucherOrderMessage.class));

        listener.onMessage(body("m1"), channel, 9L);

        verify(channel).basicNack(9L, false, false);
        verify(channel, never()).basicAck(9L, false);
        verify(localMessageMapper).markRetryByMessageId(eq("m1"), any(LocalDateTime.class));
        verify(localMessageMapper, never()).markDeadByMessageId("m1");
        verify(localMessageMapper, never()).casStatusByMessageId(
                anyString(), anyInt(), anyInt());
    }

    @Test
    void onMessage_whenRetryExhausted_marksDead() throws Exception {
        when(localMessageMapper.selectByMessageId("m1")).thenReturn(message(1, 5));
        doThrow(new RuntimeException("db down"))
                .when(voucherOrderConsumer).handle(any(VoucherOrderMessage.class));

        listener.onMessage(body("m1"), channel, 9L);

        verify(channel).basicNack(9L, false, false);
        verify(localMessageMapper).markDeadByMessageId("m1");
        verify(localMessageMapper, never()).markRetryByMessageId(anyString(), any());
    }

    @Test
    void onMessage_whenAlreadyConsumed_acksWithoutBusinessCall() throws Exception {
        when(localMessageMapper.selectByMessageId("m1")).thenReturn(message(2, 0));

        listener.onMessage(body("m1"), channel, 9L);

        verify(channel).basicAck(9L, false);
        verifyNoInteractions(voucherOrderConsumer);
        verify(localMessageMapper, never()).casStatusByMessageId(
                anyString(), anyInt(), anyInt());
    }

    private LocalMessage message(int status, int retryCount) {
        LocalMessage msg = new LocalMessage();
        msg.setMessageId("m1");
        msg.setTopic(LocalMessageService.TOPIC_VOUCHER_ORDER);
        msg.setStatus(status);
        msg.setRetryCount(retryCount);
        return msg;
    }

    private String body(String messageId) throws Exception {
        String payload = objectMapper.writeValueAsString(
                new VoucherOrderMessage(1L, 1L, "VO-TEST"));
        return objectMapper.writeValueAsString(
                new MqEnvelope(messageId, LocalMessageService.TOPIC_VOUCHER_ORDER, payload));
    }
}
