package com.jd.genie.interceptor;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.config.AuthProperties;
import com.jd.genie.exception.BusinessException;
import com.jd.genie.util.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {
    
    @Autowired
    private JwtUtil jwtUtil;

    @Autowired
    private AuthProperties authProperties;
    
    @Override
    public boolean preHandle(HttpServletRequest request, 
                            HttpServletResponse response, 
                            Object handler) {
        // 放行登录相关接口和文档接口
        String path = request.getRequestURI();
        if (path.startsWith("/auth/") || 
            path.startsWith("/web/health") ||
            path.equals("/AutoAgent") ||
            path.equals("/swagger-ui") || 
            path.startsWith("/swagger-ui/") ||
            path.startsWith("/v3/api-docs") ||
            path.startsWith("/swagger") ||
            path.equals("/doc.html") ||
            path.startsWith("/doc.html") ||
            path.startsWith("/favicon.ico") ||
            path.startsWith("/webjars/") ||
            path.startsWith("/swagger-resources")){
            return true;
        }

        // 开源版统一规则：免登录放行并注入默认用户（若有合法 Token 则沿用）
        if (authProperties.isOpensource()) {
            String token = request.getHeader("Authorization");
            if (token != null && token.startsWith("Bearer ")) {
                String rawToken = token.substring(7);
                if (jwtUtil.validateToken(rawToken)) {
                    request.setAttribute("userId", jwtUtil.getUserId(rawToken));
                    return true;
                }
            }
            request.setAttribute("userId", authProperties.getOpensourceUserId());
            return true;
        }
        
        // 获取Token
        String token = request.getHeader("Authorization");
        if (token == null || !token.startsWith("Bearer ")) {
            throw new BusinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        token = token.substring(7);
        
        // 验证Token
        if (!jwtUtil.validateToken(token)) {
            throw new BusinessException(ErrorCode.NO_LOGIN, "Token已过期，请重新登录");
        }
        
        // 将用户ID存入request
        String userId = jwtUtil.getUserId(token);
        request.setAttribute("userId", userId);
        
        return true;
    }
}

