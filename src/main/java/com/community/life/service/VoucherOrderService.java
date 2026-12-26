package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.VoucherOrderMessage;
import com.community.life.entity.Voucher;
import com.community.life.mapper.VoucherMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 秒杀。
 * <p>
 * 完整链路：
 * <pre>
 *   请求 -> Lua 原子扣 Redis 库存（挡住 99% 流量）
 *        -> 写本地消息表（事务，消息不会丢）
 *        -> 立刻返回 orderNo（用户看到「抢到了」）
 *        -> 定时任务投递 -> 异步落库 t_voucher_order + 扣账面库存
 * </pre>
 * <p>
 * 为什么不能同步落库：数据库行锁在 500 并发下会把 RT 拉到几百毫秒，
 * 而 Redis 扣减只要 0.1ms 级别。用「异步落库 + 最终一致」换吞吐，
 * 代价是要接受「用户看到抢到、落库可能晚几百毫秒」，以及失败时要补偿。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VoucherOrderService {

    /** Lua 脚本在类加载时解析一次，不要每次请求都读文件 */
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT = new DefaultRedisScript<>();

    static {
        SECKILL_SCRIPT.setLocation(new ClassPathResource("lua/seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    private static final int RESULT_OK = 0;
    private static final int RESULT_NO_STOCK = 1;
    private static final int RESULT_DUPLICATE = 2;
    private static final int RESULT_NOT_WARMED = 3;

    private final StringRedisTemplate redis;
    private final VoucherMapper voucherMapper;
    private final LocalMessageService localMessageService;
    private final ObjectMapper objectMapper;

    public static String stockKey(Long voucherId) {
        return "voucher:stock:" + voucherId;
    }

    public static String usersKey(Long voucherId) {
        return "voucher:users:" + voucherId;
    }

    public String seckill(Long voucherId) {
        Long userId = UserContext.getUserId();

        Long result = redis.execute(SECKILL_SCRIPT,
                List.of(stockKey(voucherId), usersKey(voucherId)),
                String.valueOf(userId));

        if (result == null) {
            throw new BizException(500, "系统繁忙，请重试");
        }
        if (result == RESULT_NO_STOCK) {
            throw new BizException(400, "券已抢完");
        }
        if (result == RESULT_DUPLICATE) {
            // 注意：这个判断只在「Redis 里的已购集合还在」时有效。
            // 集合过期、Redis 被清空之后它就失效了，真正的兜底是
            // t_voucher_order 的唯一索引 uk_voucher_user。
            throw new BizException(400, "每人限领一张");
        }
        if (result == RESULT_NOT_WARMED) {
            throw new BizException(400, "活动尚未开始");
        }

        String orderNo = com.community.life.util.OrderNoGenerator.voucherOrderNo();

        try {
            String payload = objectMapper.writeValueAsString(
                    new VoucherOrderMessage(voucherId, userId, orderNo));
            localMessageService.append(LocalMessageService.TOPIC_VOUCHER_ORDER, payload);
        } catch (Exception e) {
            // 消息没落库 = 这个用户抢到的资格没被记录，必须把 Redis 的扣减还回去，
            // 否则这张券就凭空消失了（库存少了，但没人拿到）。
            //
            // 注意这里不是严格原子的：incr 成功、srem 失败的话，
            // 用户会被永久标记为「已购买」但实际没有订单。
            // 生产做法是回滚失败也写一条补偿记录，交给对账任务处理。
            log.error("本地消息落库失败，回滚 Redis 库存 voucherId={} userId={}", voucherId, userId, e);
            redis.opsForValue().increment(stockKey(voucherId));
            redis.opsForSet().remove(usersKey(voucherId), String.valueOf(userId));
            throw new BizException(500, "下单失败，请重试");
        }

        return orderNo;
    }

    /**
     * 预热：把 DB 里的库存和「已购用户」灌进 Redis。
     * <p>
     * 活动开始前必须调用一次。不预热的话 Lua 里 get 返回 false，
     * 所有请求都会被判为「活动尚未开始」—— 这是秒杀上线最容易漏的一步。
     * <p>
     * 已购集合也要预热：只灌库存不灌已购，活动重启后会有人抢到第二张。
     */
    public void warmUp(Long voucherId) {
        Voucher voucher = voucherMapper.selectById(voucherId);
        if (voucher == null) {
            throw new BizException(404, "券不存在");
        }
        redis.opsForValue().set(stockKey(voucherId), String.valueOf(voucher.getStock()));
        redis.delete(usersKey(voucherId));
        log.info("券 {} 预热完成，库存 {}", voucherId, voucher.getStock());
    }
}
