package com.community.life.support;

import com.community.life.entity.Shop;
import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 集成测试基座：真实 MySQL + 真实 Redis + 真实 RabbitMQ。
 * <p>
 * 使用 Testcontainers 而不是本机中间件，原因有两个：
 * 1. 不依赖开发机上 MySQL/Redis/RabbitMQ 的账号、数据状态；
 * 2. 随机端口，不会和 docker-compose 或本机 MySQL(3306) 冲突。
 */
@SpringBootTest
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    private static final List<String> TABLES = List.of(
            "t_local_message",
            "t_voucher_order",
            "t_voucher",
            "t_shop_order",
            "t_item_stock",
            "t_item",
            "t_shop",
            "t_user",
            "t_note_like",
            "t_note",
            "t_sign_record"
    );

    static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>(DockerImageName.parse("mysql:8.0"))
                    .withDatabaseName("community_life")
                    .withUsername("test")
                    .withPassword("test")
                    .withEnv("TZ", "Asia/Shanghai")
                    // 直接复用项目里的建表 + 演示数据脚本，避免 schema 漂移
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(
                                    Path.of("sql/init.sql").toAbsolutePath()),
                            "/docker-entrypoint-initdb.d/01-init.sql")
                    .withCommand(
                            "--character-set-server=utf8mb4",
                            "--collation-server=utf8mb4_general_ci",
                            "--default-time-zone=+08:00");

    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7.2-alpine"))
                    .withExposedPorts(6379);

    static final GenericContainer<?> RABBIT =
            new GenericContainer<>(DockerImageName.parse("rabbitmq:3.13-management"))
                    .withExposedPorts(5672)
                    .withEnv("RABBITMQ_DEFAULT_USER", "community")
                    .withEnv("RABBITMQ_DEFAULT_PASS", "community123")
                    .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1));

    static {
        MYSQL.start();
        REDIS.start();
        RABBIT.start();
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", () -> RABBIT.getMappedPort(5672));
        registry.add("spring.rabbitmq.username", () -> "community");
        registry.add("spring.rabbitmq.password", () -> "community123");
        registry.add("spring.rabbitmq.virtual-host", () -> "/");
    }

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected StringRedisTemplate redis;

    @Autowired(required = false)
    protected Cache<Long, Shop> shopLocalCache;

    @BeforeEach
    void resetState() {
        clearBusinessRedisKeys();
        if (shopLocalCache != null) {
            shopLocalCache.invalidateAll();
        }
        truncateAndSeed();
    }

    /**
     * 只清业务 key，不要 FLUSHDB。
     * Redisson 的延时队列也在这个 Redis 里，FLUSHDB 会把消费者正在阻塞的队列状态清掉。
     */
    private void clearBusinessRedisKeys() {
        Set<String> keys = new HashSet<>();
        addKeys(keys, "shop:*");
        addKeys(keys, "voucher:*");
        addKeys(keys, "lock:shop:*");
        addKeys(keys, "sign:bitmap:*");
        if (!keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    private void addKeys(Set<String> target, String pattern) {
        Set<String> found = redis.keys(pattern);
        if (found != null) {
            target.addAll(found);
        }
    }

    private void truncateAndSeed() {
        for (String table : TABLES) {
            jdbc.execute("TRUNCATE TABLE " + table);
        }

        jdbc.update("insert into t_user(id, phone, nickname, role) "
                + "values (1, '13800000001', '测试用户', 'USER')");
        jdbc.update("insert into t_user(id, phone, nickname, role) "
                + "values (2, '13900000001', '测试商户', 'MERCHANT')");
        jdbc.update("insert into t_user(id, phone, nickname, role) "
                + "values (3, '13700000001', '测试管理员', 'ADMIN')");

        jdbc.update("insert into t_shop(id, merchant_id, name, type_id, address, status) "
                + "values (1, 2, '测试店', 1, '测试地址', 1)");

        jdbc.update("insert into t_item(id, shop_id, name, price_in_cent, status) "
                + "values (1, 1, '测试商品', 1000, 1)");

        jdbc.update("insert into t_item_stock(item_id, stock) values (1, 100)");

        jdbc.update("insert into t_voucher(id, shop_id, title, stock, begin_time, end_time, status) "
                + "values (1, 1, '测试券', 100, '2020-01-01 00:00:00', '2099-12-31 23:59:59', 1)");
    }

    protected int stockOf(long itemId) {
        Integer stock = jdbc.queryForObject(
                "select stock from t_item_stock where item_id = ?", Integer.class, itemId);
        return stock == null ? -1 : stock;
    }

    protected int orderCount() {
        Integer count = jdbc.queryForObject(
                "select count(*) from t_shop_order", Integer.class);
        return count == null ? -1 : count;
    }

    protected int voucherOrderCount() {
        Integer count = jdbc.queryForObject(
                "select count(*) from t_voucher_order", Integer.class);
        return count == null ? -1 : count;
    }

    protected String voucherStock(long voucherId) {
        return redis.opsForValue().get("voucher:stock:" + voucherId);
    }
}
