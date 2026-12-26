package com.community.life.enums;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrderStatusTest {

    @Test
    void transitions_matchExtendedStateMachine() {
        assertThat(OrderStatus.CREATED.canTransitTo(OrderStatus.PAID)).isTrue();
        assertThat(OrderStatus.CREATED.canTransitTo(OrderStatus.CLOSED)).isTrue();
        assertThat(OrderStatus.CREATED.canTransitTo(OrderStatus.CANCELLED)).isTrue();
        assertThat(OrderStatus.CREATED.canTransitTo(OrderStatus.ACCEPTED)).isFalse();

        assertThat(OrderStatus.PAID.canTransitTo(OrderStatus.ACCEPTED)).isTrue();
        assertThat(OrderStatus.PAID.canTransitTo(OrderStatus.COMPLETED)).isFalse();
        assertThat(OrderStatus.PAID.isFinal()).isFalse();

        assertThat(OrderStatus.ACCEPTED.canTransitTo(OrderStatus.COMPLETED)).isTrue();
        assertThat(OrderStatus.ACCEPTED.canTransitTo(OrderStatus.ACCEPTED)).isFalse();
        assertThat(OrderStatus.ACCEPTED.isFinal()).isFalse();

        assertThat(OrderStatus.COMPLETED.isFinal()).isTrue();
        assertThat(OrderStatus.CANCELLED.isFinal()).isTrue();
        assertThat(OrderStatus.CLOSED.isFinal()).isTrue();
        assertThat(OrderStatus.COMPLETED.canTransitTo(OrderStatus.ACCEPTED)).isFalse();
    }
}
