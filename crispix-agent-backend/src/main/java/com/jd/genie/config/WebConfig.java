package com.jd.genie.config;

import com.jd.genie.interceptor.AuthInterceptor;
import com.jd.genie.interceptor.PermissionInterceptor;
import com.jd.genie.interceptor.RateLimitInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Web配置类 - 注册拦截器
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {
    
    @Autowired
    private RateLimitInterceptor rateLimitInterceptor;
    
    @Autowired
    private AuthInterceptor authInterceptor;
    
    @Autowired
    private PermissionInterceptor permissionInterceptor;
    
    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // 1. 限流拦截器（优先级最高）
        registry.addInterceptor(rateLimitInterceptor)
                .addPathPatterns("/**")
                .order(1);
        
        // 2. 认证拦截器
        registry.addInterceptor(authInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                    "/auth/**", 
                    "/web/health",
                    "/agent/selectable-tools",
                    "/upload/image/webp",
                    "/AutoAgent",
                    "/swagger-ui/**", 
                    "/v3/api-docs/**", 
                    "/swagger/**", 
                    "/doc.html",
                    "/doc.html/**",
                    "/favicon.ico",
                    "/webjars/**",
                    "/swagger-resources/**"
                )
                .order(2);
        
        // 3. 权限拦截器（在认证之后）
        registry.addInterceptor(permissionInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns(
                    "/auth/**", 
                    "/web/health",
                    "/agent/selectable-tools",
                    "/upload/image/webp",
                    "/AutoAgent",
                    "/swagger-ui/**", 
                    "/v3/api-docs/**", 
                    "/swagger/**", 
                    "/doc.html",
                    "/doc.html/**",
                    "/favicon.ico",
                    "/webjars/**",
                    "/swagger-resources/**"
                )
                .order(3);
    }
}

