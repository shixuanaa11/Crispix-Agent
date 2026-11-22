package com.jd.genie.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

/**
 * Redis限流工具类（基于滑动窗口算法）
 */
@Slf4j
@Component
public class RateLimitUtil {
    
    @Autowired
    private RedisTemplate<String, String> redisTemplate;
    
    /**
     * 限流Lua脚本（滑动窗口）
     */
    private static final String RATE_LIMIT_SCRIPT = 
        "local key = KEYS[1]\n" +
        "local window = tonumber(ARGV[1])\n" +
        "local limit = tonumber(ARGV[2])\n" +
        "local current = redis.call('INCR', key)\n" +
        "if current == 1 then\n" +
        "    redis.call('EXPIRE', key, window)\n" +
        "end\n" +
        "if current > limit then\n" +
        "    return 0\n" +
        "else\n" +
        "    return 1\n" +
        "end";
    
    /**
     * 检查是否允许请求
     * @param key 限流key（如：phone:13800138000 或 ip:192.168.1.1）
     * @param limit 限制次数
     * @param windowSeconds 时间窗口（秒）
     * @return true-允许，false-拒绝
     */
    public boolean allowRequest(String key, int limit, int windowSeconds) {
        try {
            DefaultRedisScript<Long> script = new DefaultRedisScript<>();
            script.setScriptText(RATE_LIMIT_SCRIPT);
            script.setResultType(Long.class);
            
            List<String> keys = Collections.singletonList("rate_limit:" + key);
            Long result = redisTemplate.execute(script, keys, 
                String.valueOf(windowSeconds), String.valueOf(limit));
            
            return result != null && result == 1;
        } catch (Exception e) {
            log.error("限流检查失败: {}", key, e);
            // 限流失败时允许通过，避免影响正常业务
            return true;
        }
    }
    
    /**
     * 获取剩余请求次数
     */
    public Long getRemainingRequests(String key, int limit) {
        String redisKey = "rate_limit:" + key;
        String count = redisTemplate.opsForValue().get(redisKey);
        if (count == null) {
            return (long) limit;
        }
        long current = Long.parseLong(count);
        return Math.max(0, limit - current);
    }
    
    /**
     * 获取限流剩余时间（秒）
     */
    public Long getRemainingTime(String key) {
        String redisKey = "rate_limit:" + key;
        return redisTemplate.getExpire(redisKey);
    }
}

