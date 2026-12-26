package com.community.life.job;

import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.mq.VoucherOrderPublisher;
import com.community.life.service.LocalMessageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 本地消息表投递器（outbox relay）。
 * <p>
 * 本地消息表继续作为源数据：重试次数、退避节奏、死信判断都在 DB 里；
 * RabbitMQ 只负责传输。每条消息 CAS 抢占 0 -> 1 后交给 VoucherOrderPublisher 发布，
 * 只有 broker confirm 成功才保持 1（等待消费端推进到 2）；
 * 发布失败退回 0 并按指数退避重试，超过上限进死信。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocalMessageRelayJob {

    private static final int BATCH = 100;

    private final LocalMessageMapper localMessageMapper;
    private final VoucherOrderPublisher voucherOrderPublisher;

    @Scheduled(fixedDelayString = "${app.jobs.relay-interval-ms:2000}",
            initialDelayString = "${app.jobs.relay-initial-delay-ms:5000}")
    public void relay() {
        List<LocalMessage> pending = localMessageMapper.selectPending(LocalDateTime.now(), BATCH);
        if (pending.isEmpty()) {
            return;
        }

        for (LocalMessage msg : pending) {
            // 用 status 的 CAS 抢占这条消息。
            // 多实例部署时，两个实例会同时扫到同一条 —— CAS 只有一个能成功，
            // 另一个拿到 0 行直接跳过。这就是「不带分布式锁的抢单」，
            // 靠的是一条 update 的原子性，比加锁轻量得多。
            int claimed = localMessageMapper.casStatus(
                    msg.getId(), LocalMessage.STATUS_PENDING, LocalMessage.STATUS_SENT);
            if (claimed == 0) {
                continue;
            }

            if (!LocalMessageService.TOPIC_VOUCHER_ORDER.equals(msg.getTopic())) {
                // 未知 topic 直接丢弃并打日志。不要抛异常/重试，
                // 否则会浪费五轮重试；标记已消费防止原地打转。
                log.error("未知消息主题，丢弃 id={} topic={}", msg.getId(), msg.getTopic());
                localMessageMapper.casStatusByMessageId(
                        msg.getMessageId(), LocalMessage.STATUS_SENT, LocalMessage.STATUS_CONSUMED);
                continue;
            }

            boolean published;
            try {
                published = voucherOrderPublisher.publish(msg);
            } catch (Exception e) {
                log.error("RabbitMQ 发布异常 id={} messageId={}", msg.getId(), msg.getMessageId(), e);
                published = false;
            }

            if (published) {
                // 保持 status=1（已发布待消费），由消费端 ack 前推进到 2
                log.debug("消息已发布到 RabbitMQ，等待消费端确认 id={} messageId={}",
                        msg.getId(), msg.getMessageId());
                continue;
            }

            int retry = msg.getRetryCount() == null ? 0 : msg.getRetryCount();
            if (retry >= LocalMessageService.MAX_RETRY) {
                // 进死信，不再自动重试。
                // 一定要有这一步：没有死信的消息系统，一条毒消息会让
                // 整个投递器原地打转，后面的正常消息全被堵住。
                localMessageMapper.markDeadByMessageId(msg.getMessageId());
                log.error("消息发布重试超限进入死信 id={} topic={} retry={}",
                        msg.getId(), msg.getTopic(), retry);
            } else {
                // 指数退避：1s、2s、4s、8s、16s。
                // 下游雪崩的时候，等间隔重试等于帮忙踩一脚。
                long backoffSeconds = 1L << retry;
                localMessageMapper.markRetryByMessageId(
                        msg.getMessageId(), LocalDateTime.now().plusSeconds(backoffSeconds));
                log.warn("消息发布失败，{}s 后重试 id={} retry={}",
                        backoffSeconds, msg.getId(), retry + 1);
            }
        }
    }
}
