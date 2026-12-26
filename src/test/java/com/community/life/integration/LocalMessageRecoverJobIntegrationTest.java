package com.community.life.integration;

import com.community.life.job.LocalMessageRecoverJob;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class LocalMessageRecoverJobIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private LocalMessageRecoverJob recoverJob;

    @Test
    void recover_stuckSentMessages_retriesOrDeadLetters() {
        jdbc.update("insert into t_local_message"
                + "(message_id, topic, payload, status, retry_count, next_retry_time, create_time, update_time) "
                + "values ('m-stuck-retry', 'voucher.order.create', '{}', 1, 0, now(), now(), now() - interval 2 minute)");
        jdbc.update("insert into t_local_message"
                + "(message_id, topic, payload, status, retry_count, next_retry_time, create_time, update_time) "
                + "values ('m-stuck-dead', 'voucher.order.create', '{}', 1, 5, now(), now(), now() - interval 2 minute)");
        jdbc.update("insert into t_local_message"
                + "(message_id, topic, payload, status, retry_count, next_retry_time, create_time, update_time) "
                + "values ('m-fresh', 'voucher.order.create', '{}', 1, 0, now(), now(), now())");

        recoverJob.recover();

        assertThat(statusOf("m-stuck-retry")).isZero();
        assertThat(retryCountOf("m-stuck-retry")).isEqualTo(1);
        assertThat(nextRetryTimeOf("m-stuck-retry")).isAfter(LocalDateTime.now());

        assertThat(statusOf("m-stuck-dead")).isEqualTo(3);
        assertThat(retryCountOf("m-stuck-dead")).isEqualTo(5);

        // 刚 sent 的消息还没超过 60 秒，不能回收
        assertThat(statusOf("m-fresh")).isEqualTo(1);
        assertThat(retryCountOf("m-fresh")).isZero();
    }

    private int statusOf(String messageId) {
        Integer value = jdbc.queryForObject(
                "select status from t_local_message where message_id = ?",
                Integer.class, messageId);
        return value == null ? -1 : value;
    }

    private int retryCountOf(String messageId) {
        Integer value = jdbc.queryForObject(
                "select retry_count from t_local_message where message_id = ?",
                Integer.class, messageId);
        return value == null ? -1 : value;
    }

    private LocalDateTime nextRetryTimeOf(String messageId) {
        return jdbc.queryForObject(
                "select next_retry_time from t_local_message where message_id = ?",
                LocalDateTime.class, messageId);
    }
}
