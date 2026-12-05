package com.jd.genie.interceptor;

import com.jd.genie.annotation.RequireAdmin;
import com.jd.genie.annotation.RequireMember;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.exception.BesinessException;
import com.jd.genie.service.MemberService;
import com.jd.genie.service.PermissionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

@Slf4j
@Component
public class PermissionInterceptor implements HandlerInterceptor {
    
    @Autowired
    private PermissionService permissionService;
    
    @Autowired
    private MemberService memberService;

    @Value("${crispix.auth.enabled:true}")
    private boolean authEnabled;
    
    @Override
    public boolean preHandle(HttpServletRequest request, 
                            HttpServletResponse response, 
                            Object handler) {
        if (!(handler instanceof HandlerMethod)) {
            return true;
        }
        
        HandlerMethod handlerMethod = (HandlerMethod) handler;
        
        // 获取用户ID（从认证拦截器设置）
        String userId = (String) request.getAttribute("userId");
        
        // 检查管理员权限注解
        RequireAdmin requireAdmin = handlerMethod.getMethod()
                .getAnnotation(RequireAdmin.class);
        
        if (requireAdmin != null) {
            if (userId == null) {
                throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
            } 
            
            // 检查是否是管理员
            if (!permissionService.isAdmin(userId)) {
                log.warn("用户无管理员权限: userId={}, path={}", 
                    userId, request.getRequestURI());
                throw new BesinessException(ErrorCode.NO_PERMISSION, 
                    "无权限访问，需要管理员权限");
            }
        }
        
        // 检查会员权限注解（免登录 Demo 模式下自动放行，方便开源与公开体验）
        RequireMember requireMember = handlerMethod.getMethod()
                .getAnnotation(RequireMember.class);
        
        if (requireMember != null && authEnabled) {
            if (userId == null) {
                throw new BesinessException(ErrorCode.NO_LOGIN, "请先登录");
            }
            
            // 检查是否是会员
            if (!memberService.isMember(userId)) {
                log.warn("用户无会员权限: userId={}, path={}", 
                    userId, request.getRequestURI());
                throw new BesinessException(ErrorCode.NO_MEMBER, 
                    "该功能需要会员权限，请先激活邀请码");
            }
        }
        
        return true;
    }
}

