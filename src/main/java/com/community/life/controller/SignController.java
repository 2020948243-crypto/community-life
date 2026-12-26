package com.community.life.controller;

import com.community.life.common.Result;
import com.community.life.dto.SignInVO;
import com.community.life.dto.SignStatusVO;
import com.community.life.service.SignService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sign")
@RequiredArgsConstructor
public class SignController {

    private final SignService signService;

    /** 今日签到；登录校验在 SignService 里通过 UserContext.getUserId() 完成 */
    @PostMapping("/in")
    public Result<SignInVO> signIn() {
        return Result.ok(signService.signIn());
    }

    @GetMapping("/status")
    public Result<SignStatusVO> status() {
        return Result.ok(signService.getStatus());
    }
}
