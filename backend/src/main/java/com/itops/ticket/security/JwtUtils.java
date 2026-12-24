package com.itops.ticket.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Date;
import java.util.List;

@Component
public class JwtUtils {

    private final SecretKey key;
    private final long expireMillis;

    public JwtUtils(@Value("${app.jwt.secret}") String secret,
                    @Value("${app.jwt.expire-minutes:1440}") long expireMinutes) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        // HS256 要求密钥不少于 256 bit，弱密钥直接启动失败，避免上线后才发现
        if (bytes.length < 32) {
            throw new IllegalStateException("app.jwt.secret 长度必须不少于 32 字节");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.expireMillis = expireMinutes * 60_000L;
    }

    /**
     * 权限点与部门写入 JWT：无状态鉴权，接口层不查库。
     * 同时写入权限版本号 pv：角色权限/用户角色变更时版本递增，过滤器发现版本不一致会回源刷新权限，
     * 使权限变更实时生效且无需强制用户重新登录。
     */
    public String generateToken(Long userId, String username, int role, Long deptId,
                                Collection<String> perms, long permVersion) {
        Date now = new Date();
        var builder = Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .claim("role", role)
                .claim("perms", perms == null ? List.of() : perms)
                .claim("pv", permVersion)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + expireMillis));
        if (deptId != null) {
            builder.claim("deptId", deptId);
        }
        return builder.signWith(key).compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public long getExpireSeconds() {
        return expireMillis / 1000;
    }
}
