# community-life 压测报告

> 目的：用真实压测数据替换简历里手写的数字。
> 全部命令、脚本、原始结果（CSV）都在 `docs/loadtest/` 目录，可复现。

## 1. 环境与口径

| 项 | 值 |
|---|---|
| 机器 | 机械革命极光 Pro（i7-13650HX，16GB 内存，Windows 11），**单机**：JMeter、服务、MySQL、Redis 同机 |
| 压测工具 | Apache JMeter 5.6.3，非 GUI 模式（`jmeter -n -t ... -l result.csv`） |
| 被测服务 | `java -jar target/community-life-1.0.0.jar`，JDK 21，`-Xms512m -Xmx1g`，Tomcat max-threads 200，Hikari 最大连接 50 |
| 压测时日志 | 关闭 MyBatis SQL 日志（`NoLoggingImpl`）、业务日志级别调为 warn，避免日志开销污染 RT |
| 中间件 | MySQL 8.0.34（本机 3306）、Redis 3.2.100（本机 6379，Windows 版） |
| 数据 | `t_shop` 共 20,002 行（演示数据 2 行 + 压测灌入 20,000 行，id 1000–20999） |
| 预热 | 每组压测前 50 线程 × 20 轮请求 `GET /api/shop/1`，先把 JIT 和缓存预热 |

## 2. 场景一：缓存命中 vs 缓存未命中（回源 DB）

两个场景**同一个接口** `GET /api/shop/{id}`，同一份脚本、同样的线程数：

| 场景 | 请求 | 说明 |
|---|---|---|
| 缓存命中 | `GET /api/shop/1` | 热点店铺，走 Caffeine（5min）+ Redis（30min）两级缓存 |
| 缓存未命中 | `GET /api/shop/{唯一 id}` | 每个请求用不同的 shopId，每次都要回源 DB（即"没有缓存时每次都查库"的代价） |

并发 **50 线程 × 200 轮 = 10,000 请求**，ramp-up 2s。**独立跑了 3 轮**，每轮都重启服务 + 清空 `shop:*` 缓存键，取中位数：

| 指标 | 缓存未命中（回源 DB） | 缓存命中（两级缓存） | 变化 |
|---|---|---|---|
| 平均 RT | **38.6 ms** | **6.2 ms** | ↓ 约 6 倍 |
| P50 | 35 ms | 2 ms | ↓ 约 17 倍 |
| P95 | 71 ms | 23 ms | — |
| P99 | 97 ms | 84 ms | — |
| 吞吐 | 1,099 req/s | 3,445 req/s | ↑ 约 3 倍 |
| 错误率 | 0 | 0 | — |

三轮明细（中位数来源）：

| 轮次 | 未命中 avg / P50 / P99 / tps | 命中 avg / P50 / P99 / tps |
|---|---|---|
| r50-1 | 41.5 / 38 / 97 / 1022 | 4.9 / 1 / 55 / 3498 |
| r50-2 | 38.6 / 35 / 102 / 1099 | 6.2 / 2 / 84 / 3445 |
| r50-3 | 33.3 / 30 / 84 / 1243 | 6.7 / 2 / 91 / 3364 |

> **关于数字的诚实说明**
> - 命中场景的 P95/P99 偏高（23/84ms），是单机压测时 JMeter 与被测服务抢 CPU 造成的调度抖动，不是缓存本身的耗时；P50（2ms）更能代表命中路径。
> - 「未命中」场景包含防击穿分布式锁（Redisson `tryLock`）的开销，是"回源路径"的完整成本；单请求实测回源约 6–10ms，并发下被连接池/锁竞争放大。
> - 200 线程版本也跑过 4 轮，波动很大（命中 avg 0.5–20.7ms，未命中 avg 53–195ms），所以简历里用 50 线程 × 3 轮的中位数，口径更稳。

## 3. 场景二：秒杀（200 用户抢 100 张券）

| 项 | 值 |
|---|---|
| 请求 | `POST /api/voucher/1/seckill`，200 个不同用户各发 1 次（tokens.csv），ramp-up 5s |
| 前置 | `POST /api/voucher/1/warmup`（ADMIN），Redis `voucher:stock:1 = 100` |
| 结果 | 200 请求：**成功 100**（`code=0`）、失败 100（"券已抢完"）、**0 个系统错误** |
| 落库校验 | `t_voucher_order` = **100 行**，`distinct user_id` = **100**；`t_local_message` = 100 条且 status=2（已投递）；`t_voucher.stock` = 0；Redis `voucher:stock:1` = 0 |
| 延迟 | 平均 15.6 ms，P50 5 ms，P95 92 ms，P99 182 ms（含 5s ramp-up，**单轮**，不代表稳态吞吐） |

