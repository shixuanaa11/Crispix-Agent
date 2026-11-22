package com.jd.genie.agent.memory.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 工具调用/结果的内存缓冲对。
 *
 * <p>在 act() 中捕获，由 OffloadManager 管理生命周期。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ToolPair {

    /** 工具名称 */
    private String toolName;

    /** 工具调用 ID（对应 ToolCall.id） */
    private String toolCallId;

    /** 唯一标识，refs/offload 均以此命名 */
    private String nodeId;

    /** 工具调用参数 */
    private Map<String, Object> params;

    /** 工具原始输出 */
    private String result;

    /** ISO 8601 时间戳 */
    private String timestamp;

    /** 工具执行耗时，单位：毫秒 */
    private Long durationMs;
}