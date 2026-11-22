package com.jd.genie.agent.util;

import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;

/**
 * 工具失败返回构建器，统一 failed / failReason 协议。
 */
public final class ToolFailures {

    private ToolFailures() {}

    /**
     * 构建结构化失败 ToolOutput。
     *
     * @param eventType  工具产物类型（用于前端 toolType 对齐）
     * @param llmSummary 给 LLM 的简短摘要
     * @param failReason 中转站原始错误，透传至 tool_status.errorMessage
     */
    public static ToolOutput of(ToolEventType eventType, String llmSummary, String failReason) {
        return ToolOutput.builder()
                .failed(true)
                .failReason(failReason)
                .llmResult(llmSummary)
                .sseEventType(eventType)
                .build();
    }

    /** 无 SSE 类型的通用文本工具失败 */
    public static ToolOutput text(String llmSummary, String failReason) {
        return ToolOutput.builder()
                .failed(true)
                .failReason(failReason)
                .llmResult(llmSummary)
                .build();
    }

    public static ToolOutput fromException(ToolEventType eventType, String prefix, Throwable e) {
        String relay = RelayErrorUtil.fromException(e);
        return of(eventType, prefix + relay, relay);
    }
}
