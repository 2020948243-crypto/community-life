package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

@Data
@TableName("t_note")
public class Note implements Serializable {

    private static final long serialVersionUID = 1L;

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long userId;
    private String title;
    private String content;

    /** 图片 URL 数组的 JSON 字符串 */
    private String images;

    private Integer likeCount;

    /** 0删除 1正常 */
    private Integer status;

    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
