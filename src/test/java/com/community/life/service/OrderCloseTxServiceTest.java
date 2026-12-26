package com.community.life.service;

import com.community.life.entity.ShopOrder;
import com.community.life.mapper.ItemStockMapper;
import com.community.life.mapper.ShopOrderMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderCloseTxServiceTest {

    @Mock
    private ShopOrderMapper orderMapper;

    @Mock
    private ItemStockMapper stockMapper;

    @InjectMocks
    private OrderCloseTxService service;

    @Test
    void close_whenStillCreated_casSucceedsAndRestoresStock() {
        when(orderMapper.selectById(1L)).thenReturn(order());
        when(orderMapper.casStatus(1L, "CREATED", "CLOSED")).thenReturn(1);

        boolean closed = service.closeIfStillCreated(1L);

        assertThat(closed).isTrue();
        verify(stockMapper).restore(1L, 2);
    }

    @Test
    void close_whenStatusAlreadyChanged_doesNotRestoreStock() {
        when(orderMapper.selectById(1L)).thenReturn(order());
        when(orderMapper.casStatus(1L, "CREATED", "CLOSED")).thenReturn(0);

        boolean closed = service.closeIfStillCreated(1L);

        assertThat(closed).isFalse();
        verifyNoInteractions(stockMapper);
    }

    @Test
    void close_whenOrderMissing_returnsFalse() {
        when(orderMapper.selectById(1L)).thenReturn(null);

        boolean closed = service.closeIfStillCreated(1L);

        assertThat(closed).isFalse();
        verifyNoInteractions(stockMapper);
    }

    private ShopOrder order() {
        ShopOrder order = new ShopOrder();
        order.setId(1L);
        order.setItemId(1L);
        order.setQuantity(2);
        order.setStatus("CREATED");
        return order;
    }
}
