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
 * 用户消息段表实体，每次用户发送消息创建一条记录。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("message_session")
public class MessageSession implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 消息段ID，使用UUID生成，主键
     */
    @Id
    private String sessionId;

    /**
     * 所属会话ID，关联 conversation_session
     */
    private String conversationId;

    /**
     * 用户唯一标识 (如 ERP)
     */
    private String userId;

    /**
     * 用户发送的消息内容
     */
    private String userQuery;

    /**
     * fileId数组
     */
    private String attachments;

    /**
     * 本条用户消息发送时勾选的自选 skill（JSON 数组，元素为 skill_definition.skill_key）。
     * 空/null 表示继承 conversation.initial_skill；非空时优先使用本条选择。
     */
    private String skill;

    /**
     * 使用的Agent类型: 3-PLAN_SOLVE, 5-REACT
     */
    private Integer agentType;

    /**
     * 本轮 Agent 请求 ID（traceId），与 AgentRequest.requestId 一致。
     */
    private String requestId;

    /**
     * 本轮 Agent 运行态：RUNNING-执行中；COMPLETED-已完成；FAILED-失败
     */
    private String runStatus;

    /**
     * 运行结束时间（COMPLETED / FAILED 时写入）。
     */
    private LocalDateTime completedAt;

    /**
     * 本消息段累计 LLM 输入 token（列 input_tokens）
     */
    private int inputTokens;

    /**
     * 本消息段累计输出 token（列 output_tokens）
     */
    private int outputTokens;

    /**
     * 本消息段累计总 token（列 total_tokens）
     */
    private int totalTokens;

    /**
     * 本消息段最终上下文窗口快照（JSON 序列化的 ContextBreakdown），
     * 在该轮所有 agent 执行完毕后 UPSERT，供历史记录页初始化圆环展示。
     * 与 SSE context_usage 事件结构完全一致。
     */
    @Column("context_breakdown_json")
    private String contextBreakdownJson;

    /**
     * 创建时间
     */
    private LocalDateTime createdAt;

    /**
     * 最后更新时间
     */
    private LocalDateTime updatedAt;

    /**
     * 是否删除: 0-未删除, 1-已删除
     */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

}
