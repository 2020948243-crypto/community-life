package com.community.life.enums;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 订单状态机。
 * <p>
 * 只允许这些迁移，其余一律拒绝。状态机放在枚举里而不是 Service 里，
 * 是因为它是纯业务规则，不依赖框架，可以直接单测。
 * <pre>
 * CREATED ──> PAID       （支付成功）
 * CREATED ──> CANCELLED  （用户主动取消）
 * CREATED ──> CLOSED     （超时未支付，定时任务关闭并回滚库存）
 * PAID    ──> ACCEPTED   （商户接单）
 * ACCEPTED──> COMPLETED  （商户完成）
 * COMPLETED / CANCELLED / CLOSED （终态，不可回退）
 * </pre>
 */
public enum OrderStatus {

    CREATED,
    PAID,
    ACCEPTED,
    COMPLETED,
    CANCELLED,
    CLOSED;

    private static final Map<OrderStatus, Set<OrderStatus>> TRANSITIONS = Map.of(
            CREATED, EnumSet.of(PAID, CANCELLED, CLOSED),
            PAID, EnumSet.of(ACCEPTED),
            ACCEPTED, EnumSet.of(COMPLETED),
            COMPLETED, Collections.emptySet(),
            CANCELLED, Collections.emptySet(),
            CLOSED, Collections.emptySet()
    );

    public boolean canTransitTo(OrderStatus target) {
        if (target == null || target == this) {
            return false;
        }
        Set<OrderStatus> allowed = TRANSITIONS.getOrDefault(this, Collections.emptySet());
        return allowed.contains(target);
    }

    public boolean isFinal() {
        return TRANSITIONS.getOrDefault(this, Collections.emptySet()).isEmpty();
    }
}
