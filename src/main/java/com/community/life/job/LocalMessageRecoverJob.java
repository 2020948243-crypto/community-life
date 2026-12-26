package com.community.life.job;

import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.service.LocalMessageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 卡住消息的回收任务。
 * <p>
 * 消息被发布到 MQ 后状态是 1（SENT），正常应由消费端推进到 2（CONSUMED）。
 * 如果消费者进程挂掉、消息在 MQ 中丢失、nack 后状态没回写，记录会永远停在 1。
 * 这里把「sent 后超过 60 秒仍未消费」的消息重新放回待投递，交给 LocalMessageRelayJob 再发布；
 * 重复投递由消费端幂等兜住。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalMessageRecoverJob {

    private static final int BATCH = 100;
    private static final long STUCK_SECONDS = 60;

    private final LocalMessageMapper localMessageMapper;

    @Scheduled(fixedDelayString = "${app.jobs.recover-interval-ms:60000}",
            initialDelayString = "${app.jobs.recover-initial-delay-ms:60000}")
    public void recover() {
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(STUCK_SECONDS);
        List<LocalMessage> stuck = localMessageMapper.selectStuckSent(deadline, BATCH);
        if (stuck.isEmpty()) {
            return;
        }

        for (LocalMessage msg : stuck) {
            try {
                int retry = msg.getRetryCount() == null ? 0 : msg.getRetryCount();
                if (retry + 1 > LocalMessageService.MAX_RETRY) {
                    localMessageMapper.markDeadByMessageId(msg.getMessageId());
                    log.error("卡住消息重试超限进入死信 messageId={}", msg.getMessageId());
                } else {
                    long backoffSeconds = 1L << retry;
                    localMessageMapper.markRetryByMessageId(
                            msg.getMessageId(), LocalDateTime.now().plusSeconds(backoffSeconds));
                    log.warn("回收卡住消息 messageId={} {}s 后重新投递",
                            msg.getMessageId(), backoffSeconds);
                }
            } catch (Exception e) {
                log.error("回收卡住消息失败 messageId={}", msg.getMessageId(), e);
            }
        }
    }
}
