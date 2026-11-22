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
 * 用户对话会话表 实体类。
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("conversation")
public class Conversation implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会话ID，使用UUID或类似机制生成，主键
     */
    @Id
    private String conversationId;

    /**
     * 用户唯一标识 (如 ERP)
     */
    private String userId;

    /**
     * 会话标题，可由首轮对话生成
     */
    private String title;

    /**
     * 用户初始提问内容
     */
    private String initialQuery;

    /**
     * 用户上传图片列表（JSON数组：URL或对象）
     */
    private String initialImages;

    /**
     * 用户初始智能体模式（0-react 1-plan）
     */
    private Integer initialDeepthink;

    /**
     * 用户创建项目时选择的工具列表（JSON数组：toolId 字符串列表）
     */
    private String initialToolIds;

    /**
     * 创建/进入会话时用户勾选的自选 skill（JSON 数组，元素为 skill_definition.skill_key）。
     * 与 initialToolIds 同级，仅存初始态快照，用于重新进入会话时恢复默认勾选项。
     */
    private String initialSkill;

    /**
     * 本次会话绑定的主Agent ID
     */
    private String agentId;

    /**
     * 项目会话累计 LLM 输入 token（列 input_tokens；未累加为 0）
     */
    private int inputTokens;

    /**
     * 累计输出 token（列 output_tokens）
     */
    private int outputTokens;

    /**
     * 累计总 token（列 total_tokens）
     */
    private int totalTokens;

    /**
     * 上下文占用百分比快照（0-100），由 injectContextMemory 写入。
     * 实时 UI 以 SSE context_usage 事件为准，此字段供列表页/重进页快速展示概览。
     * <p>分层明细（skill/tool 占比等）见独立表 conversation_context_metric。
     */
    private java.math.BigDecimal contextUsagePercent;

    /**
     * 创建时间（支持纳秒）
     */
    private LocalDateTime createdAt;

    /**
     * 最后更新时间（支持纳秒）
     */
    private LocalDateTime updatedAt;

    /**
     * 是否删除: 0-未删除, 1-已删除
     */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

}


