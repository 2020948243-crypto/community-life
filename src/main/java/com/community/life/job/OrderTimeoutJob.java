package com.community.life.job;

import com.community.life.service.OrderCloseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 超时关单的兜底扫描。
 * <p>
 * 有延时队列为什么还要扫表？
 * Redis 不是可靠的存储：重启丢了 AOF 未落盘的 key、主从切换丢了增量、
 * 或者 offer 时就抛了异常，这些订单就永远不会被关，库存被永久占住。
 * <p>
 * 所以线上关单的标准做法是「双通道」：
 * 延时队列负责准时率（99% 的订单在 30s 后被关），
 * 扫表负责正确性（剩下的 1% 在 1 分钟内被关）。
 * 面试官问「延时队列可靠吗」，这句话就是答案。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutJob {

    private final OrderCloseService closeService;

    @Value("${app.order.timeout-seconds:30}")
    private long timeoutSeconds;

    @Value("${app.order.scan-batch:200}")
    private int scanBatch;

    /**
     * fixedDelay 而不是 fixedRate：
     * fixedRate 是「每 60s 启动一次」，如果这轮扫了 70s，下一轮会立刻开始，任务会堆积；
     * fixedDelay 是「上一轮结束后再等 60s」，天然串行，不会自己压死自己。
     */
    @Scheduled(fixedDelayString = "${app.jobs.scan-interval-ms:60000}",
            initialDelayString = "${app.jobs.scan-initial-delay-ms:60000}")
    public void scanAndClose() {
        try {
            int closed = closeService.closeTimeoutOrders(timeoutSeconds, scanBatch);
            if (closed > 0) {
                log.warn("扫表兜底关闭 {} 笔超时订单（说明延时队列可能漏了消息）", closed);
            }
        } catch (Exception e) {
            // 定时任务抛异常会被 Spring 吞掉（只是打日志），这里显式 catch 是为了
            // 保证下一轮还能继续跑，同时把错误暴露到自己的日志里便于排查
            log.error("超时订单扫描失败", e);
        }
    }
}
