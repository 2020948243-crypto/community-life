package com.community.life.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.OrderVO;
import com.community.life.entity.ShopOrder;
import com.community.life.mapper.ItemStockMapper;
import com.community.life.mapper.ShopOrderMapper;
import com.community.life.service.OrderCloseService;
import com.community.life.service.OrderService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;

class OrderCloseFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderCloseService closeService;

    @Autowired
    private ShopOrderMapper orderMapper;

    @SpyBean
    private ItemStockMapper stockMapper;

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void close_createdOrder_closesAndRestoresStock() {
        ShopOrder order = createOrder("close-normal", 2);
        assertThat(stockOf(1)).isEqualTo(98);

        boolean closed = closeService.closeIfStillCreated(order.getId());

        assertThat(closed).isTrue();
        assertThat(statusOf(order.getId())).isEqualTo("CLOSED");
        assertThat(stockOf(1)).isEqualTo(100);
    }

    @Test
    void close_twice_restoresStockOnlyOnce() {
        ShopOrder order = createOrder("close-twice", 2);

        assertThat(closeService.closeIfStillCreated(order.getId())).isTrue();
        assertThat(closeService.closeIfStillCreated(order.getId())).isFalse();

        assertThat(stockOf(1)).isEqualTo(100);
        assertThat(statusOf(order.getId())).isEqualTo("CLOSED");
    }

    @Test
    void close_paidOrder_doesNothing() {
        ShopOrder order = createOrder("close-paid", 2);
        UserContext.set(1L, "USER");
        orderService.pay(order.getOrderNo());

        boolean closed = closeService.closeIfStillCreated(order.getId());

        assertThat(closed).isFalse();
        assertThat(statusOf(order.getId())).isEqualTo("PAID");
        // 支付成功，库存绝对不能回滚
        assertThat(stockOf(1)).isEqualTo(98);
    }

    @Test
    void close_concurrent_onlyOneThreadRestoresStock() throws Exception {
        ShopOrder order = createOrder("close-concurrent", 2);
        int threads = 20;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) {
                        return false;
                    }
                    return closeService.closeIfStillCreated(order.getId());
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int closed = 0;
            for (Future<Boolean> future : futures) {
                if (future.get(30, TimeUnit.SECONDS)) {
                    closed++;
                }
            }

            assertThat(closed).isEqualTo(1);
            assertThat(statusOf(order.getId())).isEqualTo("CLOSED");
            assertThat(stockOf(1)).isEqualTo(100);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * P0 回归：扫表路径下 CAS 成功、库存回滚失败时，整个方法必须回滚。
     * <p>
     * 修复前：closeIfStillCreated 被同类内部调用，@Transactional 失效，
     * 订单会停在 CLOSED，而库存永远无法回滚。
     */
    @Test
    void scanPath_whenRestoreFails_rollsBackStatus() {
        ShopOrder order = createOrder("close-restore-fail", 1);
        jdbc.update("update t_shop_order set create_time = now() - interval 10 minute "
                + "where id = ?", order.getId());
        assertThat(stockOf(1)).isEqualTo(99);

        doThrow(new DataAccessResourceFailureException("simulated restore failure"))
                .when(stockMapper).restore(anyLong(), anyInt());

        closeService.closeTimeoutOrders(60, 10);

        // CAS 必须被事务回滚，否则订单永远不会再被扫到，库存就永久丢了
        assertThat(statusOf(order.getId())).isEqualTo("CREATED");
        assertThat(stockOf(1)).isEqualTo(99);
    }

    private ShopOrder createOrder(String idemKey, int quantity) {
        UserContext.set(1L, "USER");
        CreateOrderRequest req = new CreateOrderRequest();
        req.setItemId(1L);
        req.setQuantity(quantity);
        req.setIdemKey(idemKey);
        OrderVO vo = orderService.create(req);

        ShopOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<ShopOrder>()
                        .eq(ShopOrder::getOrderNo, vo.getOrderNo()));
        assertThat(order).isNotNull();
        return order;
    }

    private String statusOf(long orderId) {
        return jdbc.queryForObject(
                "select status from t_shop_order where id = ?", String.class, orderId);
    }
}
