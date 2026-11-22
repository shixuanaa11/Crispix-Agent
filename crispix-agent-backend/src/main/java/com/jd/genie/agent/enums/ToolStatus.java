package com.jd.genie.agent.enums;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * 工具执行状态枚举，用于 tool_status SSE 事件。
 *
 * <p>生命周期：RUNNING（执行前推送）→ SUCCESS 或 FAILED（执行完成后推送）。
 * tool_status 事件统一设置 isFinal=false，不触发持久化。
 */
public enum ToolStatus {

    /** 执行中，工具已被 LLM 选中并开始执行 */
    RUNNING("running"),

    /** 执行成功，随后会有对应产物 SSE（image/skill/file 等） */
    SUCCESS("success"),

    /** 执行失败，无产物事件跟随，错误信息在 errorMessage 字段 */
    FAILED("failed");

    private final String value;

    ToolStatus(String value) {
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
