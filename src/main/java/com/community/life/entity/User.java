package com.community.life.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("t_user")
public class User {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String phone;
    private String nickname;
    private String avatar;

    /** 见 UserRole，库里存字符串便于排查 */
    private String role;

    private Integer points;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}
