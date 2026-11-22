package com.jd.genie.agent.dto.tool;

import com.jd.genie.agent.enums.ToolStatus;
import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * tool_status SSE 事件的 payload DTO。
 *
 * <p>该事件仅用于实时状态反馈（isFinal=false），不入库。
 * 前端通过 callId 与产物事件（image/skill/file 等）关联。
 *
 * <h3>事件顺序</h3>
 * <pre>
 *   tool_status(running)  → 工具开始执行，前端渲染骨架卡片
 *   tool_status(success)  → 执行成功，关闭 loading（产物事件随后到达）
 *   image / skill / file  → 产物数据（isFinal=true，入库）
 * </pre>
 * 失败时：
 * <pre>
 *   tool_status(failed)   → 执行失败，无产物事件
 * </pre>
 */
@Data
@Builder
public class ToolStatusEvent {

    /** 与 ToolCall.id 一致，前端用此 key 关联状态事件与产物事件 */
    private String callId;

    /** LLM function name，如 "nanobanana2_image_generation_tool" */
    private String toolName;

    /**
     * 工具产物类型，与 ToolEventType 枚举值及产物 SSE messageType 对齐。
     * 取值：image | file | image_ocr | prompt_opt_tool | skill | tool_result
     * 前端据此在 running 时渲染对应骨架屏。
     */
    private String toolType;

    /** 用户友好名称，如「图像生成」，用于 UI 展示 */
    private String displayName;

    /** 执行状态：running | success | failed */
    private ToolStatus status;

    /** 状态描述文案，如"图像生成 执行中..." */
    private String message;

    /**
     * running 时携带的入参摘要（已裁剪，不超过 100 字符/项）。
     * 用于前端在骨架卡片上展示 prompt 摘要等信息。
     */
    private Map<String, Object> paramSummary;

    /** failed 时携带具体错误原因 */
    private String errorMessage;

    /** 事件产生时间戳（毫秒） */
    private long timestamp;
}
