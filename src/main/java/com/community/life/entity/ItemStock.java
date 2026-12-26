package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 库存单独成表：高并发写热点，与商品信息分离，避免锁住商品详情查询。
 */
@Data
@TableName("t_item_stock")
public class ItemStock {

    @TableId
    private Long itemId;

    private Integer stock;

    private Integer version;

    private LocalDateTime updateTime;
}
