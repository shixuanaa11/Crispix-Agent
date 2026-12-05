package com.jd.genie.interceptor;

import com.jd.genie.annotation.RateLimit;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.util.IpUtil;
import com.jd.genie.util.RateLimitUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.lang.reflect.Method;

@Slf4j
@Component
public class RateLimitInterceptor implements HandlerInterceptor {
    
    @Autowired
    private RateLimitUtil rateLimitUtil;
    
    @Override
    public boolean preHandle(HttpServletRequest request, 
                            HttpServletResponse response, 
                            Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        
        HandlerMethod handlerMethod = (HandlerMethod) handler;
        Method method = handlerMethod.getMethod();
        RateLimit rateLimit = method.getAnnotation(RateLimit.class);
        
        if (rateLimit == null) {
            return true;
        }
        
        // 构建限流key
        String key = buildLimitKey(request, rateLimit);
        
        // 检查限流
        boolean allowed = rateLimitUtil.allowRequest(key, 
            rateLimit.limit(), rateLimit.window());
        
        if (!allowed) {
            // 设置响应头，告知剩余时间和次数
            Long remainingTime = rateLimitUtil.getRemainingTime(key);
            Long remainingRequests = rateLimitUtil.getRemainingRequests(key, rateLimit.limit());
            
            response.setHeader("X-RateLimit-Limit", String.valueOf(rateLimit.limit()));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(remainingRequests));
            response.setHeader("X-RateLimit-Reset", String.valueOf(remainingTime));
            
            throw new BusinessException(ErrorCode.TOO_MANY_REQUEST, rateLimit.message());
        }
        
        return true;
    }
    
    private String buildLimitKey(HttpServletRequest request, RateLimit rateLimit) {
        String customKey = rateLimit.customKey();
        if (!customKey.isEmpty()) {
            return customKey;
        }
        
        switch (rateLimit.keyType()) {
            case IP:
                return IpUtil.getClientIp(request);
            case USER:
                String userId = (String) request.getAttribute("userId");
                return userId != null ? userId : IpUtil.getClientIp(request);
            case PHONE:
                // 从请求参数中获取手机号
                String phone = request.getParameter("phone");
                return phone != null ? phone : IpUtil.getClientIp(request);
            case GLOBAL:
                return "global:" + request.getRequestURI();
            default:
                return IpUtil.getClientIp(request);
        }
    }
}

