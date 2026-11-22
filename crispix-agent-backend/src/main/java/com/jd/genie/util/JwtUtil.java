package com.jd.genie.util;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * JWT工具类
 */
@Component
public class JwtUtil {
    
    @Value("${jwt.secret:your-very-long-secret-key-at-least-32-characters-change-in-production}")
    private String secret;
    
    @Value("${jwt.expiration:86400000}")
    private Long expiration; // Access Token过期时间（24小时）
    
    @Value("${jwt.refresh-expiration:604800000}")
    private Long refreshExpiration; // Refresh Token过期时间（7天）
    
    @Autowired
    private RedisTemplate<String, String> redisTemplate;
    
    private static final String REFRESH_TOKEN_PREFIX = "refresh_token:";
    private static final String TOKEN_BLACKLIST_PREFIX = "token_blacklist:";
    
    private SecretKey getSigningKey() {
        return Keys.hmacShaKeyFor(secret.getBytes());
    }
    
    /**
     * 生成Access Token（包含用户ID和角色）
     */
    public String generateAccessToken(String userId, String loginType, Integer role) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("userId", userId);
        claims.put("loginType", loginType);
        claims.put("role", role);
        claims.put("type", "access");
        
        return Jwts.builder()
                .claims(claims)
                .subject(userId)
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(getSigningKey())
                .compact();
    }
    
    /**
     * 生成Refresh Token
     */
    public String generateRefreshToken(String userId) {
        String refreshToken = UUID.randomUUID().toString().replace("-", "");
        String key = REFRESH_TOKEN_PREFIX + refreshToken;
        redisTemplate.opsForValue().set(key, userId, 
            refreshExpiration, TimeUnit.MILLISECONDS);
        return refreshToken;
    }
    
    /**
     * 生成Token对
     */
    public TokenPair generateTokenPair(String userId, String loginType, Integer role) {
        String accessToken = generateAccessToken(userId, loginType, role);
        String refreshToken = generateRefreshToken(userId);
        return new TokenPair(accessToken, refreshToken);
    }
    
    /**
     * 刷新Token（返回用户ID，由调用方生成新Token）
     */
    public String refreshTokenAndGetUserId(String refreshToken) {
        // 1. 从Redis获取用户ID
        String key = REFRESH_TOKEN_PREFIX + refreshToken;
        String userId = redisTemplate.opsForValue().get(key);
        
        if (userId == null) {
            throw new RuntimeException("Refresh Token已过期或无效");
        }
        
        // 2. 删除旧的Refresh Token（实现单次使用）
        redisTemplate.delete(key);
        
        return userId;
    }
    
    /**
     * 从Token中获取用户ID
     */
    public String getUserId(String token) {
        return parseToken(token).get("userId", String.class);
    }
    
    /**
     * 从Token中获取角色编码
     */
    public Integer getRole(String token) {
        return parseToken(token).get("role", Integer.class);
    }
    
    /**
     * 解析Token
     */
    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
    
    /**
     * 验证Token
     */
    public boolean validateToken(String token) {
        try {
            Claims claims = parseToken(token);
            String jti = claims.getId();
            if (jti != null && redisTemplate.hasKey(TOKEN_BLACKLIST_PREFIX + jti)) {
                return false;
            }
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }
    
    /**
     * 将Token加入黑名单
     */
    public void blacklistToken(String token) {
        try {
            Claims claims = parseToken(token);
            Date expiration = claims.getExpiration();
            long ttl = expiration.getTime() - System.currentTimeMillis();
            
            if (ttl > 0) {
                String jti = claims.getId();
                if (jti != null) {
                    redisTemplate.opsForValue().set(
                        TOKEN_BLACKLIST_PREFIX + jti, 
                        "1", 
                        ttl, 
                        TimeUnit.MILLISECONDS
                    );
                }
            }
        } catch (Exception e) {
            // 忽略解析错误
        }
    }
    
    /**
     * Token对
     */
    public static class TokenPair {
        private String accessToken;
        private String refreshToken;
        
        public TokenPair(String accessToken, String refreshToken) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
        }
        
        public String getAccessToken() { return accessToken; }
        public void setAccessToken(String accessToken) { this.accessToken = accessToken; }
        public String getRefreshToken() { return refreshToken; }
        public void setRefreshToken(String refreshToken) { this.refreshToken = refreshToken; }
    }
}

