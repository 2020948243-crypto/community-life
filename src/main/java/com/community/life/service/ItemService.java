package com.community.life.service;

import com.community.life.common.BizException;
import com.community.life.dto.CreateItemRequest;
import com.community.life.dto.ShopItemVO;
import com.community.life.dto.UpdateItemRequest;
import com.community.life.dto.UpdateStockRequest;
import com.community.life.entity.Item;
import com.community.life.entity.ItemStock;
import com.community.life.entity.Shop;
import com.community.life.mapper.ItemMapper;
import com.community.life.mapper.ItemStockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 商户商品与库存管理。
 * <p>
 * 所有写操作都先做店铺归属校验：非 ADMIN 只能操作 merchant_id 等于自己 userId 的店铺。
 * 归属校验统一复用 ShopService.assertOwnedByCurrentUser，不在各处复制判断。
 */
@Service
@RequiredArgsConstructor
public class ItemService {

    private static final int ITEM_STATUS_ON = 1;

    private final ItemMapper itemMapper;
    private final ItemStockMapper itemStockMapper;
    private final ShopService shopService;

    /** 店铺上架商品列表（含库存）；店铺不存在返回 404 */
    public List<ShopItemVO> listShopItems(Long shopId) {
        shopService.requireShop(shopId);
        return itemMapper.selectShopItems(shopId);
    }

    /** 商户新增商品：同一事务插商品 + 库存行，库存默认 0 */
    @Transactional(rollbackFor = Exception.class)
    public Long create(CreateItemRequest req) {
        Shop shop = shopService.requireShop(req.getShopId());
        shopService.assertOwnedByCurrentUser(shop);

        Item item = new Item();
        item.setShopId(req.getShopId());
        item.setName(req.getName());
        item.setPriceInCent(req.getPriceInCent());
        item.setImage(req.getImage());
        item.setStatus(ITEM_STATUS_ON);
        itemMapper.insert(item);

        ItemStock stock = new ItemStock();
        stock.setItemId(item.getId());
        stock.setStock(req.getStock() == null ? 0 : req.getStock());
        itemStockMapper.insert(stock);
        return item.getId();
    }

    /** 修改商品基础信息；不允许改库存，库存走 updateStock */
    public void update(Long itemId, UpdateItemRequest req) {
        Item item = requireItem(itemId);
        Shop shop = shopService.requireShop(item.getShopId());
        shopService.assertOwnedByCurrentUser(shop);

        if (req.getName() == null && req.getPriceInCent() == null
                && req.getImage() == null && req.getStatus() == null) {
            throw new BizException(400, "没有可更新的字段");
        }

        Item update = new Item();
        update.setId(itemId);
        update.setName(req.getName());
        update.setPriceInCent(req.getPriceInCent());
        update.setImage(req.getImage());
        update.setStatus(req.getStatus());
        int affected = itemMapper.updateById(update);
        if (affected == 0) {
            throw new BizException(404, "商品不存在");
        }
    }

    /**
     * 绝对值设置库存：先 insert ignore 补齐历史缺失行，再 update。
     * 这是管理动作，不做条件扣减；下单扣减仍然走 ItemStockMapper.deduct。
     */
    @Transactional(rollbackFor = Exception.class)
    public int updateStock(Long itemId, UpdateStockRequest req) {
        Item item = requireItem(itemId);
        Shop shop = shopService.requireShop(item.getShopId());
        shopService.assertOwnedByCurrentUser(shop);

        itemStockMapper.insertIgnore(itemId);
        itemStockMapper.updateStockAbsolute(itemId, req.getStock());

        ItemStock latest = itemStockMapper.selectById(itemId);
        return latest == null || latest.getStock() == null ? req.getStock() : latest.getStock();
    }

    private Item requireItem(Long itemId) {
        Item item = itemMapper.selectById(itemId);
        if (item == null) {
            throw new BizException(404, "商品不存在");
        }
        return item;
    }
}
