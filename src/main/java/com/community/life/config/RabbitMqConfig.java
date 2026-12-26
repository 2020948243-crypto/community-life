package com.community.life.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 秒杀券订单的消息拓扑。
 * <p>
 * 业务队列绑定死信交换机：消费失败时 basicNack(requeue=false) 的消息会进入 DLQ 留存，
 * 不做自动重投；重投由本地消息表的回收任务负责，这样重试次数和退避节奏始终由 DB 控制。
 */
@Configuration
public class RabbitMqConfig {

    public static final String VOUCHER_ORDER_EXCHANGE = "voucher.order.exchange";
    public static final String VOUCHER_ORDER_QUEUE = "voucher.order.create.queue";
    public static final String VOUCHER_ORDER_ROUTING_KEY = "voucher.order.create";

    public static final String VOUCHER_ORDER_DLX = "voucher.order.dlx";
    public static final String VOUCHER_ORDER_DLQ = "voucher.order.create.dlq";
    public static final String VOUCHER_ORDER_DEAD_ROUTING_KEY = "voucher.order.create.dead";

    private static final String ARG_DLX = "x-dead-letter-exchange";
    private static final String ARG_DLK = "x-dead-letter-routing-key";

    @Bean
    public DirectExchange voucherOrderExchange() {
        return ExchangeBuilder.directExchange(VOUCHER_ORDER_EXCHANGE).durable(true).build();
    }

    @Bean
    public Queue voucherOrderQueue() {
        return QueueBuilder.durable(VOUCHER_ORDER_QUEUE)
                .withArgument(ARG_DLX, VOUCHER_ORDER_DLX)
                .withArgument(ARG_DLK, VOUCHER_ORDER_DEAD_ROUTING_KEY)
                .build();
    }

    @Bean
    public Binding voucherOrderBinding(
            @Qualifier("voucherOrderQueue") Queue voucherOrderQueue,
            @Qualifier("voucherOrderExchange") DirectExchange voucherOrderExchange) {
        return BindingBuilder.bind(voucherOrderQueue)
                .to(voucherOrderExchange)
                .with(VOUCHER_ORDER_ROUTING_KEY);
    }

    @Bean
    public DirectExchange voucherOrderDlx() {
        return ExchangeBuilder.directExchange(VOUCHER_ORDER_DLX).durable(true).build();
    }

    @Bean
    public Queue voucherOrderDlq() {
        return QueueBuilder.durable(VOUCHER_ORDER_DLQ).build();
    }

    @Bean
    public Binding voucherOrderDlqBinding(
            @Qualifier("voucherOrderDlq") Queue voucherOrderDlq,
            @Qualifier("voucherOrderDlx") DirectExchange voucherOrderDlx) {
        return BindingBuilder.bind(voucherOrderDlq)
                .to(voucherOrderDlx)
                .with(VOUCHER_ORDER_DEAD_ROUTING_KEY);
    }
}
