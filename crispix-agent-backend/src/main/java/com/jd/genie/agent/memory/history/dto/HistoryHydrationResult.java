package com.jd.genie.agent.memory.history.dto;

import com.jd.genie.agent.memory.history.checkpoint.ShortTermCheckpointTags;

/**
 * 短期记忆 hydrate 结果 DTO。
 *
 * @param strategy            策略标识：{@link ShortTermCheckpointTags#STRATEGY_CHECKPOINT} /
 *                            {@link ShortTermCheckpointTags#STRATEGY_LEGACY_FALLBACK} / null（skipped）
 * @param turnsInjected       注入的消息条数
 * @param contextWarning      保留字段（L4 退役后恒为 null）
 * @param legacyFallback      是否命中 legacy 兜底路径（checkpoint miss 时回退产品表历史）
 * @param summaryBlockPresent 保留字段（L4 退役后恒为 false）
 */
public record HistoryHydrationResult(
        String strategy,
        int turnsInjected,
        String contextWarning,
        boolean legacyFallback,
        boolean summaryBlockPresent
) {
    /** 未执行 hydrate 或参数无效。 */
    public static HistoryHydrationResult skipped() {
        return new HistoryHydrationResult(null, 0, null, false, false);
    }

    /** {@code conversation_checkpoint} miss，回退产品表历史命中（同时触发 legacy → checkpoint 回填，详见 StandardHistoryHydrator）。 */
    public static HistoryHydrationResult legacyFallback(int messageCount) {
        return new HistoryHydrationResult(
                ShortTermCheckpointTags.STRATEGY_LEGACY_FALLBACK, messageCount, null, true, false);
    }

    /** {@code conversation_checkpoint} 表命中。 */
    public static HistoryHydrationResult checkpoint(int messageCount) {
        return new HistoryHydrationResult(
                ShortTermCheckpointTags.STRATEGY_CHECKPOINT, messageCount, null, false, false);
    }
}
