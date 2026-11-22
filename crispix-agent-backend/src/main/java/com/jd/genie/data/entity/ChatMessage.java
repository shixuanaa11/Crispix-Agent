package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.Table;
import java.io.Serializable;
import java.time.LocalDateTime;

import java.io.Serial;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 对话消息与 Agent 思考过程记录表实体；对应物理表 {@code message}（原 {@code conversation_message}）。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("message")
public class ChatMessage implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 消息业务ID，由后端生成，用于前端交互和父子关系，主键
     */
    @Id
    private String messageId;

    /**
     * 项目id（会话id）
     */
    private String conversationId;

    /**
     * 所属这一段消息的ID
     */
    private String sessionId;

    /**
     * 会话内顺序，从1开始，按SSE增量递增
     */
    private Integer sessionOrder;


    /**
     * 角色 (user, assistant, tool)
     */
    private String role;

    /**
     * 消息所属Agent类型: 3-PLAN_SOLVE, 5-REACT
     */
    private Integer agentType;

    /**
     * SSE消息类型 (plan, task, tool_result, ...)
     */
    private String messageType;

    /**
     * LLM 输入 token（列 input_tokens，对应上游 usage.prompt_tokens；未上报为 0）
     */
    private int inputTokens;

    /**
     * LLM 输出 token（列 output_tokens，对应 usage.completion_tokens；未上报为 0）
     */
    private int outputTokens;

    /**
     * LLM 总 token（列 total_tokens，对应 usage.total_tokens；未上报为 0）
     */
    private int totalTokens;

    /**
     * 是否删除: 0-未删除, 1-已删除
     */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

    /**
     * 消息创建时间
     */
    private LocalDateTime createdAt;

}
