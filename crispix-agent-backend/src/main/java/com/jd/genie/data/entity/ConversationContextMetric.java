package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 上下文窗口用量监控（时序）实体，对应 conversation_context_metric 表。
 *
 * <p>由 {@code ContextWindowMeter} 在每个 think() 步（带节流）追加一条快照，
 * 记录该时刻上下文窗口的六组件分层占用。区别于 conversation 表的覆盖式概览字段，
 * 本表保留历史，可用于绘制单会话窗口增长曲线、定位膨胀主因、退化告警。
 *
 * <p>分层组件：systemBase 系统提示 / tools 工具定义 / files 文件清单 /
 * skill 技能 / memory 上下文记忆 / history 对话历史。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("conversation_context_metric")
public class ConversationContextMetric implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /** 会话 ID（= conversation.conversation_id / appId）。 */
    @Column("conversation_id")
    private String conversationId;

    /** 请求 ID（一次 SSE 请求）。 */
    @Column("request_id")
    private String requestId;

    /** 消息段 sessionId。 */
    @Column("session_id")
    private String sessionId;

    /** 产生本次计量的 agent 名（planning / executor / react 等），即计量阶段。 */
    @Column("agent_name")
    private String agentName;

    /** 该 agent 当前 think 步序号。 */
    private Integer step;

    /** 模型标称最大输入 token。 */
    @Column("max_input_tokens")
    private Integer maxInputTokens;

    /** 有效上限 = maxInputTokens × 0.65。 */
    @Column("effective_max_tokens")
    private Integer effectiveMaxTokens;

    /** 当前窗口实际占用总 token（分母）。 */
    @Column("total_tokens")
    private Integer totalTokens;

    /** 占用比例 = totalTokens / effectiveMaxTokens。 */
    private BigDecimal ratio;

    /** 占用百分比（0-100）。 */
    @Column("usage_percent")
    private BigDecimal usagePercent;

    /** 系统提示（角色指令 + 工具文本描述）token。 */
    @Column("system_base_tokens")
    private Integer systemBaseTokens;

    /** 工具结构化 schema token。 */
    @Column("tool_tokens")
    private Integer toolTokens;

    /** 文件清单（&lt;session_files&gt;）token。 */
    @Column("files_tokens")
    private Integer filesTokens;

    /** 技能注入文本 token。 */
    @Column("skill_tokens")
    private Integer skillTokens;

    /** 跨 session 上下文记忆块 token。 */
    @Column("memory_tokens")
    private Integer memoryTokens;

    /** 对话历史（message history）token。 */
    @Column("history_tokens")
    private Integer historyTokens;

    /** ContextBreakdown 完整 JSON 快照，便于扩展 / 前端直接渲染。 */
    @Column("breakdown_json")
    private String breakdownJson;

    @Column("created_at")
    private LocalDateTime createdAt;
}
