package com.community.life.interceptor;

import com.community.life.annotation.RequireRole;
import com.community.life.common.BizException;
import com.community.life.common.UserContext;
import com.community.life.util.JwtUtil;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;

/**
 * 登录校验 + 角色校验。
 * <p>
 * 只做一件事：把 token 翻译成 UserContext，再按 @RequireRole 判断。
 * 业务代码里不再出现任何「取 token / 解析 / 判空」，这才是拦截器的价值。
 */
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    private static final String BEARER = "Bearer ";

    private final JwtUtil jwtUtil;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 静态资源请求 handler 不是 HandlerMethod，直接放行
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        // 浏览器跨域预检不带 Authorization，不放过会导致所有跨域请求 401
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }

        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith(BEARER)) {
            Claims claims = jwtUtil.parse(header.substring(BEARER.length()));
            if (claims != null) {
                UserContext.set(Long.valueOf(claims.getSubject()), claims.get("role", String.class));
            }
        }

        RequireRole require = handlerMethod.getMethodAnnotation(RequireRole.class);
        if (require == null) {
            // 方法上没有就看类上，支持「整个 Controller 只给商户」的写法
            require = handlerMethod.getBeanType().getAnnotation(RequireRole.class);
        }
        if (require == null) {
            return true;
        }

        String role = UserContext.getRole();
        if (role == null) {
            throw new BizException(401, "未登录或登录已过期");
        }
        boolean allowed = Arrays.stream(require.value())
                .anyMatch(r -> r.name().equals(role));
        if (!allowed) {
            throw new BizException(403, "无权访问该接口");
        }
        return true;
    }

    /**
     * 必须清理。Tomcat 线程池复用线程，不 clear 会让下一个请求
     * 读到上一个用户的 userId —— 越权事故的经典成因。
     * <p>
     * afterCompletion 在请求结束（含异常）时一定执行，
     * 比在业务代码里 finally 清理靠得住。
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
                                Object handler, Exception ex) {
        UserContext.clear();
    }
}
