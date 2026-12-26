package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.OrderVO;
import com.community.life.entity.Item;
import com.community.life.entity.ShopOrder;
import com.community.life.mapper.ItemMapper;
import com.community.life.mapper.ItemStockMapper;
import com.community.life.mapper.ShopOrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RDelayedQueue;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private ShopOrderMapper orderMapper;

    @Mock
    private ItemMapper itemMapper;

    @Mock
    private ItemStockMapper stockMapper;

    @Mock
    private RDelayedQueue<String> delayedQueue;

    @InjectMocks
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(orderService, "timeoutSeconds", 30L);
        UserContext.set(1L, "USER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void create_whenIdemKeyExists_returnsExistingWithoutDeducting() {
        when(orderMapper.selectByIdemKey(1L, "idem-1")).thenReturn(existingOrder());

        OrderVO vo = orderService.create(request("idem-1"));

        assertThat(vo.getOrderNo()).isEqualTo("PO-EXISTED");
        verifyNoInteractions(itemMapper, stockMapper);
        verify(orderMapper, never()).insert(any(ShopOrder.class));
    }

    @Test
    void create_whenItemMissing_throws400() {
        when(itemMapper.selectById(1L)).thenReturn(null);

        assertThatThrownBy(() -> orderService.create(request("idem-2")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("商品不存在或已下架");

        verifyNoInteractions(stockMapper);
    }

    @Test
    void create_whenStockNotEnough_throws400AndDoesNotInsert() {
        when(itemMapper.selectById(1L)).thenReturn(item());
        when(stockMapper.deduct(1L, 1)).thenReturn(0);

        assertThatThrownBy(() -> orderService.create(request("idem-3")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("库存不足");

        verify(orderMapper, never()).insert(any(ShopOrder.class));
    }

    @Test
    void create_whenInsertHitsUniqueIndex_throws409() {
        when(itemMapper.selectById(1L)).thenReturn(item());
        when(stockMapper.deduct(1L, 1)).thenReturn(1);
        when(orderMapper.insert(any(ShopOrder.class)))
                .thenThrow(new DuplicateKeyException("uk_order_idem"));

        assertThatThrownBy(() -> orderService.create(request("idem-4")))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(409))
                .hasMessage("订单正在处理中，请稍后重试");
    }

    private CreateOrderRequest request(String idemKey) {
        CreateOrderRequest req = new CreateOrderRequest();
        req.setItemId(1L);
        req.setQuantity(1);
        req.setIdemKey(idemKey);
        return req;
    }

    private Item item() {
        Item item = new Item();
        item.setId(1L);
        item.setShopId(1L);
        item.setName("测试商品");
        item.setPriceInCent(1000L);
        item.setStatus(1);
        return item;
    }

    private ShopOrder existingOrder() {
        ShopOrder order = new ShopOrder();
        order.setId(1L);
        order.setOrderNo("PO-EXISTED");
        order.setItemId(1L);
        order.setQuantity(1);
        order.setAmountInCent(1000L);
        order.setStatus("CREATED");
        order.setCreateTime(LocalDateTime.now());
        return order;
    }
}
