package com.community.life.controller;

import com.community.life.annotation.RequireRole;
import com.community.life.common.Result;
import com.community.life.dto.MerchantOrderListVO;
import com.community.life.enums.UserRole;
import com.community.life.service.MerchantOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchant/orders")
@RequiredArgsConstructor
public class MerchantOrderController {

    private final MerchantOrderService merchantOrderService;

    /** 当前商户名下所有店铺的订单，游标分页 id desc；ADMIN 看全部 */
    @GetMapping
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<MerchantOrderListVO> list(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) Long lastId,
                                            @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(merchantOrderService.listMerchantOrders(status, lastId, limit));
    }
}
