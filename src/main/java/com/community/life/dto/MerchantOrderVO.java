package com.community.life.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class MerchantOrderVO {

    private String orderNo;
    private String status;
    private Long itemId;
    private String itemName;
    private Integer quantity;
    private Long amountInCent;
    private LocalDateTime createTime;
    private LocalDateTime payTime;
    private LocalDateTime acceptTime;
    private LocalDateTime completeTime;
}
