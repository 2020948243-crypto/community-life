package com.community.life.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateItemRequest {

    /** 字段为 null 表示不修改；库存不走这个接口 */
    @Size(min = 1, max = 64, message = "商品名称长度为 1~64")
    private String name;

    @Min(value = 0, message = "价格不能为负")
    private Long priceInCent;

    @Size(max = 255, message = "图片地址过长")
    private String image;

    @Min(value = 0, message = "状态只能是 0 或 1")
    @Max(value = 1, message = "状态只能是 0 或 1")
    private Integer status;
}
