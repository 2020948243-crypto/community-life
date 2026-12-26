package com.community.life.dto;

import lombok.Data;

@Data
public class ShopItemVO {

    private Long id;
    private String name;
    private Long priceInCent;
    private String image;
    private Integer stock;
}
