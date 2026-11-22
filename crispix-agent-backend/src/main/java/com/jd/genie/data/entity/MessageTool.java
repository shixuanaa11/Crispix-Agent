package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 统一工具消息载荷（融合工具返回与文件/图片等） 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("message_tool")
public class MessageTool implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String sessionId;

    private String messageId;

    /**
     * SSE类型: tool_result/file/image/image_ocr/prompt_opt_tool
     */
    private String messageType;

    /**
     * 工具名称，如 file_tool/image_editing_tool/image_ocr_agent
     */
    private String toolName;

    /**
     * Function Call ID，与 tool_status.callId 对齐
     */
    private String callId;

    /**
     * 前端 UI 类型：image / image_ocr / skill / file / prompt_opt_tool / tool_result
     */
    private String toolType;

    /**
     * 用户友好展示名
     */
    private String displayName;

    /**
     * 执行状态：success / failed
     */
    private String status;

    /**
     * 失败时的中转站错误原文
     */
    private String errorMessage;

    /**
     * 工具入参或上下文参数
     */
    private String toolParam;

    /**
     * 工具的文本输出，如 ToolResult.toolResult
     */
    private String toolResultText;

    /**
     * 原始 resultMap 完整保留（兼容不同工具）
     */
    private String resultMap;

    /**
     * 图片链接
     */
    private String imageUrl;

    /**
     * 是否删除: 0-未删除, 1-已删除
     */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

    /**
     * 冗余Agent类型，便于按工具检索
     */
    private Integer agentType;

    private LocalDateTime createdAt;

}
