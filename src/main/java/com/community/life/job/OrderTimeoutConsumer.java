package com.community.life.job;

import com.community.life.service.OrderCloseService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * 延时队列消费端。
 * <p>
 * 用 JDK 21 的虚拟线程：这个线程 99% 的时间都在 take() 上阻塞，
 * 平台线程被阻塞会一直占着 1MB 栈和内核线程，虚拟线程几乎不占资源。
 * 这不是炫技 —— 后面要按不同业务开十几条这类「等消息」的循环，
 * 虚拟线程让它们的成本可以忽略。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderTimeoutConsumer {

    private final RBlockingQueue<String> orderTimeoutQueue;
    private final OrderCloseService closeService;
    private final RedissonClient redissonClient;

    @PostConstruct
    public void start() {
        Thread.ofVirtual()
                .name("order-timeout-consumer")
                .start(this::loop);
        log.info("延时关单消费者已启动");
    }

    private void loop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                // take() 是阻塞的，队列空的时候线程挂起，不消耗 CPU。
                // 不要写成 while(true) + poll()：空转会把一个核跑满。
                String orderId = orderTimeoutQueue.take();
                closeService.closeIfStillCreated(Long.valueOf(orderId));
            } catch (InterruptedException e) {
                // 恢复中断标记再退出，否则上层拿不到「被中断」这个信息
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                // 应用关闭时 Redisson 已 shutdown，take() 会立刻抛异常。
                // 不在这里退出的话，catch 会以每秒上万次的速度空转刷 ERROR 日志
                // （压测时实测 8 秒刷了 55 万行），把关闭流程卡死。
                if (redissonClient.isShutdown() || Thread.currentThread().isInterrupted()) {
                    return;
                }
                // 单条消息处理失败不能退出循环，否则整个消费者就死了，
                // 后续所有订单都不会被关。这是消费端最常见的事故。
                log.error("延时关单消息处理失败", e);
            }
        }
    }
}
