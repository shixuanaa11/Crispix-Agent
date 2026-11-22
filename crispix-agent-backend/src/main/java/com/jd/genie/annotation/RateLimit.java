package com.jd.genie.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 限流注解
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RateLimit {
    /**
     * 限制次数
     */
    int limit() default 10;
    
    /**
     * 时间窗口（秒）
     */
    int window() default 60;
    
    /**
     * 限流key类型：IP、USER、PHONE等
     */
    LimitKeyType keyType() default LimitKeyType.IP;
    
    /**
     * 自定义key（优先级高于keyType）
     */
    String customKey() default "";
    
    /**
     * 限流提示信息
     */
    String message() default "请求过于频繁，请稍后再试";
    
    enum LimitKeyType {
        IP,        // 按IP限流
        USER,      // 按用户ID限流
        PHONE,     // 按手机号限流
        GLOBAL     // 全局限流
    }
}

