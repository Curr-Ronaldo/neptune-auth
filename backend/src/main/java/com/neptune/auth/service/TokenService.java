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
 * JWT 令牌签发与校验（HS256）。
 */
@Service
public class TokenService {

    private final SecretKey key;
    private final long expireSeconds;

    public TokenService(@Value("${neptune.auth.jwt-secret}") String secret,
                        @Value("${neptune.auth.jwt-expire-seconds:604800}") long expireSeconds) {
        // HS256 要求密钥至少 256 bit（32 字节）
        byte[] raw = secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) {
            byte[] padded = new byte[32];
            System.arraycopy(raw, 0, padded, 0, raw.length);
            raw = padded;
        }
        this.key = Keys.hmacShaKeyFor(raw);
        this.expireSeconds = expireSeconds;
    }

    /** 签发令牌 */
    public String issue(Long agentId, String username) {
        Instant now = Instant.now();
        return Jwts.builder()
                .setSubject(String.valueOf(agentId))
                .setIssuedAt(Date.from(now))
                .setExpiration(Date.from(now.plusSeconds(expireSeconds)))
                .addClaims(Map.of("u", username))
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
            return new Payload(id, name);
        } catch (JwtException | IllegalArgumentException ex) {
            return null;
        }
    }

    public long getExpireSeconds() {
        return expireSeconds;
    }

    /** 令牌载荷 */
    public record Payload(Long agentId, String username) {
    }
}
