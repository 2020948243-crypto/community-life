package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.mapper.VoucherMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VoucherOrderServiceTest {

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private VoucherMapper voucherMapper;

    @Mock
    private LocalMessageService localMessageService;

    @Mock
    private ObjectMapper objectMapper;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private SetOperations<String, String> setOperations;

    @InjectMocks
    private VoucherOrderService service;

    @BeforeEach
    void setUp() {
        UserContext.set(1L, "USER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void seckill_whenNotWarmed_throws() {
        stubScriptResult(3L);

        assertThatThrownBy(() -> service.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("活动尚未开始");
    }

    @Test
    void seckill_whenNoStock_throws() {
        stubScriptResult(1L);

        assertThatThrownBy(() -> service.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("券已抢完");
    }

    @Test
    void seckill_whenDuplicate_throws() {
        stubScriptResult(2L);

        assertThatThrownBy(() -> service.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("每人限领一张");
    }

    @Test
    void seckill_success_appendsLocalMessage() throws Exception {
        stubScriptResult(0L);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");

        String orderNo = service.seckill(1L);

        assertThat(orderNo).startsWith("VO");
        verify(localMessageService).append(
                eq(LocalMessageService.TOPIC_VOUCHER_ORDER), eq("{}"));
    }

    @Test
    void seckill_whenMessageAppendFails_restoresRedis() throws Exception {
        stubScriptResult(0L);
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        doThrow(new RuntimeException("db down"))
                .when(localMessageService).append(anyString(), anyString());
        when(redis.opsForValue()).thenReturn(valueOperations);
        when(redis.opsForSet()).thenReturn(setOperations);

        assertThatThrownBy(() -> service.seckill(1L))
                .isInstanceOf(BizException.class)
                .hasMessage("下单失败，请重试");

        // 必须把 Lua 扣掉的库存和用户标记还回去
        verify(valueOperations).increment("voucher:stock:1");
        verify(setOperations).remove("voucher:users:1", "1");
        verifyNoInteractions(voucherMapper);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void stubScriptResult(long result) {
        doReturn(result).when(redis).execute(
                any(RedisScript.class), anyList(), any());
    }
}
