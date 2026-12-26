package com.community.life.service;

import com.community.life.entity.ShopOrder;
import com.community.life.mapper.ShopOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 超时关单的两个入口：
 * - Redisson 延时队列（精准，到点触发）；
 * - 定时扫表（兜底，处理 Redis 重启 / 消息丢失）。
 * <p>
 * 真正的事务边界在 {@link OrderCloseTxService}。这里只负责调度和批量扫描，
 * 不能让 this.closeIfStillCreated(...) 在同一个类里自调用，否则 @Transactional 失效。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCloseService {

    private final ShopOrderMapper orderMapper;
    private final OrderCloseTxService closeTxService;

    /**
     * 延时队列入口。委托给独立 Bean，保证事务代理生效。
     */
    public boolean closeIfStillCreated(Long orderId) {
        return closeTxService.closeIfStillCreated(orderId);
    }

    /**
     * 扫表兜底。deadline 比延时队列的触发点再往后留 10 秒，
     * 避免两个通道同时处理同一批订单（虽然 CAS 能兜住，但会多打日志、多一次回滚尝试）。
     */
    public int closeTimeoutOrders(long timeoutSeconds, int batchSize) {
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(timeoutSeconds + 10);
        List<ShopOrder> list = orderMapper.selectTimeoutOrders(deadline, batchSize);
        int closed = 0;
        for (ShopOrder order : list) {
            try {
                if (closeTxService.closeIfStillCreated(order.getId())) {
                    closed++;
                }
            } catch (Exception e) {
                // 单笔失败不能影响整批，否则一条脏数据会让后面的订单永远关不掉
                log.error("关单失败 orderId={}", order.getId(), e);
            }
        }
        return closed;
    }
}
