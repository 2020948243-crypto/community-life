package com.community.life.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateNoteRequest {

    @NotBlank(message = "标题不能为空")
    @Size(max = 100, message = "标题最多 100 字")
    private String title;

    @NotBlank(message = "内容不能为空")
    private String content;

    /** 图片 URL 数组的 JSON 字符串，可选 */
    @Size(max = 1000, message = "图片地址过长")
    private String images;
}
