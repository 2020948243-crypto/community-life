package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.SignInVO;
import com.community.life.dto.SignStatusVO;
import com.community.life.entity.SignRecord;
import com.community.life.entity.User;
import com.community.life.mapper.SignRecordMapper;
import com.community.life.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
@RequiredArgsConstructor
public class SignService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter MONTH_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");

    private static final int WINDOW_DAYS = 31;
    private static final int BASE_REWARD = 5;
    private static final int BONUS_REWARD = 20;
    private static final int BONUS_CYCLE_DAYS = 7;
    private static final int BITMAP_TTL_DAYS = 35;

    /** 用 Lua 调 BITCOUNT，避免依赖具体 RedisConnection API */
    private static final DefaultRedisScript<Long> BITCOUNT_SCRIPT =
            new DefaultRedisScript<>("return redis.call('bitcount', KEYS[1])", Long.class);

    private final SignRecordMapper signRecordMapper;
    private final UserMapper userMapper;
    private final StringRedisTemplate redis;

    /**
     * 每日签到。
     * <p>
     * 整个方法在一个事务里：
     * 1. 查最近 31 天签到日期，Java 侧算连续天数（含今天）；
     * 2. 插入签到记录，唯一索引 uk_sign_user_date 是防重复签到的最终裁判；
     * 3. 按 reward 规则累加积分；
     * 4. 事务提交后再尽力写 Redis bitmap（失败只 warn，不影响签到结果）。
     */
    @Transactional(rollbackFor = Exception.class)
    public SignInVO signIn() {
        Long userId = UserContext.getUserId();
        LocalDate today = LocalDate.now(ZONE);

        Set<LocalDate> signedDates = new HashSet<>(signRecordMapper.selectDatesBetween(
                userId, today.minusDays(WINDOW_DAYS - 1L), today));
        int streak = calculateStreakIncludingToday(signedDates, today);
        int reward = BASE_REWARD + (streak % BONUS_CYCLE_DAYS == 0 ? BONUS_REWARD : 0);

        SignRecord record = new SignRecord();
        record.setUserId(userId);
        record.setSignDate(today);
        record.setReward(reward);
        try {
            signRecordMapper.insert(record);
        } catch (DuplicateKeyException e) {
            throw new BizException(400, "今日已签到");
        }

        int affected = userMapper.addPoints(userId, reward);
        if (affected == 0) {
            throw new BizException(404, "用户不存在");
        }

        User user = userMapper.selectById(userId);
        int points = user == null || user.getPoints() == null ? 0 : user.getPoints();

        updateBitmapAfterCommit(userId, today);
        return new SignInVO(reward, streak, points);
    }

    public SignStatusVO getStatus() {
        Long userId = UserContext.getUserId();
        LocalDate today = LocalDate.now(ZONE);

        Set<LocalDate> signedDates = new HashSet<>(signRecordMapper.selectDatesBetween(
                userId, today.minusDays(WINDOW_DAYS - 1L), today));
        boolean todaySigned = signedDates.contains(today);

        // 今天已签从今天往回数；今天未签则算截至昨天
        LocalDate cursor = todaySigned ? today : today.minusDays(1);
        int streak = 0;
        while (signedDates.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }

        int monthSignedCount = monthSignedCount(userId, today);
        User user = userMapper.selectById(userId);
        int points = user == null || user.getPoints() == null ? 0 : user.getPoints();

        return new SignStatusVO(todaySigned, streak, monthSignedCount, points);
    }

    /**
     * 计算含今天的连续签到天数：
     * - 今天已签到：从今天往回数；
     * - 今天未签到但昨天签了：从昨天往回数再加 1；
     * - 昨天也没签：今天签到后连续天数为 1。
     */
    private int calculateStreakIncludingToday(Set<LocalDate> signedDates, LocalDate today) {
        if (signedDates.contains(today)) {
            return countConsecutiveBackwards(signedDates, today);
        }
        LocalDate yesterday = today.minusDays(1);
        if (signedDates.contains(yesterday)) {
            return countConsecutiveBackwards(signedDates, yesterday) + 1;
        }
        return 1;
    }

    private int countConsecutiveBackwards(Set<LocalDate> signedDates, LocalDate start) {
        int streak = 0;
        LocalDate cursor = start;
        while (signedDates.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    private int monthSignedCount(Long userId, LocalDate today) {
        String key = bitmapKey(userId, today);
        try {
            if (Boolean.TRUE.equals(redis.hasKey(key))) {
                Long count = redis.execute(BITCOUNT_SCRIPT, List.of(key));
                if (count != null) {
                    return count.intValue();
                }
            }
        } catch (Exception e) {
            log.warn("读取签到 bitmap 失败，回退 DB userId={}", userId, e);
        }

        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate monthEnd = today.withDayOfMonth(today.lengthOfMonth());
        return signRecordMapper.countBetween(userId, monthStart, monthEnd);
    }

    private void updateBitmapAfterCommit(Long userId, LocalDate today) {
        Runnable action = () -> markSignedBitmap(userId, today);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    /** bitmap 只是统计加速，失败不能影响签到事务已经提交的结果 */
    private void markSignedBitmap(Long userId, LocalDate today) {
        try {
            String key = bitmapKey(userId, today);
            redis.opsForValue().setBit(key, today.getDayOfMonth() - 1L, true);
            redis.expire(key, Duration.ofDays(BITMAP_TTL_DAYS));
        } catch (Exception e) {
            log.warn("写入签到 bitmap 失败，不影响签到 userId={} date={}", userId, today, e);
        }
    }

    private String bitmapKey(Long userId, LocalDate date) {
        return "sign:bitmap:" + userId + ":" + date.format(MONTH_FORMATTER);
    }
}
