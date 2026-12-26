package com.community.life.service;

import com.community.life.entity.ShopOrder;
import com.community.life.enums.OrderStatus;
import com.community.life.mapper.ItemStockMapper;
import com.community.life.mapper.ShopOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 关闭单笔订单的事务边界。
 * <p>
 * 单独成 Bean 的原因：Spring 的 @Transactional 依赖 AOP 代理。
 * 如果 closeIfStillCreated 和 closeTimeoutOrders 写在同一个类里，
 * closeTimeoutOrders 内部的 this.closeIfStillCreated(...) 不经过代理，
 * 事务注解会失效，CAS 更新和库存回滚就变成两条独立提交的语句：
 * CAS 成功、restore 失败时，订单已 CLOSED 却永远不会再被扫到，库存永久丢失。
 * <p>
 * 现在扫表兜底和延时队列两条路径都必须经过这个 Bean，
 * 保证「关单 CAS + 库存回滚」在同一个事务里，失败则整体回滚。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderCloseTxService {

    private final ShopOrderMapper orderMapper;
    private final ItemStockMapper stockMapper;

    @Transactional(rollbackFor = Exception.class)
    public boolean closeIfStillCreated(Long orderId) {
        ShopOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            log.debug("订单 {} 不存在，跳过", orderId);
            return false;
        }

        int affected = orderMapper.casStatus(orderId,
                OrderStatus.CREATED.name(), OrderStatus.CLOSED.name());

        if (affected == 0) {
            // 关键判断：CAS 失败说明订单已经不是 CREATED 了 —— 用户刚付完款，或者已经被关过。
            // 两种情况都不能回滚库存，直接返回。
            log.info("订单 {} 状态已变更，无需关单", orderId);
            return false;
        }

        stockMapper.restore(order.getItemId(), order.getQuantity());
        log.info("订单 {} 超时关闭，库存已回滚 itemId={} qty={}",
                orderId, order.getItemId(), order.getQuantity());
        return true;
    }
}
