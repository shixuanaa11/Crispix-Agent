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
import java.time.LocalDateTime;

/**
 * Skill 消息载荷（运行期历史），对应 message_skill 表。
 *
 * <p>与 {@code message_tool} / {@code message_result} 同属 message 子表，按
 * {@code sessionId} + {@code messageId} 关联一条 SSE / 持久化消息。
 *
 * <p>区别于 {@code message_tool}：
 * <ul>
 *   <li>不存 SKILL 全文（全文在 {@code skill_definition.full_content}，全局只存一份）；</li>
 *   <li>用 {@code skillKey} + {@code skillVersion} 引用 skill 定义；</li>
 *   <li>记录 Agent 对 skill 的操作动作（injected / activated / read_ref）。</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("message_skill")
public class MessageSkill implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /** 消息段ID，关联 message_session.session_id。 */
    private String sessionId;

    /** 消息ID，与主消息流对齐。 */
    private String messageId;

    /**
     * SSE 消息类型：{@code skill} / {@code skill_injected} 等。
     */
    private String messageType;

    /** skill 唯一标识，对应 skill_definition.skill_key。 */
    private String skillKey;

    /** 当时使用的 skill 版本（对应 skill_definition.version）。 */
    private Integer skillVersion;

    /**
     * 操作动作：
     * <ul>
     *   <li>{@code injected} — 本步将 skill 的 core_instructions 注入 system prompt</li>
     *   <li>{@code activated} — LLM 调用 skill_read_tool 深读 SKILL.md</li>
     *   <li>{@code read_ref} — 深读 skill 目录内附属文件</li>
     * </ul>
     */
    private String action;

    /** skill_read_tool 入参等（JSON），可空。 */
    private String skillParam;

    /**
     * 引用路径（relative_path 或 file_path），不存 SKILL 全文。
     * {@code activated} 时填 SKILL.md 路径，{@code read_ref} 时填附属文件路径。
     */
    private String skillRef;

    /** 该次 skill 相关 token 估算（可选，injected 时填 core_instructions 的 token 计数）。 */
    private Integer tokens;

    /** SSE resultMap 快照（JSON，不含 SKILL 全文，如 {skillName, version}）。 */
    private String resultMap;

    /** 冗余 Agent 类型，便于按 agent 检索。 */
    private Integer agentType;

    /** 逻辑删除：0-未删除，1-已删除。 */
    @Column(value = "isDelete", isLogicDelete = true)
    private Integer isDelete;

    private LocalDateTime createdAt;
}
