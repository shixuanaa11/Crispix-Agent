package com.jd.genie.agent.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 文件系统模式枚举  local 本地/sandbox 沙箱
 */

public enum StorageMode {

    /**
     * 线上沙箱模式
     */
    SANDBOX("sandbox"),

    /**
     * 本地模式
     */
    LOCAL("local");

    private final String value;

    StorageMode(String value) {
        this.value = value;
    }


    @JsonValue
    public String getValue() {
        return value;
    }

    @Override
    public String toString() {
        return value;
    }
}
