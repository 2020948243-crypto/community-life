#!/usr/bin/env bash
# 跑 N 轮缓存对比压测：每轮重启服务 + 清空 shop:* 缓存，保证冷启动条件一致
# 用法：bash run_cache_bench.sh 3
set -u
ROUNDS=${1:-3}
JAVA="/d/JAdevelop/idea/IntelliJ IDEA 2025.1/jbr/bin/java.exe"
JAR="target/community-life-1.0.0.jar"
REDIS_CLI="/d/JAdevelop/Redis-x64-3.2.100/redis-cli.exe"
JMETER="/d/JAdevelop/jmeter/apache-jmeter-5.6.3/bin/jmeter"
PY="C:/Users/Liu/AppData/Local/Programs/Python/Python310/python.exe"

cd "$(dirname "$0")"
APP_DIR="../../"

for r in $(seq 1 "$ROUNDS"); do
  echo "===== round $r ====="
  # 1. 停服务
  PID=$(netstat -ano 2>/dev/null | grep ":8080 " | grep LISTENING | awk '{print $5}' | head -1)
  [ -n "$PID" ] && taskkill //PID "$PID" //F > /dev/null 2>&1
  sleep 2
  # 2. 清 shop:* 缓存键
  "$REDIS_CLI" -p 6379 eval "local t=redis.call('keys','shop:*') for i=1,#t do redis.call('del',t[i]) end return #t" 0 > /dev/null
  # 3. 启动服务（关掉 SQL 日志，避免污染 RT）
  ( cd "$APP_DIR" && "$JAVA" -Xms512m -Xmx1g -jar "$JAR" --server.port=8080 \
      --mybatis-plus.configuration.log-impl=org.apache.ibatis.logging.nologging.NoLoggingImpl \
      --logging.level.com.community.life=warn --logging.level.root=warn > /tmp/app-bench.log 2>&1 & )
  # 4. 等就绪
  for i in $(seq 1 60); do
    code=$(curl -s --noproxy '*' -o /dev/null -w "%{http_code}" http://127.0.0.1:8080/api/shop/1 2>/dev/null)
    [ "$code" = "200" ] && break
    sleep 1
  done
  sleep 2
  # 5. 压测
  "$JMETER" -n -t cache-compare.jmx -l "round${r}.csv" -j "round${r}.log" > /dev/null 2>&1
  "$PY" parse_result.py "round${r}.csv"
done
