package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.entity.Shop;
import com.community.life.mapper.ShopMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 店铺查询 —— 两级缓存。
 * <p>
 * 读路径（Cache-Aside）：
 * <pre>
 *   Caffeine 命中  -> 返回（纳秒级，<< 1ms）
 *   Redis 命中     -> 回填 Caffeine -> 返回（0.2~0.5ms）
 *   都没命中       -> 查 DB -> 回填两级 -> 返回（几 ms）
 * </pre>
 * <p>
 * 三个必须处理的缓存问题，这里都有对应写法：
 * <ul>
 *   <li><b>穿透</b>：查一个不存在的 id，每次都打到 DB。
 *       解法是缓存空值（短 TTL），见 CACHE_NULL。</li>
 *   <li><b>雪崩</b>：一批 key 同时过期，DB 瞬间被打满。
 *       解法是 TTL 加随机抖动，见 randomTtl()。</li>
 *   <li><b>击穿</b>：热点 key 过期瞬间被大量并发同时穿透。
 *       解法是分布式锁 + 双重检查，见 loadWithLock()。
 *       本项目用 Redisson 的 tryLock，简单够用；更优雅的是逻辑过期。</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ShopService {

    private static final String CACHE_NULL = "__NULL__";
    private static final Duration REDIS_TTL = Duration.ofMinutes(30);
    private static final Duration NULL_TTL = Duration.ofMinutes(2);

    private final ShopMapper shopMapper;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final Cache<Long, Shop> shopLocalCache;
    private final RedissonClient redissonClient;

    public static String cacheKey(Long shopId) {
        return "shop:" + shopId;
    }

    public Shop getById(Long shopId) {
        // ---- 一级：本地缓存 ----
        Shop local = shopLocalCache.getIfPresent(shopId);
        if (local != null) {
            return local;
        }

        // ---- 二级：Redis ----
        String key = cacheKey(shopId);
        String json = redis.opsForValue().get(key);
        if (CACHE_NULL.equals(json)) {
            // 空值缓存命中：说明之前查过但 DB 里没有，直接拒绝，不打 DB
            throw new BizException(404, "店铺不存在");
        }
        if (json != null) {
            // 将Redis里存的json字符串反序列化为对象
            Shop shop = deserialize(json);
            if (shop != null) {
                shopLocalCache.put(shopId, shop);
                return shop;
            }
        }

        // ---- 都未命中：加锁回源 ----
        return loadWithLock(shopId, key);
    }

    /**
     * 缓存击穿的解法：同一时刻只放一个请求去查 DB，其余等待后读缓存。
     * <p>
     * 一定要「锁内再查一次缓存」（双重检查）：等锁的线程拿到锁时，
     * 前一个线程已经把数据写进缓存了，再查一次 DB 就是纯浪费。
     * <p>
     * tryLock 必须带等待时间。用 lock.lock() 无超时排队，一旦持锁的线程卡住
     * （比如 DB 连接池打满），后面的请求会全部堆在这里，一个慢接口拖垮整个服务。
     */
    private Shop loadWithLock(Long shopId, String key) {
        RLock lock = redissonClient.getLock("lock:shop:" + shopId);
        boolean locked = false;
        try {
            locked = lock.tryLock(200, TimeUnit.MILLISECONDS);

            if (locked) {
                // 双重检查：拿到锁的时候，前一个持锁线程可能已经写好缓存了
                String again = redis.opsForValue().get(key);
                if (CACHE_NULL.equals(again)) {
                    throw new BizException(404, "店铺不存在");
                }
                if (again != null) {
                    Shop cached = deserialize(again);
                    if (cached != null) {
                        shopLocalCache.put(shopId, cached);
                        return cached;
                    }
                }
            }

            // 拿不到锁也继续往下查 DB：宁可多一次 DB 查询，
            // 也不要让请求在这里排队等 200ms —— 可用性优先于缓存击穿防护。
            // 高并发下这一点点重复查询，远好过一个卡住的接口。
            Shop shop = shopMapper.selectById(shopId);
            if (shop == null) {
                redis.opsForValue().set(key, CACHE_NULL, NULL_TTL);
                throw new BizException(404, "店铺不存在");
            }
            redis.opsForValue().set(key, serialize(shop), randomTtl());
            shopLocalCache.put(shopId, shop);
            return shop;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(500, "获取店铺失败，请重试");
        } finally {
            // isHeldByCurrentThread 一定要判：没拿到锁却去 unlock 会抛
            // IllegalMonitorStateException，把真正的异常盖掉。
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
        }

        /**
     * TTL 加 ±5 分钟的随机抖动。
     * <p>
     * 缓存预热时如果一批 key 用同一个 TTL 写入，它们会在同一秒集体过期，
     * DB 瞬间承受 N 倍的并发 —— 这就是雪崩。抖动把过期时间摊开。
     */
    private Duration randomTtl() {
        return REDIS_TTL.plusSeconds(ThreadLocalRandom.current().nextLong(-300, 301));
    }

    /**
     * 更新店铺信息 —— 缓存双写一致性。
     * <p>
     * 策略：先更新 DB，再删除缓存（Cache-Aside 的标准做法）。
     * <p>
     * 为什么是「删」不是「改」：
     * 并发下「先改 DB 再改缓存」会被另一个「先读旧 DB 再写旧缓存」的请求覆盖，
     * 留下一个长期不一致的脏缓存；删除则最多让下一个请求多读一次 DB。
     * <p>
     * 为什么是「先 DB 后删」：反过来（先删缓存再更 DB）在删除和提交之间的窗口里，
     * 读请求会把旧值重新灌回缓存，脏数据一直留到 TTL 过期。
     * <p>
     * 极端情况下删除失败的兜底是 TTL —— 所以缓存永远要设过期时间，
     * 「永久缓存 + 靠代码保证一致」是最容易出事的设计。
     */
    public void update(Shop shop) {
        Shop existing = requireShop(shop.getId());
        // 仅 @RequireRole 只校验了角色，不校验店铺归属；这里补上水平越权校验
        assertOwnedByCurrentUser(existing);
        shopMapper.updateById(shop);
        redis.delete(cacheKey(shop.getId()));
        shopLocalCache.invalidate(shop.getId());
    }

    /** 查店铺，不存在抛 404；商品/库存管理复用同一套存在性校验 */
    public Shop requireShop(Long shopId) {
        Shop shop = shopMapper.selectById(shopId);
        if (shop == null) {
            throw new BizException(404, "店铺不存在");
        }
        return shop;
    }

    /**
     * 校验当前登录用户是否拥有该店铺。
     * ADMIN 例外；非 ADMIN 必须 merchant_id == 当前 userId，否则 403。
     */
    public void assertOwnedByCurrentUser(Shop shop) {
        Long userId = UserContext.getUserId();
        if (!"ADMIN".equals(UserContext.getRole())
                && !shop.getMerchantId().equals(userId)) {
            throw new BizException(403, "无权操作该店铺");
        }
    }

    /** 压测时打出来，作为简历里「本地缓存命中率」的数据来源 */
    public CacheStats cacheStats() {
        return shopLocalCache.stats();
    }

    private String serialize(Shop shop) {
        try {
            return objectMapper.writeValueAsString(shop);
        } catch (Exception e) {
            throw new BizException(500, "缓存序列化失败");
        }
    }

    private Shop deserialize(String json) {
        try {
            return objectMapper.readValue(json, Shop.class);
        } catch (Exception e) {
            // 缓存里的数据结构变了（改过字段、换过序列化方式）会解析失败。
            // 此时删掉这个 key 让它重新回源，比抛 500 好。
            log.warn("店铺缓存反序列化失败，已删除该 key", e);
            return null;
        }
    }
}
