package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("t_shop")
public class Shop {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long merchantId;
    private String name;
    private Integer typeId;
    private String address;

    /** 经纬度，用于 Redis GEO 附近商户 */
    private Double x;
    private Double y;

    /** 0待审核 1正常 2封禁 */
    private Integer status;

    private Integer score;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
