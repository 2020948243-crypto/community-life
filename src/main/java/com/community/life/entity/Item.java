package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("t_item")
public class Item implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long shopId;
    private String name;

    /** 单价，单位分 */
    private Long priceInCent;

    private String image;

    /** 0下架 1上架 */
    private Integer status;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
