package com.jd.genie.model.enums;

import lombok.Getter;

/**
 * 用户角色枚举（只区分管理员和普通用户）
 */
@Getter
public enum UserRole {
    USER(0, "普通用户"),
    ADMIN(1, "管理员");
    
    private final Integer code;
    private final String name;
    
    UserRole(Integer code, String name) {
        this.code = code;
        this.name = name;
    }
    
    public static UserRole getByCode(Integer code) {
        if (code == null) {
            return USER;
        }
        for (UserRole role : values()) {
            if (role.getCode().equals(code)) {
                return role;
            }
        }
        return USER;
    }
    
    public boolean isAdmin() {
        return this == ADMIN;
    }
}

