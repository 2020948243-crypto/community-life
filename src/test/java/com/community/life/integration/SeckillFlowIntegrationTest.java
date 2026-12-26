package com.community.life.integration;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.job.LocalMessageRelayJob;
import com.community.life.service.VoucherOrderService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Duration;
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
import static org.awaitility.Awaitility.await;

class SeckillFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private VoucherOrderService voucherOrderService;

    @Autowired
    private LocalMessageRelayJob relayJob;

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void warmup_thenSeckill_succeedsAndPersistsEventually() {
        voucherOrderService.warmUp(1L);
        UserContext.set(1L, "USER");

        String orderNo = voucherOrderService.seckill(1L);

        assertThat(orderNo).startsWith("VO");
        assertThat(voucherStock(1)).isEqualTo("99");
        assertThat(redis.opsForSet().isMember("voucher:users:1", "1")).isTrue();

        // 定时任务在测试 profile 里被推迟到 1 小时，这里在轮询中手动驱动。
        // next_retry_time 是秒级 datetime，刚写入时可能落在下一秒，单次调用会漏投。
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            relayJob.relay();
            assertThat(voucherOrderCount()).isEqualTo(1);
            assertThat(voucherDbStock()).isEqualTo(99);
            assertThat(jdbc.queryForObject(
                    "select count(*) from t_local_message where status = 2", Integer.class))
                    .isEqualTo(1);
        });
    }

    @Test
    void seckill_withoutWarmup_rejected() {
        UserContext.set(1L, "USER");

        assertThatThrownBy(() -> voucherOrderService.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("活动尚未开始");
    }

    @Test
    void seckill_sameUserTwice_rejected() {
        voucherOrderService.warmUp(1L);
        UserContext.set(1L, "USER");
        voucherOrderService.seckill(1L);

        assertThatThrownBy(() -> voucherOrderService.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("每人限领一张");

        assertThat(voucherStock(1)).isEqualTo("99");
    }

    @Test
    void seckill_whenNoStock_rejected() {
        jdbc.update("update t_voucher set stock = 0 where id = 1");
        voucherOrderService.warmUp(1L);
        UserContext.set(1L, "USER");

        assertThatThrownBy(() -> voucherOrderService.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("券已抢完");

        assertThat(voucherStock(1)).isEqualTo("0");
    }

    @Test
    void seckill_concurrentUsers_noOversellAndOnePerUser() throws Exception {
        int users = 200;
        int stock = 100;
        voucherOrderService.warmUp(1L);

        ExecutorService pool = Executors.newFixedThreadPool(users);
        CountDownLatch ready = new CountDownLatch(users);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < users; i++) {
                long userId = i + 1L;
                futures.add(pool.submit(() -> {
                    UserContext.set(userId, "USER");
                    try {
                        ready.countDown();
                        if (!start.await(5, TimeUnit.SECONDS)) {
                            return new Outcome(null,
                                    new IllegalStateException("start latch timeout"));
                        }
                        return new Outcome(voucherOrderService.seckill(1L), null);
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
            int soldOut = 0;
            for (Future<Outcome> future : futures) {
                Outcome outcome = future.get(60, TimeUnit.SECONDS);
                if (outcome.error() == null) {
                    successes++;
                    orderNos.add(outcome.orderNo());
                } else {
                    assertThat(outcome.error()).isInstanceOf(BizException.class);
                    assertThat(outcome.error()).hasMessage("券已抢完");
                    soldOut++;
                }
            }

            assertThat(successes).isEqualTo(stock);
            assertThat(soldOut).isEqualTo(users - stock);
            assertThat(orderNos).hasSize(stock);
            assertThat(voucherStock(1)).isEqualTo("0");
            assertThat(redis.opsForSet().size("voucher:users:1")).isEqualTo(stock);

            // 手动驱动本地消息表落库，验证 DB 侧一人一单与账面库存
            await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
                relayJob.relay();
                assertThat(voucherOrderCount()).isEqualTo(stock);
                assertThat(voucherDbStock()).isZero();
                assertThat(jdbc.queryForObject(
                        "select count(distinct user_id) from t_voucher_order",
                        Integer.class)).isEqualTo(stock);
                assertThat(jdbc.queryForObject(
                        "select count(*) from t_local_message where status = 2",
                        Integer.class)).isEqualTo(stock);
            });
        } finally {
            pool.shutdownNow();
        }
    }

    private int voucherDbStock() {
        Integer stock = jdbc.queryForObject(
                "select stock from t_voucher where id = 1", Integer.class);
        return stock == null ? -1 : stock;
    }

    private record Outcome(String orderNo, Exception error) {
    }
}
