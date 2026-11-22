package com.jd.genie.service;

import com.jd.genie.model.enums.UserRole;

/**
 * 权限管理服务接口（简化版 - 只检查管理员权限）
 */
public interface PermissionService {
    
    /**
     * 判断用户是否是管理员
     * @param userId 用户ID
     * @return true-是管理员，false-不是管理员
     */
    boolean isAdmin(String userId);
    
    /**
     * 获取用户角色
     * @param userId 用户ID
     * @return 用户角色
     */
    UserRole getUserRole(String userId);
}
