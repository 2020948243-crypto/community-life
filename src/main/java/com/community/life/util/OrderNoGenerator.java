package com.community.life.util;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;

/**
 * 单号生成。
 * <p>
 * 为什么不用 UUID：
 * 1. UUID 是无序的，做唯一索引/主键会让 B+ 树频繁页分裂，插入性能下降；
 * 2. 36 位太长，索引体积大；
 * 3. 不可读，排查问题时没法从单号看出时间。
 * <p>
 * 雪花 ID 是 64 位长整型（时间戳 + 机器号 + 序列号），趋势递增，单号天然带上时间信息。
 * 这里加前缀只是为了人眼区分业务线。
 */
public final class OrderNoGenerator {

    private OrderNoGenerator() {
    }

    /** 商品订单号 */
    public static String shopOrderNo() {
        return "PO" + IdWorker.getIdStr();
    }

    /** 秒杀券订单号 */
    public static String voucherOrderNo() {
        return "VO" + IdWorker.getIdStr();
    }

    /** 本地消息 ID，消费端据此做幂等 */
    public static String messageId() {
        return "MSG" + IdWorker.getIdStr();
    }
}
