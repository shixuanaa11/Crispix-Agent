package com.jd.genie.agent.memory.history.checkpoint;

/**
 * 短期记忆 checkpoint 统一命名常量（区别于 Core {@code CheckpointManager} 与 PlanSolve {@code message_plan}）。
 *
 * <p>所有 checkpoint 相关组件（{@link ConversationCheckpointService}、
 * {@code StandardHistoryHydrator}、{@code LegacySessionHydrator}、{@code MemoryWriterImpl}）
 * 统一引用本类常量，避免日志前缀 / 策略标识散落各处各写各的、运维排查时难以按关键字串联全链路。</p>
 */
public final class ShortTermCheckpointTags {

    /** 日志前缀，便于与 {@code [MemoryCore][PgVector]} / {@code [CoreCheckpoint]} 区分，全链路统一使用。 */
    public static final String LOG_PREFIX = "[Memory][Checkpoint]";

    /** hydrate 命中 {@code conversation_checkpoint} 表（{@link com.jd.genie.agent.memory.history.dto.HistoryHydrationResult#strategy()}）。 */
    public static final String STRATEGY_CHECKPOINT = "checkpoint";

    /** hydrate 因 checkpoint miss 回退到产品表（{@code message_session}/{@code message_result}）的兜底策略标识。 */
    public static final String STRATEGY_LEGACY_FALLBACK = "legacy_fallback";

    private ShortTermCheckpointTags() {
    }
}
