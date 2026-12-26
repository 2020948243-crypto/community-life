package com.community.life.util;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 签发与校验。
 * <p>
 * jjwt 0.12.x 的 API 与 0.11 完全不同（parserBuilder -> parser().verifyWith()），
 * 网上大部分教程还是 0.11 的写法，直接抄会编译不过。
 */
@Component
public class JwtUtil {

    private final SecretKey key;
    private final long expireMillis;

    public JwtUtil(@Value("${app.jwt.secret}") String secret,
                   @Value("${app.jwt.expire-minutes}") long expireMinutes) {
        // HS256 要求密钥至少 256 位（32 字节），太短会抛 WeakKeyException。
        // 密钥必须从配置/环境变量来，硬编码进代码再推到 GitHub 就等于泄露。
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expireMillis = expireMinutes * 60 * 1000;
    }

    public String issue(Long userId, String role) {
        Date now = new Date();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                // role 放进 claim 而不是查库：省一次 IO，代价是改角色后要等 token 过期才生效。
                // 真实项目折中做法是「短过期 + refresh token」。
                .claim("role", role)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expireMillis))
                .signWith(key)
                .compact();
    }

    /**
     * 解析 token，失败返回 null（由调用方决定是 401 还是放行匿名请求）。
     * 注意这里的 catch 范围要包含 JwtException 和 IllegalArgumentException：
     * token 为空、格式错、签名错、过期，抛的异常类型都不一样。
     */
    public Claims parse(String token) {
        try {
            return Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException e) {
            return null;
        }
    }
}
