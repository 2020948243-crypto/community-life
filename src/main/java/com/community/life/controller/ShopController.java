package com.community.life.controller;

import com.community.life.annotation.RequireRole;
import com.community.life.common.Result;
import com.community.life.dto.ShopItemVO;
import com.community.life.entity.Shop;
import com.community.life.enums.UserRole;
import com.community.life.service.ItemService;
import com.community.life.service.ShopService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/shop")
@RequiredArgsConstructor
public class ShopController {

    private final ShopService shopService;
    private final ItemService itemService;

    /** 店铺详情：无需登录，匿名可访问（不加 @RequireRole 即可） */
    @GetMapping("/{id}")
    public Result<Shop> detail(@PathVariable Long id) {
        return Result.ok(shopService.getById(id));
    }

    /** 修改店铺：只有商户和管理员能调；归属校验在 ShopService.update 中 */
    @PutMapping("/{id}")
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Void> update(@PathVariable Long id, @RequestBody Shop shop) {
        // 把路径参数覆盖进 body，防止用 body 里的 id 去改别人的店铺。
        // 「以路径为准」是防止 ID 篡改的基本习惯。
        shop.setId(id);
        shopService.update(shop);
        return Result.ok();
    }

    /** 店铺上架商品列表：匿名可访问，不加缓存，避免影响店铺详情压测口径 */
    @GetMapping("/{id}/items")
    public Result<List<ShopItemVO>> items(@PathVariable Long id) {
        return Result.ok(itemService.listShopItems(id));
    }
}
