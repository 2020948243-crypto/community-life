package com.community.life.config;

import com.community.life.entity.Shop;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 本地缓存（一级）。
 * <p>
 * 两级缓存的分工：
 * - 一级 Caffeine：进程内，纳秒级，扛住「同一台机器上的热点 key 反复读」；
 * - 二级 Redis：跨进程共享，毫秒级，保证多实例看到同一份数据。
 * <p>
 * 只有 Redis 也能扛，但每次读都要一次网络往返。压测里 Redis 单次 RTT 0.2~0.5ms，
 * 高 QPS 下这部分会被放大成几十毫秒的排队。Caffeine 把热点挡住后，
 * Redis 的 QPS 能降一个数量级 —— 这就是两级缓存要写进简历的理由。
 * <p>
 * 代价是「一致性变弱」：Caffeine 里是脏数据，可能持续 expireAfterWrite 那么久。
 * 所以这里设得比 Redis 短（5min vs 30min），并且更新时主动 invalidate。
 */
@Configuration
public class CacheConfig {

    @Bean
    public Cache<Long, Shop> shopLocalCache() {
        return Caffeine.newBuilder()
                // 上限按「热门店铺」估：社区平台同一时刻被反复访问的店铺通常就几百个
                .maximumSize(1000)
                // 写入后 5 分钟过期。用 expireAfterWrite 而不是 expireAfterAccess：
                // 访问后过期会让热点 key 永不过期，数据一直不刷新。
                .expireAfterWrite(Duration.ofMinutes(5))
                // 记录命中率，压测时把这个数字写进简历（cache.stats().hitRate()）
                .recordStats()
                .build();
    }
}
