package com.community.life.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateItemRequest {

    @NotNull(message = "店铺不能为空")
    private Long shopId;

    @NotBlank(message = "商品名称不能为空")
    @Size(max = 64, message = "商品名称最多 64 字")
    private String name;

    /** 单价（分） */
    @NotNull(message = "价格不能为空")
    @Min(value = 0, message = "价格不能为负")
    private Long priceInCent;

    @Size(max = 255, message = "图片地址过长")
    private String image;

    /** 初始库存，不传按 0 处理 */
    @Min(value = 0, message = "库存不能为负")
    private Integer stock;
}
