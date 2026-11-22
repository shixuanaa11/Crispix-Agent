package com.jd.genie.service.impl;

import com.jd.genie.data.entity.User;

import com.jd.genie.data.mapper.UserMapper;
import com.jd.genie.model.enums.UserRole;
import com.jd.genie.service.PermissionService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 权限管理服务实现（简化版 - 只检查管理员权限）
 */
@Slf4j
@Service
public class PermissionServiceImpl implements PermissionService {
    
    @Resource
    private UserMapper userMapper;
    
    @Override
    public boolean isAdmin(String userId) {
        User user = userMapper.selectOneById(userId);
        if (user == null) {
            return false;
        }
        return UserRole.getByCode(user.getRole()).isAdmin();
    }
    
    @Override
    public UserRole getUserRole(String userId) {
        User user = userMapper.selectOneById(userId);
        if (user == null) {
            return UserRole.USER;
        }
        return UserRole.getByCode(user.getRole());
    }
}

