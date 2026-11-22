package com.jd.genie.agent.memory.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * L1.5 任务生命周期门神判定结果（TaskJudgment 五字段）。
 *
 * <p>对齐腾讯 {@code l15-prompt.ts} 输出契约。核心闸门是 {@code isLongTask}：
 * <ul>
 *   <li>{@code isLongTask=false}（闲聊/单轮问答）→ <b>永不建画布</b>，仅 refs+jsonl</li>
 *   <li>{@code isLongTask=true}（多步工程）→ 创建或续写 mmd；offload-L2 归入节点</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TaskJudgment {

    /** 当前任务是否已结束（无 currentMmd 时必须为 true） */
    private Boolean taskCompleted;

    /** 最新诉求是否是需要多步操作的复杂工程（闲聊/单轮 = false） */
    private Boolean isLongTask;

    /** 是否在延续 availableMmds 中的历史任务 */
    private Boolean isContinuation;

    /** 延续的目标 MMD 文件名（不含路径前缀），isContinuation=true 时必填 */
    private String continuationMmdFile;

    /** 新长任务的简短标签（≤30 字符 kebab-case），isContinuation=false 且 isLongTask=true 时必填 */
    private String newTaskLabel;

    /**
     * 是否命中长任务判定。
     *
     * @return 是长任务返回 true；isLongTask 为 null 时返回 false
     */
    public boolean isLongTaskOrNull() {
        return Boolean.TRUE.equals(isLongTask);
    }

    /**
     * 是否命中延续判定。
     *
     * @return 是延续任务返回 true；isContinuation 为 null 时返回 false
     */
    public boolean isContinuationOrNull() {
        return Boolean.TRUE.equals(isContinuation);
    }

    /**
     * 是否命中任务结束判定。
     *
     * @return 任务已结束（taskCompleted=true）返回 true；taskCompleted 为 null 时也返回 true
     */
    public boolean isTaskCompletedOrNull() {
        return !Boolean.FALSE.equals(taskCompleted);
    }
}
