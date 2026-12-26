package com.community.life.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.OrderVO;
import com.community.life.entity.Item;
import com.community.life.entity.ShopOrder;
import com.community.life.enums.OrderStatus;
import com.community.life.mapper.ItemMapper;
import com.community.life.mapper.ItemStockMapper;
import com.community.life.mapper.ShopOrderMapper;
import com.community.life.util.OrderNoGenerator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RDelayedQueue;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

/**
 * 下单。
 * <p>
 * 一条下单链路上有三处并发问题，三处的解法各不相同，这是本项目最值得讲的部分：
 * <p>
 * 1. 库存超卖 —— 条件更新（update ... where stock >= ?），数据库行锁保证原子；
 * 2. 重复下单 —— 客户端幂等键 + 唯一索引 uk_order_idem，应用层判重只是前置优化；
 * 3. 超时关单 —— Redis 延时队列做精准触发，定时扫表做兜底。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {

    private final ShopOrderMapper orderMapper;
    private final ItemMapper itemMapper;
    private final ItemStockMapper stockMapper;
    private final RDelayedQueue<String> orderTimeoutDelayedQueue;

    @Value("${app.order.timeout-seconds:30}")
    private long timeoutSeconds;

    @Transactional(rollbackFor = Exception.class)
    public OrderVO create(CreateOrderRequest req) {
        Long userId = UserContext.getUserId();

        // ---------- 第一道：幂等前置查询 ----------
        // 命中说明这是重放请求（用户连点、网关重发），直接返回上次的结果。
        // 注意这只是「优化」：两个请求同时到达时都会查不到，所以还需要下面那道唯一索引。
        ShopOrder existed = orderMapper.selectByIdemKey(userId, req.getIdemKey());
        if (existed != null) {
            log.info("幂等命中，userId={}, idemKey={}", userId, req.getIdemKey());
            return OrderVO.of(existed);
        }

        Item item = itemMapper.selectById(req.getItemId());
        if (item == null || item.getStatus() == null || item.getStatus() != 1) {
            throw new BizException(400, "商品不存在或已下架");
        }

        // ---------- 第二道：条件更新扣库存 ----------
        int affected = stockMapper.deduct(item.getId(), req.getQuantity());
        if (affected == 0) {
            // 返回 0 只有两种可能：库存不够，或者商品没有库存记录。
            // 对调用方来说都是「买不到」，不需要区分。
            throw new BizException(400, "库存不足");
        }

        ShopOrder order = new ShopOrder();
        order.setOrderNo(OrderNoGenerator.shopOrderNo());
        order.setIdemKey(req.getIdemKey());
        order.setUserId(userId);
        order.setShopId(item.getShopId());
        order.setItemId(item.getId());
        order.setQuantity(req.getQuantity());
        order.setAmountInCent(item.getPriceInCent() * req.getQuantity());
        order.setStatus(OrderStatus.CREATED.name());
        // 显式赋值而不是靠 DB 的 default current_timestamp：
        // MyBatis-Plus 插入时字段为 null 就不会出现在 SQL 里，DB 默认值会生效，
        // 但返回给前端的 VO 里 createTime 就是 null 了。显式赋值两边都省事。
        order.setCreateTime(LocalDateTime.now());

        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 两个并发请求都通过了前置查询，第二个撞上 uk_order_idem。
            //
            // 这里【不能】吞掉异常返回已有订单：本方法在事务里，正常返回就意味着提交，
            // 而上面已经扣过一次库存，结果就是「库存扣了两次、订单只有一条」。
            // 正确做法是抛出去让事务回滚，由客户端重试；重试会命中第一道前置查询，
            // 直接拿到第一次的结果。幂等最终是靠「回滚 + 重试」收敛的，不是靠 catch。
            log.warn("唯一索引拦截重复下单，userId={}, idemKey={}", userId, req.getIdemKey());
            throw new BizException(409, "订单正在处理中，请稍后重试");
        }

        // ---------- 第三道：事务提交后再投递延时消息 ----------
        // 如果在这里直接 offer，事务还没提交就把消息发出去了。
        // 一旦事务回滚，消费者会去关一笔根本不存在的订单（或者更糟——
        // 订单号被后来者复用时，关掉别人的单）。
        scheduleCloseAfter(order.getId());
        return OrderVO.of(order);
    }

    /**
     * 注册事务回调，提交成功后才把订单号放进延时队列。
     * 这是「本地事务与外部副作用」的通用解法：
     * 数据库能回滚，Redis / MQ / HTTP 调用不能，所以任何外部副作用都应该排在提交之后。
     */
    private void scheduleCloseAfter(Long orderId) {
        //把调用时机交给Spring的事务管理器
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            enqueue(orderId);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                enqueue(orderId);
            }
        });
    }

    private void enqueue(Long orderId) {
        try {
            orderTimeoutDelayedQueue.offer(String.valueOf(orderId), timeoutSeconds, TimeUnit.SECONDS);
            log.debug("订单 {} 已进入 {}s 延时关单队列", orderId, timeoutSeconds);
        } catch (Exception e) {
            // 投递失败不能让下单失败：用户已经付了钱才是更大的问题。
            // 兜底交给 OrderTimeoutJob 的扫表逻辑（status='CREATED' and create_time < deadline）。
            log.error("延时消息投递失败，交给扫表兜底，orderId={}", orderId, e);
        }
    }

    public OrderVO detail(String orderNo) {
        ShopOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<ShopOrder>().eq(ShopOrder::getOrderNo, orderNo));
        if (order == null) {
            throw new BizException(404, "订单不存在");
        }
        // 越权校验：只能看自己的单。
        // 不做这步就是典型的水平越权（IDOR），面试里问「你怎么防越权」就答这里。
        if (!order.getUserId().equals(UserContext.getUserId())) {
            throw new BizException(403, "无权查看该订单");
        }
        return OrderVO.of(order);
    }

    public void pay(String orderNo) {
        ShopOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<ShopOrder>().eq(ShopOrder::getOrderNo, orderNo));
        if (order == null) {
            throw new BizException(404, "订单不存在");
        }
        int affected = orderMapper.casToPaid(order.getId());
        if (affected == 0) {
            // 0 行受影响有两种含义：已经付过了，或者已经超时关闭了。
            // 都当成「幂等成功」处理，让支付回调可以安全重试。
            log.info("支付回调幂等命中，orderNo={}", orderNo);
        }
    }
}
