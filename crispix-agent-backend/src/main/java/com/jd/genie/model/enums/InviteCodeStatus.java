package com.jd.genie.model.enums;

import lombok.Getter;

/**
 * 邀请码状态枚举
 */
@Getter
public enum InviteCodeStatus {
    UNUSED(0, "未使用"),
    USED(1, "已使用");
    
    private final Integer code;
    private final String name;
    
    InviteCodeStatus(Integer code, String name) {
        this.code = code;
        this.name = name;
    }
    
    public static InviteCodeStatus getByCode(Integer code) {
        if (code == null) {
            return UNUSED;
        }
        for (InviteCodeStatus status : values()) {
            if (status.getCode().equals(code)) {
                return status;
            }
        }
        return UNUSED;
    }
}

