package com.community.life.config;

import com.community.life.interceptor.AuthInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor authInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(authInterceptor)
                // 全部接口都过拦截器，再在 preHandle 里按注解决定放不放行。
                // 比「这里 exclude 一堆路径」更可控：权限声明跟着接口走，
                // 新增接口忘了配 excludePath 也不会突然变成匿名可访问。
                .addPathPatterns("/api/**");
    }
}
