package com.jd.genie.interceptor;

import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.util.JwtUtil;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Slf4j
@Component
public class AuthInterceptor implements HandlerInterceptor {
    
    @Autowired
    private JwtUtil jwtUtil;

    /**
     * 是否开启登录鉴权；开源本地体验或 Demo 模式可在 application.yml 中设为 false
     */
    @Value("${crispix.auth.enabled:true}")
    private boolean authEnabled;

    /**
     * 免登录 Demo 模式下注入的默认用户 ID
     */
    @Value("${crispix.auth.demo-user-id:demo-user}")
    private String demoUserId;
    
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

        // 免登录 Demo 模式：有合法 Token 则沿用，否则注入默认用户直接放行
        if (!authEnabled) {
            String token = request.getHeader("Authorization");
            if (token != null && token.startsWith("Bearer ")) {
                String rawToken = token.substring(7);
                if (jwtUtil.validateToken(rawToken)) {
                    request.setAttribute("userId", jwtUtil.getUserId(rawToken));
                    return true;
                }
            }
            request.setAttribute("userId", demoUserId);
            return true;
        }
        
        // 获取Token
        String token = request.getHeader("Authorization");
        if (token == null || !token.startsWith("Bearer ")) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
        }
        
        token = token.substring(7);
        
        // 验证Token
        if (!jwtUtil.validateToken(token)) {
            throw new BesinessException(ErrorCode.NO_LOGIN, "Token已过期，请重新登录");
        }
        
        // 将用户ID存入request
        String userId = jwtUtil.getUserId(token);
        request.setAttribute("userId", userId);
        
        return true;
    }
}

