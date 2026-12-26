package com.community.life.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class MerchantOrderListVO {

    private List<MerchantOrderVO> list;

    /** 下一页游标：本页最后一条 id；没有下一页为 null */
    private Long nextCursor;
}
