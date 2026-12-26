package com.community.life.dto;

import lombok.Data;

import java.time.LocalDateTime;

@Data
public class NoteVO {

    private Long id;
    private String title;

    /** 列表页截断到 100 字，详情页返回完整内容 */
    private String content;

    private String images;
    private Integer likeCount;
    private Long authorId;
    private String authorNickname;
    private String authorAvatar;
    private LocalDateTime createTime;

    /** 当前登录用户是否点过赞；匿名访问为 false */
    private Boolean liked;
}
