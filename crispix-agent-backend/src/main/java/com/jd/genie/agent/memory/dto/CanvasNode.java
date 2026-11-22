package com.jd.genie.agent.memory.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Mermaid 画布中的一个节点。
 *
 * <p>由 events 流 replay 确定性渲染，LLM 通过 Mermaid 图理解任务状态。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CanvasNode {

    /** 节点唯一标识 */
    private String id;

    /** 节点类型，取值：tool / plan_step / check / fact */
    private String type;

    /** 节点显示文本 */
    private String label;

    /** 节点状态，取值：pending / running / done / failed */
    private String status;

    /** 关联的 node_id / tool_call_id */
    private String refId;

    /**
     * 可选：命中 artifact_produced 事件时回填，指向 &lt;file-guide&gt; 中的同一条目。
     */
    private String fileId;

    /** 子节点 ID 列表（用于 Mermaid subgraph） */
    private java.util.List<String> children;

    public static final String TYPE_TOOL = "tool";
    public static final String TYPE_PLAN_STEP = "plan_step";
    public static final String TYPE_CHECK = "check";
    public static final String TYPE_FACT = "fact";

    public static final String STATUS_PENDING = "pending";
    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_FAILED = "failed";
}