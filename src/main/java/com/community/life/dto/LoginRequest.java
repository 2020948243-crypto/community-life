package com.community.life.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class LoginRequest {

    @NotBlank(message = "手机号不能为空")
    private String phone;

    /**
     * 演示项目直接用手机号当密码，不做加密存储。
     * 真实项目这里必须是 BCrypt（自带盐、可调 cost），不能是 MD5：
     * MD5 无盐 => 彩虹表可反查；计算快 => 暴力枚举成本低。
     * 面试被问「密码怎么存」就答这两点。
     */
    @NotBlank(message = "密码不能为空")
    private String password;
}
