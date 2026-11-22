package com.jd.genie.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 工具任务状态枚举
 */
@Getter
@AllArgsConstructor
public enum ToolTaskStatus {
    PROCESSING(0, "处理中"),
    SUCCESS(1, "成功"),
    FAILED(2, "失败");
    
    private final Integer code;
    private final String desc;
    
    public static ToolTaskStatus fromCode(Integer code) {
        for (ToolTaskStatus status : values()) {
            if (status.getCode().equals(code)) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown status code: " + code);
    }
    
    /**
     * 获取状态字符串值（用于API返回）
     * @return pending, success, failed
     */
    public String getValue() {
        switch (this) {
            case PROCESSING:
                return "pending";
            case SUCCESS:
                return "success";
            case FAILED:
                return "failed";
            default:
                return "pending";
        }
    }
    
    /**
     * 从状态码转换为字符串值（用于API返回）
     */
    public static String codeToValue(Integer code) {
        if (code == null) {
            return "pending";
        }
        switch (code) {
            case 0:
                return "pending";
            case 1:
                return "success";
            case 2:
                return "failed";
            default:
                return "pending";
        }
    }
}

