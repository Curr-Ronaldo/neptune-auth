package com.neptune.auth.service;

import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;

/**
 * 管理员 JWT（HS256）。
 *
 * 与代理令牌使用**不同密钥**，两种令牌互不通用：
 * 管理员 token 打到 /api/v1/agent/** 会被拒，反之亦然。
 */
@Service
public class AdminTokenService {

    private final SecretKey key;
    private final long expireSeconds;

    public AdminTokenService(@Value("${neptune.auth.admin-jwt-secret}") String secret,
                             @Value("${neptune.auth.admin-jwt-expire-seconds:43200}") long expireSeconds) {
        byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) {
            byte[] padded = new byte[32];
            System.arraycopy(raw, 0, padded, 0, raw.length);
            raw = padded;
        }
        this.key = Keys.hmacShaKeyFor(raw);
        this.expireSeconds = expireSeconds;
    }

    /** 签发管理员令牌 */
    public String issue(Long adminId, String username, String role) {
        Instant now = Instant.now();
        return Jwts.builder()
                .setSubject(String.valueOf(adminId))
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plusSeconds(expireSeconds)))
                .addClaims(Map.of("u", username, "r", role, "t", "admin"))
                .signWith(key)
                .compact();
    }

    /** 校验令牌，失败返回 null */
    public Payload verify(String token) {
        try {
            var claims = Jwts.parserBuilder().setSigningKey(key).build()
                    .parseClaimsJws(token).getBody();
            Long id = Long.parseLong(claims.getSubject());
            String name = String.valueOf(claims.get("u"));
            String role = String.valueOf(claims.get("r"));
            return new Payload(id, name, role);
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }

    public long getExpireSeconds() {
        return expireSeconds;
    }

    /** 令牌载荷 */
    public record Payload(Long adminId, String username, String role) {
    }
}
