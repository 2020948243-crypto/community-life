-- =====================================================================
-- 秒杀预扣脚本
--
-- 为什么必须用 Lua：Redis 保证单个脚本的原子执行。如果拆成
--   GET stock -> if > 0 -> DECR -> SISMEMBER -> SADD
-- 中间任何一步之间都可能插入别的客户端命令，超卖和重复下单都会发生。
--
-- KEYS[1] = voucher:stock:{voucherId}   剩余库存
-- KEYS[2] = voucher:users:{voucherId}   已成功抢到的 userId 集合
-- ARGV[1] = userId
--
-- 返回：
--   0 抢到
--   1 库存不足
--   2 重复下单
--   3 缓存未预热
-- =====================================================================
local stock = redis.call('get', KEYS[1])
if stock == false then
    return 3
end

if tonumber(stock) <= 0 then
    return 1
end

if redis.call('sismember', KEYS[2], ARGV[1]) == 1 then
    return 2
end

redis.call('decr', KEYS[1])
redis.call('sadd', KEYS[2], ARGV[1])
return 0
