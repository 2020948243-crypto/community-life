package com.community.life.service;

import com.community.life.entity.LocalMessage;
import com.community.life.mapper.LocalMessageMapper;
import com.community.life.util.OrderNoGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 本地消息表写入。
 * <p>
 * 为什么单独成一个 Bean，而不是写成 VoucherOrderService 里的一个私有方法：
 * Spring 的 @Transactional 靠 AOP 代理实现。同类内部 this.foo() 调用不走代理，
 * 事务注解直接失效 —— 这是新手最常踩、面试官最爱问的坑。
 * <p>
 * 线上表现是「看着加了 @Transactional，实际没回滚」，非常难查。
 * 规避方式有三种：拆到别的 Bean（本项目的做法）、
 * 注入自身代理（@Lazy 自注入）、或者用 TransactionTemplate 手动控制。
 */
@Service
@RequiredArgsConstructor
public class LocalMessageService {

    public static final String TOPIC_VOUCHER_ORDER = "voucher.order.create";

    /** 最大重试次数，超过后进入死信（status=3），不再自动重投 */
    public static final int MAX_RETRY = 5;

    private final LocalMessageMapper localMessageMapper;

    @Transactional(rollbackFor = Exception.class)
    public void append(String topic, String payload) {
        LocalMessage msg = new LocalMessage();
        msg.setMessageId(OrderNoGenerator.messageId());
        msg.setTopic(topic);
        msg.setPayload(payload);
        msg.setStatus(LocalMessage.STATUS_PENDING);
        msg.setRetryCount(0);
        // next_retry_time 决定「最早什么时候可被投递」。
        // 设成当前时间意味着立即可投递；设成 now + N 就是延迟消息。
        msg.setNextRetryTime(java.time.LocalDateTime.now());
        localMessageMapper.insert(msg);
    }
}
