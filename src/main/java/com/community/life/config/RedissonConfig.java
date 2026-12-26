package com.community.life.config;

import org.redisson.Redisson;
import org.redisson.api.RBlockingQueue;
import org.redisson.api.RDelayedQueue;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.SingleServerConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Redisson 配置。
 * <p>
 * 为什么用 Redisson 而不是自己拿 StringRedisTemplate 写 SETNX：
 * 1. 锁续期问题 —— 业务没跑完锁就过期了，两个线程同时进临界区。
 *    Redisson 有看门狗（默认 30s 续一次），自己写要额外维护一个定时任务；
 * 2. 可重入 —— 同一线程重复加锁会死锁，需要存「线程标识 + 重入次数」；
 * 3. 释放锁必须校验持有者，否则会解开别人的锁。
 * 这三点自己写十个有九个写错，直接用成熟库更稳。
 */
@Configuration
public class RedissonConfig {

    /** 订单超时延时队列：阻塞队列 + 延时队列是同一个 key 的两面 */
    public static final String ORDER_TIMEOUT_QUEUE = "queue:order:timeout";

    @Bean(destroyMethod = "shutdown")
    public RedissonClient redissonClient(@Value("${spring.data.redis.host}") String host,
                                        @Value("${spring.data.redis.port}") int port,
                                        @Value("${spring.data.redis.password:}") String password) {
        Config config = new Config();
        SingleServerConfig server = config.useSingleServer()
                .setAddress("redis://" + host + ":" + port)
                // 连接池按「压测并发 500 / 单请求持锁时间短」估的，
                // 太小会在压测时出现「拿不到连接」的超时，看起来像锁失效
                .setConnectionMinimumIdleSize(10)
                .setConnectionPoolSize(64)
                .setTimeout(3000)
                .setRetryAttempts(3);
        if (password != null && !password.isBlank()) {
            server.setPassword(password);
        }
        return Redisson.create(config);
    }

    /**
     * 延时队列的生产端。
     * 注意 getDelayedQueue 必须被调用一次，否则延时能力不会被注册到 Redis 上，
     * 直接往 blockingQueue 里 offer 就变成了「立即消费」。
     */
    @Bean
    public RDelayedQueue<String> orderTimeoutDelayedQueue(RedissonClient client,
                                                          RBlockingQueue<String> orderTimeoutQueue) {
        return client.getDelayedQueue(orderTimeoutQueue);
    }

    @Bean
    public RBlockingQueue<String> orderTimeoutQueue(RedissonClient client) {
        return client.getBlockingQueue(ORDER_TIMEOUT_QUEUE);
    }
}
