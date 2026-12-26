package com.community.life.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.community.life.common.BizException;
import com.community.life.common.Result;
import com.community.life.common.UserContext;
import com.community.life.dto.LoginRequest;
import com.community.life.entity.User;
import com.community.life.mapper.UserMapper;
import com.community.life.util.JwtUtil;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserMapper userMapper;
    private final JwtUtil jwtUtil;

    /**
     * 登录。演示项目用手机号当密码，不校验密码 —— 真实项目这里必须是
     * 「查用户 -> BCrypt.matches(明文, 密文) -> 签发 token -> 失败计数限流」。
     */
    @PostMapping("/login")
    public Result<Map<String, Object>> login(@Valid @RequestBody LoginRequest req) {
        User user = userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getPhone, req.getPhone()));
        if (user == null) {
            // 统一返回「手机号或密码错误」，不要区分「用户不存在」和「密码错误」：
            throw new BizException(401, "手机号或密码错误");
        }
        String token = jwtUtil.issue(user.getId(), user.getRole());
        Map<String, Object> data = new HashMap<>();
        data.put("token", token);
        data.put("userId", user.getId());
        data.put("nickname", user.getNickname());
        data.put("role", user.getRole());
        return Result.ok(data);
    }

    /** 当前登录用户信息，用于验证 token 是否还有效 */
    @GetMapping("/me")
    public Result<Map<String, Object>> me() {
        Map<String, Object> data = new HashMap<>();
        data.put("userId", UserContext.getUserId());
        data.put("role", UserContext.getRole());
        return Result.ok(data);
    }
}