结论：**零超卖、一人一单**，Redis 预扣与 DB 落库最终一致。

## 4. 复现步骤

```bash
# 0. 准备中间件：MySQL(3306) + Redis(6379)，并初始化库
mysql -uroot -p*** --default-character-set=utf8mb4 < sql/init.sql

# 1. 灌入压测数据：2 万个店铺（缓存对比用）、200 个用户（秒杀用）
mysql -uroot -p*** community_life -e "set session cte_max_recursion_depth=30000;
  insert into t_shop(id,merchant_id,name,type_id,address,status)
  with recursive seq as (select 1000 n union all select n+1 from seq where n<20999)
  select n,3,concat('压测店铺',n),2,'压测地址',1 from seq;"
mysql -uroot -p*** community_life -e "set session cte_max_recursion_depth=1000;
  insert ignore into t_user(id,phone,nickname,role)
  with recursive seq as (select 1 n union all select n+1 from seq where n<200)
  select 10000+n, concat('1380010',lpad(n,4,'0')), concat('压测用户',n), 'USER' from seq;"

# 2. 打包并启动（关掉 SQL 日志）
mvn -DskipTests package
java -Xms512m -Xmx1g -jar target/community-life-1.0.0.jar --server.port=8080 \
  --mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl \
  --logging.level.com.community.life=warn --logging.level.root=warn

# 3. 缓存对比（脚本里含 50 线程版本；每轮前重启服务 + 清 shop:* 键）
cd docs/loadtest
bash run_cache_bench.sh 3          # 或手动：jmeter -n -t cache-compare-50.jmx -l r50.csv

# 4. 秒杀：预热 -> 生成 token -> 压测
curl -X POST http://127.0.0.1:8080/api/voucher/1/warmup -H "Authorization: Bearer <ADMIN_TOKEN>"
python gen_tokens.py               # 生成 tokens.csv（200 个用户）
jmeter -n -t seckill.jmx -l seckill-result.csv

# 5. 解析结果
python parse_result.py r50-1.csv
```

脚本清单：

| 文件 | 用途 |
|---|---|
| `cache-compare.jmx` | 200 线程版缓存对比（含 warmup / hot / cold 三组） |
| `cache-compare-50.jmx` / `cache-compare-20.jmx` | 50 / 20 线程版（报告采用 50 线程版） |
| `seckill.jmx` | 200 用户抢 100 张券 |
| `gen_tokens.py` | 生成 200 个用户 token |
| `parse_result.py` | 解析 JTL，输出各场景 avg / P50 / P95 / P99 / TPS |
| `r50-1~3.csv`、`result*.csv`、`round*.csv`、`r20-1.csv`、`seckill-result.csv` | 原始结果 |

## 5. 简历可用文案（按实测改写）

**缓存那条**（替换原「缓存与质量」）：

> - **缓存与性能**：本地 Caffeine（5min，上限 1000）+ Redis（30min，±5min 随机抖动）两级 Cache-Aside，空值缓存防穿透、分布式锁双重检查防击穿、更新时删缓存。同接口同并发（JMeter 50 线程 × 200 轮、单机、3 轮中位数）对比：缓存未命中回源平均 RT 38.6ms / P50 35ms → 命中两级缓存 6.2ms / P50 2ms，吞吐 1099 → 3445 req/s。

**秒杀那条**（把原来空着的数字补上）：

> - **秒杀一致性**：库存预热至 Redis，Lua 脚本内原子完成一人一单校验、库存判断与扣减；同事务写本地消息表，定时投递（指数退避 1/2/4/8/16s，超限进死信）异步落库，唯一索引 `(voucher_id, user_id)` 兜底。JMeter 200 个用户各发 1 次请求抢 100 张券：成功 100、失败 100、0 错误，`t_voucher_order` 100 行且用户不重复，Redis 与 DB 库存均为 0，零超卖。

## 6. 顺手修掉的一个 bug

压测启动/停止服务时发现：`OrderTimeoutConsumer` 在应用关闭、Redisson 已 shutdown 后，`take()` 立即抛异常，被 `catch (Exception)` 捕获后继续循环，**8 秒刷了 55 万行 ERROR 日志**（约 1.5GB）。已在 `catch` 里加 `redissonClient.isShutdown()` 判断直接退出。面试可以讲：消费端循环里「单条失败不退出」和「应用关闭要退出」是两种不同的退出条件，只用 `catch(Exception)` 兜不住后者。
