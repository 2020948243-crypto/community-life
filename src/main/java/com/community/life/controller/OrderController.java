package com.community.life.controller;

import com.community.life.annotation.RequireRole;
import com.community.life.common.Result;
import com.community.life.dto.CreateOrderRequest;
import com.community.life.dto.OrderVO;
import com.community.life.enums.UserRole;
import com.community.life.service.MerchantOrderService;
import com.community.life.service.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/order")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final MerchantOrderService merchantOrderService;

    /** 下单。要求登录（Service 里调 UserContext.getUserId() 会校验） */
    @PostMapping
    public Result<OrderVO> create(@Valid @RequestBody CreateOrderRequest req) {
        return Result.ok(orderService.create(req));
    }

    @GetMapping("/{orderNo}")
    public Result<OrderVO> detail(@PathVariable String orderNo) {
        return Result.ok(orderService.detail(orderNo));
    }

    /**
     * 模拟支付回调。
     * 真实场景这里是渠道异步通知，必须验签；本项目简化为直接调用。
     * 重点是它必须幂等 —— 支付平台会重复通知，直到你返回成功。
     */
    @PostMapping("/{orderNo}/pay")
    public Result<Void> pay(@PathVariable String orderNo) {
        orderService.pay(orderNo);
        return Result.ok();
    }

    /** 商户接单：PAID -> ACCEPTED；重复接单幂等成功 */
    @PostMapping("/{orderNo}/accept")
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Void> accept(@PathVariable String orderNo) {
        merchantOrderService.accept(orderNo);
        return Result.ok();
    }

    /** 商户完成订单：ACCEPTED -> COMPLETED；重复完成幂等成功 */
    @PostMapping("/{orderNo}/complete")
    @RequireRole({UserRole.MERCHANT, UserRole.ADMIN})
    public Result<Void> complete(@PathVariable String orderNo) {
        merchantOrderService.complete(orderNo);
        return Result.ok();
    }
}
