package com.jd.genie.agent.dto.tool;

import com.jd.genie.agent.enums.ToolEventType;
import lombok.Builder;
import lombok.Data;

/**
 * 工具统一返回协议。
 *
 * <p>工具 execute() 可返回 {@code String}（普通文本结果）或 {@code ToolOutput}（需要向前端推送
 * 自定义 SSE 事件的工具，如图像/文件/OCR）。由 ReactImplAgent 统一解析并派发 SSE，
 * 工具自身不再直接调用 printer.send()。
 *
 * <h3>SSE 派发规则</h3>
 * <ul>
 *   <li>{@code sseEventType == null} → ReactImplAgent 仅发 {@code tool_result}</li>
 *   <li>{@code sseEventType != null} → ReactImplAgent 先发对应类型，再发携带 subType 的
 *       {@code tool_result} 供持久化层区分</li>
 * </ul>
 */
@Data
@Builder
public class ToolOutput {

    /**
     * 返回给 LLM 的工具结果文本（必填）。
     * 此字段会作为 tool message 写入 LLM 对话历史。
     */
    private String llmResult;

    /**
     * 需要额外推送给前端的 SSE 事件类型。
     * 为 null 时仅发标准 {@code tool_result}。
     *
     * @see ToolEventType
     */
    private ToolEventType sseEventType;

    /**
     * 与 {@code sseEventType} 对应的 SSE payload（如 ImageToolResult、Map 等）。
     * 仅在 sseEventType != null 时有效。
     */
    private Object ssePayload;

    /**
     * 数字员工标识，透传给 printer.send()。
     */
    private String digitalEmployee;

    /**
     * 工具是否执行失败。
     * 工具层显式设置为 true，优先于后续字符串匹配判断。
     * 成功时无需设置（默认 false）。
     */
    private boolean failed;

    /**
     * 失败原因，配合 failed=true 使用。
     * 直接透传至 tool_status 的 errorMessage 字段展示给前端。
     */
    private String failReason;
}
