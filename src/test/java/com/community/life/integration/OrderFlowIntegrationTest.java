package com.community.life.integration;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.OrderVO;
import com.community.life.entity.ShopOrder;
import com.community.life.mapper.ShopOrderMapper;
import com.community.life.service.OrderService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderFlowIntegrationTest extends AbstractIntegrationTest {

    private static final long USER_ID = 1L;

    @Autowired
    private OrderService orderService;

    @Autowired
    private ShopOrderMapper orderMapper;

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void create_deductsStockAndPersistsOrder() {
        UserContext.set(USER_ID, "USER");

        OrderVO vo = orderService.create(request("idem-normal", 2));

        assertThat(vo.getOrderNo()).startsWith("PO");
        assertThat(stockOf(1)).isEqualTo(98);

        ShopOrder order = orderMapper.selectOne(
                new LambdaQueryWrapper<ShopOrder>()
                        .eq(ShopOrder::getOrderNo, vo.getOrderNo()));
        assertThat(order).isNotNull();
        assertThat(order.getStatus()).isEqualTo("CREATED");
        assertThat(order.getQuantity()).isEqualTo(2);
        assertThat(order.getAmountInCent()).isEqualTo(2000L);
    }

    @Test
    void create_whenStockNotEnough_writesNothing() {
        UserContext.set(USER_ID, "USER");

        assertThatThrownBy(() -> orderService.create(request("idem-no-stock", 101)))
                .isInstanceOf(BizException.class)
                .hasMessage("库存不足");

        assertThat(stockOf(1)).isEqualTo(100);
        assertThat(orderCount()).isZero();
    }

    @Test
    void create_sameIdemKey_returnsSameOrderAndDeductsOnce() {
        UserContext.set(USER_ID, "USER");

        OrderVO first = orderService.create(request("idem-retry", 2));
        OrderVO second = orderService.create(request("idem-retry", 2));

        assertThat(second.getOrderNo()).isEqualTo(first.getOrderNo());
        assertThat(stockOf(1)).isEqualTo(98);
        assertThat(orderCount()).isEqualTo(1);
    }

    @Test
    void create_concurrentSameIdemKey_onlyOneOrderAndOneDeduction() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    UserContext.set(USER_ID, "USER");
                    try {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            return new Outcome(null,
                                    new IllegalStateException("start latch timeout"));
                        }
                        OrderVO order = orderService.create(
                                request("idem-concurrent-same", 1));
                        return new Outcome(order.getOrderNo(), null);
                    } catch (Exception e) {
                        return new Outcome(null, e);
                    } finally {
                        UserContext.clear();
                    }
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            Set<String> orderNos = new HashSet<>();
            int successes = 0;
            int conflicts = 0;
            for (Future<Outcome> future : futures) {
                Outcome outcome = future.get(30, TimeUnit.SECONDS);
                if (outcome.error() == null) {
                    successes++;
                    orderNos.add(outcome.orderNo());
                } else {
                    assertThat(outcome.error()).isInstanceOf(BizException.class);
                    assertThat(((BizException) outcome.error()).getCode()).isEqualTo(409);
                    conflicts++;
                }
            }

            assertThat(successes + conflicts).isEqualTo(threads);
            assertThat(successes).isGreaterThanOrEqualTo(1);
            // 不管多少线程走了「幂等命中」，拿到的必须是同一个订单号
            assertThat(orderNos).hasSize(1);
            assertThat(orderCount()).isEqualTo(1);
            // 并发失败方的扣库存必须被事务回滚，最终只扣一次
            assertThat(stockOf(1)).isEqualTo(99);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void create_concurrentDifferentIdemKeys_noOversell() throws Exception {
        int threads = 200;
        int initialStock = 100;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                long userId = 1000L + i;
                String idemKey = "idem-diff-" + i;
                futures.add(pool.submit(() -> {
                    UserContext.set(userId, "USER");
                    try {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            return new Outcome(null,
                                    new IllegalStateException("start latch timeout"));
                        }
                        orderService.create(request(idemKey, 1));
                        return new Outcome(null, null);
                    } catch (Exception e) {
                        return new Outcome(null, e);
                    } finally {
                        UserContext.clear();
                    }
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int successes = 0;
            int stockFailures = 0;
            for (Future<Outcome> future : futures) {
                Outcome outcome = future.get(60, TimeUnit.SECONDS);
                if (outcome.error() == null) {
                    successes++;
                } else {
                    assertThat(outcome.error()).isInstanceOf(BizException.class);
                    assertThat(outcome.error()).hasMessage("库存不足");
                    stockFailures++;
                }
            }

            assertThat(successes).isEqualTo(initialStock);
            assertThat(stockFailures).isEqualTo(threads - initialStock);
            assertThat(stockOf(1)).isZero();
            assertThat(orderCount()).isEqualTo(initialStock);
        } finally {
            pool.shutdownNow();
        }
    }

    private CreateOrderRequest request(String idemKey, int quantity) {
        CreateOrderRequest req = new CreateOrderRequest();
        req.setItemId(1L);
        req.setQuantity(quantity);
        req.setIdemKey(idemKey);
        return req;
    }

    private record Outcome(String orderNo, Exception error) {
    }
}
