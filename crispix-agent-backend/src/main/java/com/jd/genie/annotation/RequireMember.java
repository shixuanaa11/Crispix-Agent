package com.jd.genie.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 需要会员权限注解
 * 标记在需要会员才能访问的接口上
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireMember {
    /**
     * 接口名称（用于日志记录）
     */
    String name() default "";
}

