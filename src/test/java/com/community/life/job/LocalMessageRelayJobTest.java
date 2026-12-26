package com.community.life.job;

import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.mq.VoucherOrderPublisher;
import com.community.life.service.LocalMessageService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LocalMessageRelayJobTest {

    @Mock
    private LocalMessageMapper localMessageMapper;

    @Mock
    private VoucherOrderPublisher voucherOrderPublisher;

    @InjectMocks
    private LocalMessageRelayJob relayJob;

    @Test
    void relay_whenPublishConfirmed_keepsSentStatus() {
        LocalMessage msg = message(LocalMessageService.TOPIC_VOUCHER_ORDER, 0);
        when(localMessageMapper.selectPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(msg));
        when(localMessageMapper.casStatus(1L, LocalMessage.STATUS_PENDING,
                LocalMessage.STATUS_SENT)).thenReturn(1);
        when(voucherOrderPublisher.publish(msg)).thenReturn(true);

        relayJob.relay();

        verify(voucherOrderPublisher).publish(msg);
        verify(localMessageMapper, never()).markRetryByMessageId(anyString(), any());
        verify(localMessageMapper, never()).markDeadByMessageId(anyString());
        // 发布成功保持 SENT，等消费端推进到 CONSUMED
        verify(localMessageMapper, never()).casStatusByMessageId(anyString(), anyInt(), anyInt());
    }

    @Test
    void relay_whenPublishFails_retriesWithBackoff() {
        LocalMessage msg = message(LocalMessageService.TOPIC_VOUCHER_ORDER, 2);
        when(localMessageMapper.selectPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(msg));
        when(localMessageMapper.casStatus(1L, LocalMessage.STATUS_PENDING,
                LocalMessage.STATUS_SENT)).thenReturn(1);
        when(voucherOrderPublisher.publish(msg)).thenReturn(false);

        relayJob.relay();

        verify(localMessageMapper).markRetryByMessageId(eq("m1"), any(LocalDateTime.class));
        verify(localMessageMapper, never()).markDeadByMessageId(anyString());
    }

    @Test
    void relay_whenRetryExhausted_marksDead() {
        LocalMessage msg = message(LocalMessageService.TOPIC_VOUCHER_ORDER,
                LocalMessageService.MAX_RETRY);
        when(localMessageMapper.selectPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(msg));
        when(localMessageMapper.casStatus(1L, LocalMessage.STATUS_PENDING,
                LocalMessage.STATUS_SENT)).thenReturn(1);
        when(voucherOrderPublisher.publish(msg)).thenReturn(false);

        relayJob.relay();

        verify(localMessageMapper).markDeadByMessageId("m1");
        verify(localMessageMapper, never()).markRetryByMessageId(anyString(), any());
    }

    @Test
    void relay_whenUnknownTopic_dropsAndMarksConsumed() {
        LocalMessage msg = message("unknown.topic", 0);
        when(localMessageMapper.selectPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(msg));
        when(localMessageMapper.casStatus(1L, LocalMessage.STATUS_PENDING,
                LocalMessage.STATUS_SENT)).thenReturn(1);

        relayJob.relay();

        verifyNoInteractions(voucherOrderPublisher);
        verify(localMessageMapper).casStatusByMessageId(
                "m1", LocalMessage.STATUS_SENT, LocalMessage.STATUS_CONSUMED);
    }

    @Test
    void relay_whenClaimFails_skipsPublish() {
        LocalMessage msg = message(LocalMessageService.TOPIC_VOUCHER_ORDER, 0);
        when(localMessageMapper.selectPending(any(LocalDateTime.class), eq(100)))
                .thenReturn(List.of(msg));
        when(localMessageMapper.casStatus(1L, LocalMessage.STATUS_PENDING,
                LocalMessage.STATUS_SENT)).thenReturn(0);

        relayJob.relay();

        verifyNoInteractions(voucherOrderPublisher);
        verify(localMessageMapper, never()).markRetryByMessageId(anyString(), any());
        verify(localMessageMapper, never()).markDeadByMessageId(anyString());
    }

    private LocalMessage message(String topic, int retryCount) {
        LocalMessage msg = new LocalMessage();
        msg.setId(1L);
        msg.setMessageId("m1");
        msg.setTopic(topic);
        msg.setPayload("{}");
        msg.setStatus(LocalMessage.STATUS_PENDING);
        msg.setRetryCount(retryCount);
        return msg;
    }
}
