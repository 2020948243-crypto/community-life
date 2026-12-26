package com.community.life.dto;

import com.community.life.entity.ShopOrder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
public class OrderVO {

    private String orderNo;
    private Long itemId;
    private Integer quantity;
    private Long amountInCent;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime acceptTime;
    private LocalDateTime completeTime;

    public static OrderVO of(ShopOrder o) {
        OrderVO vo = new OrderVO();
        vo.setOrderNo(o.getOrderNo());
        vo.setItemId(o.getItemId());
        vo.setQuantity(o.getQuantity());
        vo.setAmountInCent(o.getAmountInCent());
        vo.setStatus(o.getStatus());
        vo.setCreateTime(o.getCreateTime());
        vo.setAcceptTime(o.getAcceptTime());
        vo.setCompleteTime(o.getCompleteTime());
        return vo;
    }
}
