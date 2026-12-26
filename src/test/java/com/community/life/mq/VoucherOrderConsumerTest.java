package com.community.life.mq;

import com.community.life.dto.VoucherOrderMessage;
import com.community.life.entity.VoucherOrder;
import com.community.life.mapper.VoucherMapper;
import com.community.life.mapper.VoucherOrderMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VoucherOrderConsumerTest {

    @Mock
    private VoucherOrderMapper voucherOrderMapper;

    @Mock
    private VoucherMapper voucherMapper;

    @InjectMocks
    private VoucherOrderConsumer consumer;

    @Test
    void handle_whenBusinessUniqueIndexHit_doesNotDeductStock() {
        when(voucherOrderMapper.insert(any(VoucherOrder.class)))
                .thenThrow(new DuplicateKeyException("uk_voucher_user"));

        consumer.handle(message());

        // 唯一索引拦住 = 这条消息之前消费过，不能再扣一次账面库存
        verifyNoInteractions(voucherMapper);
    }

    @Test
    void handle_whenInsertSucceeds_deductsAccountStock() {
        when(voucherOrderMapper.insert(any(VoucherOrder.class))).thenReturn(1);
        when(voucherMapper.deductStock(1L)).thenReturn(1);

        consumer.handle(message());

        verify(voucherMapper).deductStock(1L);
    }

    private VoucherOrderMessage message() {
        return new VoucherOrderMessage(1L, 1L, "VO-TEST-1");
    }
}
