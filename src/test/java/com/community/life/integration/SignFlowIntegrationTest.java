package com.community.life.integration;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.SignInVO;
import com.community.life.dto.SignStatusVO;
import com.community.life.service.SignService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SignFlowIntegrationTest extends AbstractIntegrationTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private SignService signService;

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void signIn_firstTime_rewards5_repeatRejected_statusUsesBitmapAndDbFallback() {
        UserContext.set(1L, "USER");

        SignStatusVO before = signService.getStatus();
        assertThat(before.isTodaySigned()).isFalse();
        assertThat(before.getStreak()).isZero();
        assertThat(before.getMonthSignedCount()).isZero();
        assertThat(before.getPoints()).isZero();

        SignInVO result = signService.signIn();
        assertThat(result.getReward()).isEqualTo(5);
        assertThat(result.getStreak()).isEqualTo(1);
        assertThat(result.getPoints()).isEqualTo(5);
        assertThat(pointsOf(1L)).isEqualTo(5);
        assertThat(signCountOf(1L)).isEqualTo(1);

        assertThatThrownBy(() -> signService.signIn())
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("今日已签到");
        assertThat(pointsOf(1L)).isEqualTo(5);
        assertThat(signCountOf(1L)).isEqualTo(1);

        SignStatusVO after = signService.getStatus();
        assertThat(after.isTodaySigned()).isTrue();
        assertThat(after.getStreak()).isEqualTo(1);
        assertThat(after.getMonthSignedCount()).isEqualTo(1);
        assertThat(after.getPoints()).isEqualTo(5);

        // 删掉 bitmap 后应回退 DB 统计
        Set<String> keys = redis.keys("sign:bitmap:*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
        SignStatusVO fallback = signService.getStatus();
        assertThat(fallback.getMonthSignedCount()).isEqualTo(1);
    }

    @Test
    void signIn_onSeventhConsecutiveDay_rewards25() {
        LocalDate today = LocalDate.now(ZONE);
        for (int i = 1; i <= 6; i++) {
            insertSignRecord(1L, today.minusDays(i), 5);
        }
        UserContext.set(1L, "USER");

        SignInVO result = signService.signIn();

        assertThat(result.getReward()).isEqualTo(25);
        assertThat(result.getStreak()).isEqualTo(7);
        assertThat(result.getPoints()).isEqualTo(25);
        assertThat(signCountOf(1L)).isEqualTo(7);
    }

    @Test
    void signIn_onEighthConsecutiveDay_rewardsBackTo5() {
        LocalDate today = LocalDate.now(ZONE);
        for (int i = 1; i <= 7; i++) {
            insertSignRecord(2L, today.minusDays(i), 5);
        }
        UserContext.set(2L, "USER");

        SignInVO result = signService.signIn();

        assertThat(result.getReward()).isEqualTo(5);
        assertThat(result.getStreak()).isEqualTo(8);
        assertThat(result.getPoints()).isEqualTo(5);
    }

    @Test
    void signIn_afterBrokenStreak_resetsToOne() {
        LocalDate today = LocalDate.now(ZONE);
        // 前天签过，昨天没签
        insertSignRecord(1L, today.minusDays(2), 5);
        UserContext.set(1L, "USER");

        SignInVO result = signService.signIn();

        assertThat(result.getReward()).isEqualTo(5);
        assertThat(result.getStreak()).isEqualTo(1);
        assertThat(result.getPoints()).isEqualTo(5);
    }

    @Test
    void signIn_concurrentSameDay_onlyOneRecordAndPoints() throws Exception {
        UserContext.clear();
        int threads = 2;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger duplicate = new AtomicInteger();
        List<Throwable> unexpected = Collections.synchronizedList(new ArrayList<>());

        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    UserContext.set(1L, "USER");
                    try {
                        ready.countDown();
                        start.await(5, TimeUnit.SECONDS);
                        signService.signIn();
                        success.incrementAndGet();
                    } catch (BizException e) {
                        if (e.getCode() == 400 && "今日已签到".equals(e.getMessage())) {
                            duplicate.incrementAndGet();
                        } else {
                            unexpected.add(e);
                        }
                    } catch (Throwable t) {
                        unexpected.add(t);
                    } finally {
                        UserContext.clear();
                    }
                });
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(unexpected).isEmpty();
        assertThat(success.get()).isEqualTo(1);
        assertThat(duplicate.get()).isEqualTo(1);
        assertThat(signCountOf(1L)).isEqualTo(1);
        assertThat(pointsOf(1L)).isEqualTo(5);
        assertThat(jdbc.queryForObject(
                "select reward from t_sign_record where user_id = 1", Integer.class))
                .isEqualTo(5);
    }

    private void insertSignRecord(long userId, LocalDate date, int reward) {
        jdbc.update("insert into t_sign_record(user_id, sign_date, reward) values (?, ?, ?)",
                userId, date, reward);
    }

    private int pointsOf(long userId) {
        Integer points = jdbc.queryForObject(
                "select points from t_user where id = ?", Integer.class, userId);
        return points == null ? -1 : points;
    }

    private int signCountOf(long userId) {
        Integer count = jdbc.queryForObject(
                "select count(*) from t_sign_record where user_id = ?", Integer.class, userId);
        return count == null ? -1 : count;
    }
}
