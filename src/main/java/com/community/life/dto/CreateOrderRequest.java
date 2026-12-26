package com.community.life.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 下单请求。
 * <p>
 * idemKey 由客户端生成（UUID），重试时必须复用同一个值。
 * 这不是「可选优化」—— 用户网络抖动点两次、网关超时重发，都会变成两次请求，
 * 没有幂等键就只能靠业务去猜「这两笔是不是同一笔」。
 */
@Data
public class CreateOrderRequest {

    @NotNull(message = "商品不能为空")
    private Long itemId;

    @NotNull(message = "数量不能为空")
    @Min(value = 1, message = "数量至少为 1")
    private Integer quantity;

    @NotBlank(message = "幂等键不能为空")
    private String idemKey;
}
