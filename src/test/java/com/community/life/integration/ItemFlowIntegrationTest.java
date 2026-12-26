package com.community.life.integration;

import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.dto.CreateItemRequest;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.ShopItemVO;
import com.community.life.dto.UpdateItemRequest;
import com.community.life.dto.UpdateStockRequest;
import com.community.life.entity.Shop;
import com.community.life.service.ItemService;
import com.community.life.service.OrderService;
import com.community.life.service.ShopService;
import com.community.life.support.AbstractIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ItemFlowIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private ItemService itemService;

    @Autowired
    private ShopService shopService;

    @Autowired
    private OrderService orderService;

    @BeforeEach
    void seedSecondMerchant() {
        // 商户 B：id=4，店铺 2，商品 2
        jdbc.update("insert into t_user(id, phone, nickname, role) "
                + "values (4, '13900000002', '商户B', 'MERCHANT')");
        jdbc.update("insert into t_shop(id, merchant_id, name, type_id, address, status) "
                + "values (2, 4, '商户B的店', 1, '地址B', 1)");
        jdbc.update("insert into t_item(id, shop_id, name, price_in_cent, status) "
                + "values (2, 2, '商户B的商品', 500, 1)");
        jdbc.update("insert into t_item_stock(item_id, stock) values (2, 50)");
    }

    @AfterEach
    void clearUserContext() {
        UserContext.clear();
    }

    @Test
    void merchant_cannotOperateOtherMerchantsShopItemAndStock() {
        UserContext.set(4L, "MERCHANT");

        Shop shopUpdate = new Shop();
        shopUpdate.setId(1L);
        shopUpdate.setName("越权改店铺");
        assertThatThrownBy(() -> shopService.update(shopUpdate))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(403))
                .hasMessage("无权操作该店铺");
        assertThat(jdbc.queryForObject("select name from t_shop where id = 1", String.class))
                .isEqualTo("测试店");

        CreateItemRequest createReq = new CreateItemRequest();
        createReq.setShopId(1L);
        createReq.setName("越权商品");
        createReq.setPriceInCent(100L);
        assertThatThrownBy(() -> itemService.create(createReq))
                .isInstanceOf(BizException.class)
                .hasMessage("无权操作该店铺");

        UpdateItemRequest itemUpdate = new UpdateItemRequest();
        itemUpdate.setName("越权改商品");
        assertThatThrownBy(() -> itemService.update(1L, itemUpdate))
                .isInstanceOf(BizException.class)
                .hasMessage("无权操作该店铺");

        UpdateStockRequest stockUpdate = new UpdateStockRequest();
        stockUpdate.setStock(1);
        assertThatThrownBy(() -> itemService.updateStock(1L, stockUpdate))
                .isInstanceOf(BizException.class)
                .hasMessage("无权操作该店铺");
        assertThat(stockOf(1)).isEqualTo(100);
    }

    @Test
    void admin_canOperateAnyShopItemAndStock() {
        UserContext.set(3L, "ADMIN");

        Shop shopUpdate = new Shop();
        shopUpdate.setId(1L);
        shopUpdate.setName("管理员改名");
        shopService.update(shopUpdate);
        assertThat(jdbc.queryForObject("select name from t_shop where id = 1", String.class))
                .isEqualTo("管理员改名");

        UpdateItemRequest itemUpdate = new UpdateItemRequest();
        itemUpdate.setName("管理员改商品名");
        itemUpdate.setStatus(0);
        itemService.update(1L, itemUpdate);
        assertThat(jdbc.queryForObject("select name from t_item where id = 1", String.class))
                .isEqualTo("管理员改商品名");
        assertThat(jdbc.queryForObject("select status from t_item where id = 1", Integer.class))
                .isZero();

        UpdateStockRequest stockUpdate = new UpdateStockRequest();
        stockUpdate.setStock(66);
        int latest = itemService.updateStock(1L, stockUpdate);
        assertThat(latest).isEqualTo(66);
        assertThat(stockOf(1)).isEqualTo(66);
    }

    @Test
    void anonymous_cannotManage() {
        UserContext.clear();

        Shop shopUpdate = new Shop();
        shopUpdate.setId(1L);
        shopUpdate.setName("匿名修改");
        assertThatThrownBy(() -> shopService.update(shopUpdate))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(401));

        CreateItemRequest createReq = new CreateItemRequest();
        createReq.setShopId(1L);
        createReq.setName("匿名商品");
        createReq.setPriceInCent(100L);
        assertThatThrownBy(() -> itemService.create(createReq))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(401));

        UpdateStockRequest stockUpdate = new UpdateStockRequest();
        stockUpdate.setStock(1);
        assertThatThrownBy(() -> itemService.updateStock(1L, stockUpdate))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(401));
    }

    @Test
    void merchant_createItem_createsStockRowAndListVisibilityFollowsStatus() {
        UserContext.set(2L, "MERCHANT");

        CreateItemRequest req = new CreateItemRequest();
        req.setShopId(1L);
        req.setName("新品上架");
        req.setPriceInCent(1234L);
        req.setImage("https://example.com/item.jpg");
        req.setStock(7);
        Long itemId = itemService.create(req);

        assertThat(jdbc.queryForObject(
                "select name from t_item where id = ?", String.class, itemId))
                .isEqualTo("新品上架");
        assertThat(stockOf(itemId)).isEqualTo(7);

        List<ShopItemVO> items = itemService.listShopItems(1L);
        assertThat(items).anyMatch(i -> i.getId().equals(itemId)
                && i.getStock() == 7
                && i.getPriceInCent() == 1234L);

        UpdateItemRequest off = new UpdateItemRequest();
        off.setStatus(0);
        itemService.update(itemId, off);
        assertThat(itemService.listShopItems(1L))
                .noneMatch(i -> i.getId().equals(itemId));

        UpdateItemRequest on = new UpdateItemRequest();
        on.setStatus(1);
        itemService.update(itemId, on);
        assertThat(itemService.listShopItems(1L))
                .anyMatch(i -> i.getId().equals(itemId));

        // 不传 stock 默认 0
        CreateItemRequest zeroStockReq = new CreateItemRequest();
        zeroStockReq.setShopId(1L);
        zeroStockReq.setName("默认零库存");
        zeroStockReq.setPriceInCent(1L);
        Long zeroItemId = itemService.create(zeroStockReq);
        assertThat(stockOf(zeroItemId)).isZero();

        assertThatThrownBy(() -> itemService.listShopItems(999L))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(404));
    }

    @Test
    void stockUpdate_affectsOrderDeduction() {
        UserContext.set(2L, "MERCHANT");
        UpdateStockRequest zero = new UpdateStockRequest();
        zero.setStock(0);
        assertThat(itemService.updateStock(1L, zero)).isZero();
        assertThat(stockOf(1)).isZero();

        UserContext.set(1L, "USER");
        CreateOrderRequest orderReq = new CreateOrderRequest();
        orderReq.setItemId(1L);
        orderReq.setQuantity(1);
        orderReq.setIdemKey("stock-zero");
        assertThatThrownBy(() -> orderService.create(orderReq))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("库存不足");

        UserContext.set(2L, "MERCHANT");
        UpdateStockRequest five = new UpdateStockRequest();
        five.setStock(5);
        assertThat(itemService.updateStock(1L, five)).isEqualTo(5);
        assertThat(stockOf(1)).isEqualTo(5);

        UserContext.set(1L, "USER");
        CreateOrderRequest orderReq2 = new CreateOrderRequest();
        orderReq2.setItemId(1L);
        orderReq2.setQuantity(2);
        orderReq2.setIdemKey("stock-five");
        orderService.create(orderReq2);
        assertThat(stockOf(1)).isEqualTo(3);
    }
}
