package com.community.life.integration;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.MerchantOrderListVO;
import com.community.life.dto.MerchantOrderVO;
import com.community.life.dto.OrderVO;
import com.community.life.service.MerchantOrderService;
import com.community.life.service.OrderService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MerchantOrderFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private OrderService orderService;

    @Autowired
    private MerchantOrderService merchantOrderService;

    @BeforeEach
    void seedSecondMerchant() {
        jdbc.update("insert into t_user(id, phone, nickname, role) "
                + "values (4, '13900000002', '商户B', 'MERCHANT')");
    }

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void pay_accept_complete_andRepeatedCallsAreIdempotent() {
        OrderVO order = createOrder(1L, "state-1");
        pay(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("PAID");

        UserContext.set(2L, "MERCHANT");
        merchantOrderService.accept(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("ACCEPTED");
        assertThat(acceptTimeOf(order.getOrderNo())).isNotNull();

        // 重复接单：幂等成功
        merchantOrderService.accept(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("ACCEPTED");

        merchantOrderService.complete(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("COMPLETED");
        assertThat(completeTimeOf(order.getOrderNo())).isNotNull();

        // 重复完成：幂等成功
        merchantOrderService.complete(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("COMPLETED");

        UserContext.set(1L, "USER");
        OrderVO detail = orderService.detail(order.getOrderNo());
        assertThat(detail.getAcceptTime()).isNotNull();
        assertThat(detail.getCompleteTime()).isNotNull();
    }

    @Test
    void accept_unpaidOrClosedOrder_rejected() {
        OrderVO unpaid = createOrder(1L, "state-unpaid");
        UserContext.set(2L, "MERCHANT");
        assertThatThrownBy(() -> merchantOrderService.accept(unpaid.getOrderNo()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("当前订单状态不能接单");
        assertThat(statusOf(unpaid.getOrderNo())).isEqualTo("CREATED");

        OrderVO closed = createOrder(1L, "state-closed");
        pay(closed.getOrderNo());
        jdbc.update("update t_shop_order set status = 'CLOSED' where order_no = ?",
                closed.getOrderNo());
        UserContext.set(2L, "MERCHANT");
        assertThatThrownBy(() -> merchantOrderService.accept(closed.getOrderNo()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("当前订单状态不能接单");
        assertThat(statusOf(closed.getOrderNo())).isEqualTo("CLOSED");
    }

    @Test
    void accept_nonOwnerForbidden_adminAllowed() {
        OrderVO order = createOrder(1L, "state-owner");
        pay(order.getOrderNo());

        UserContext.set(4L, "MERCHANT");
        assertThatThrownBy(() -> merchantOrderService.accept(order.getOrderNo()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(403))
                .hasMessage("无权操作该店铺");
        assertThatThrownBy(() -> merchantOrderService.complete(order.getOrderNo()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(403));
        assertThat(statusOf(order.getOrderNo())).isEqualTo("PAID");

        UserContext.set(3L, "ADMIN");
        merchantOrderService.accept(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("ACCEPTED");
        merchantOrderService.complete(order.getOrderNo());
        assertThat(statusOf(order.getOrderNo())).isEqualTo("COMPLETED");
    }

    @Test
    void accept_concurrentSamePaidOrder_bothReturnSuccessfully() throws Exception {
        OrderVO order = createOrder(1L, "state-concurrent");
        pay(order.getOrderNo());

        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Throwable>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    UserContext.set(2L, "MERCHANT");
                    try {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        merchantOrderService.accept(order.getOrderNo());
                        return null;
                    } catch (Throwable t) {
                        return t;
                    } finally {
                        UserContext.clear();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<Throwable> future : futures) {
                assertThat(future.get(30, TimeUnit.SECONDS)).isNull();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(statusOf(order.getOrderNo())).isEqualTo("ACCEPTED");
        assertThat(acceptTimeOf(order.getOrderNo())).isNotNull();
    }

    @Test
    void merchantOrderList_filtersByMerchantAndStatus() {
        OrderVO paid = createOrder(1L, "list-paid");
        pay(paid.getOrderNo());

        OrderVO accepted = createOrder(1L, "list-accepted");
        pay(accepted.getOrderNo());
        UserContext.set(2L, "MERCHANT");
        merchantOrderService.accept(accepted.getOrderNo());

        OrderVO created = createOrder(1L, "list-created");

        UserContext.set(2L, "MERCHANT");
        MerchantOrderListVO all = merchantOrderService.listMerchantOrders(null, null, 20);
        assertThat(all.getList()).hasSize(3);
        assertThat(all.getList()).extracting(MerchantOrderVO::getOrderNo)
                .containsExactlyInAnyOrder(
                        paid.getOrderNo(), accepted.getOrderNo(), created.getOrderNo());
        assertThat(all.getList()).allMatch(o -> "测试商品".equals(o.getItemName()));
        assertThat(all.getList()).allMatch(o ->
                o.getQuantity() == 1 && o.getAmountInCent() == 1000L);

        MerchantOrderListVO paidList = merchantOrderService.listMerchantOrders("PAID", null, 20);
        assertThat(paidList.getList()).extracting(MerchantOrderVO::getOrderNo)
                .containsExactly(paid.getOrderNo());

        MerchantOrderListVO acceptedList = merchantOrderService.listMerchantOrders(
                "ACCEPTED", null, 20);
        assertThat(acceptedList.getList()).extracting(MerchantOrderVO::getOrderNo)
                .containsExactly(accepted.getOrderNo());

        UserContext.set(3L, "ADMIN");
        assertThat(merchantOrderService.listMerchantOrders(null, null, 20).getList())
                .hasSize(3);

        UserContext.set(4L, "MERCHANT");
        MerchantOrderListVO empty = merchantOrderService.listMerchantOrders(null, null, 20);
        assertThat(empty.getList()).isEmpty();
        assertThat(empty.getNextCursor()).isNull();
    }

    private OrderVO createOrder(long userId, String idemKey) {
        UserContext.set(userId, "USER");
        CreateOrderRequest req = new CreateOrderRequest();
        req.setItemId(1L);
        req.setQuantity(1);
        req.setIdemKey(idemKey);
        return orderService.create(req);
    }

    private void pay(String orderNo) {
        orderService.pay(orderNo);
    }

    private String statusOf(String orderNo) {
        return jdbc.queryForObject(
                "select status from t_shop_order where order_no = ?", String.class, orderNo);
    }

    private LocalDateTime acceptTimeOf(String orderNo) {
        return jdbc.queryForObject(
                "select accept_time from t_shop_order where order_no = ?",
                LocalDateTime.class, orderNo);
    }

    private LocalDateTime completeTimeOf(String orderNo) {
        return jdbc.queryForObject(
                "select complete_time from t_shop_order where order_no = ?",
                LocalDateTime.class, orderNo);
    }
}
