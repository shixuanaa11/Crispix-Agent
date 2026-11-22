package com.jd.genie.agent.memory.dto;

import com.alibaba.fastjson.annotation.JSONField;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 工具结果 offload 条目（磁盘 snake_case，对齐腾讯 offload-*.jsonl 契约）。
 *
 * <p>v7 P1 起工具结果三形态落盘：
 * <ul>
 *   <li>L0 原文 → {@code refs/*.md}（{@code resultRef} 指向）</li>
 *   <li>L1 摘要 → {@code offload-{sessionId}.jsonl} 一行一条</li>
 * </ul>
 *
 * <p>Java 内部字段保持 camelCase，序列化时经 {@link JSONField} 转为 snake_case，
 * 保证腾讯解析代码可直接校验。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OffloadEntry {

    /** ISO 8601 时间戳 */
    @JSONField(name = "timestamp")
    private String timestamp;

    /** 画布节点 ID；L2 回填前为 null */
    @JSONField(name = "node_id")
    private String nodeId;

    /** L1 生成的一句话工具描述（≤150 字符） */
    @JSONField(name = "tool_call")
    private String toolCall;

    /** 工具名称 */
    @JSONField(name = "tool_name")
    private String toolName;

    /** LLM 生成的摘要（≤200 字符） */
    @JSONField(name = "summary")
    private String summary;

    /** 原文相对路径 {@code refs/{toolCallId}-{iso}.md} */
    @JSONField(name = "result_ref")
    private String resultRef;

    /** 原始工具调用 ID（去重键） */
    @JSONField(name = "tool_call_id")
    private String toolCallId;

    /** 可替代性评分，0-10，10=摘要可完全替代原文 */
    @JSONField(name = "score")
    private Integer score;

    /** 运行时写回：true=已卸载 / "deleted"=已删除（L3 压缩用） */
    @JSONField(name = "offloaded")
    private Object offloaded;

    /** 状态，取值：pending / offloaded */
    @JSONField(name = "status")
    private String status;

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_OFFLOADED = "offloaded";
}
