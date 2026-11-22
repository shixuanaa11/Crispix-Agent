package com.jd.genie.model.enums;

import lombok.Getter;

/**
 * 会员等级枚举
 */
@Getter
public enum MemberLevel {
    NONE(0, "非会员"),
    MEMBER(1, "普通会员"),
    VIP(2, "高级会员");
    
    private final Integer code;
    private final String name;
    
    MemberLevel(Integer code, String name) {
        this.code = code;
        this.name = name;
    }
    
    public static MemberLevel getByCode(Integer code) {
        if (code == null) {
            return NONE;
        }
        for (MemberLevel level : values()) {
            if (level.getCode().equals(code)) {
                return level;
            }
        }
        return NONE;
    }
    
    public boolean isMember() {
        return this != NONE;
    }
    
    public boolean isVip() {
        return this == VIP;
    }
}

