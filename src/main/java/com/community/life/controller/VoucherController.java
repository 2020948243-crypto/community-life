package com.community.life.controller;

import com.community.life.annotation.RequireRole;
import com.community.life.common.Result;
import com.community.life.enums.UserRole;
import com.community.life.service.ShopService;
import com.community.life.service.VoucherOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/voucher")
@RequiredArgsConstructor
public class VoucherController {

    private final VoucherOrderService voucherOrderService;
    private final ShopService shopService;

    /** 抢券。返回 orderNo 表示「已受理」，落库是异步的 */
    @PostMapping("/{voucherId}/seckill")
    public Result<String> seckill(@PathVariable Long voucherId) {
        return Result.ok(voucherOrderService.seckill(voucherId));
    }

    /**
     * 活动前预热 Redis 库存。只有管理员能调。
     * 没预热就压测，所有请求都会返回「活动尚未开始」，这是最容易踩的坑。
     */
    @PostMapping("/{voucherId}/warmup")
    @RequireRole(UserRole.ADMIN)
    public Result<Void> warmUp(@PathVariable Long voucherId) {
        voucherOrderService.warmUp(voucherId);
        return Result.ok();
    }

    /** 缓存命中率，压测时用来出简历里的数字 */
    @GetMapping("/cache/stats")
    @RequireRole(UserRole.ADMIN)
    public Result<String> cacheStats() {
        return Result.ok(shopService.cacheStats().toString());
    }
}
