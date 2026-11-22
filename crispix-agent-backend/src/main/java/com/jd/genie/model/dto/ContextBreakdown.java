package com.jd.genie.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 上下文窗口用量分层明细快照（v2 双层指标）。
 *
 * <p>由 {@code ContextWindowMeter} 在每次 think() 重建完整 system prompt 后计量产出，用于：
 * <ul>
 *   <li>SSE {@code context_usage} 事件实时推送给前端，渲染分层占比进度条；</li>
 *   <li>UPSERT {@code message_session.context_breakdown_json}，供历史记录页回显。</li>
 * </ul>
 *
 * <h3>v2 双层指标设计</h3>
 * <pre>
 * 用户层（主圆环）：
 *   contextUsagePercent = promptTokens / modelWindow × 100
 *   → 用户看到的始终是 "当前使用 / 模型上限（128K / 1M）"
 *
 * 系统层（Runtime Status，折叠区）：
 *   runtimeUsage = promptTokens / runtimeBudget（可 > 1.0）
 *   → 驱动压缩策略、Memory 注入决策
 * </pre>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ContextBreakdown {

    // ── 用户层（主 UI）─────────────────────────────────────────

    /**
     * 模型标称最大输入窗口（如 128000 / 1000000），即用户认知的"模型上限"。
     * UI 主圆环使用此值作为分母。
     */
    private int modelWindow;

    /**
     * 本次 think() 最终 Prompt 真实 token 数（tokenizer 实测，非估算）。
     * 用于六分量明细的 Total 行及圆环分子。
     */
    private int promptTokens;

    /**
     * 用户侧占用百分比 = promptTokens / modelWindow × 100，保留 2 位小数。
     * <b>主圆环展示此值。</b>
     */
    private double contextUsagePercent;

    /**
     * 会话历史最高 contextUsagePercent（单调增长）。
     * 前端圆环主体展示此峰值，避免因压缩导致百分比回落让用户困惑。
     */
    private Double peakContextUsagePercent;

    /**
     * 对应峰值时的 promptTokens（供 Tooltip 展示 "历史最高 82K / 128K"）。
     */
    private Integer peakPromptTokens;

    // ── 系统层（Runtime Status，详情页折叠）──────────────────────

    /**
     * 系统运行时安全输入预算 = modelWindow × runtimeBudgetRatio。
     * 对分离窗口模型（doubao/qwen/GPT）默认 = modelWindow；
     * 对共享窗口模型（Claude）= modelWindow × 0.65（预留输出空间）。
     * 压缩策略、Memory 注入均以此为分母。
     */
    private int runtimeBudget;

    /**
     * 运行时使用比 = promptTokens / runtimeBudget，可超过 1.0。
     * 仅用于后端调度决策，不展示为主圆环。
     */
    private double runtimeUsage;

    /**
     * 运行时占用百分比 = runtimeUsage × 100，保留 2 位小数（可超过 100%）。
     * 展示在 Runtime Status 折叠区。
     */
    private double runtimeUsagePercent;

    /**
     * 压缩级别：null / "level1"（部分注入）/ "level2"（强制压缩）。
     * 展示在 Runtime Status 折叠区。
     */
    private String compressionLevel;

    // ── 兼容字段（保留，避免存量 JSON 解析失败）───────────────────

    /**
     * @deprecated 使用 {@link #modelWindow} 代替。
     */
    @Deprecated
    private int maxInputTokens;

    /**
     * @deprecated 使用 {@link #runtimeBudget} 代替。
     */
    @Deprecated
    private int effectiveMaxTokens;

    /**
     * @deprecated 使用 {@link #promptTokens} 代替。
     */
    @Deprecated
    private int totalTokens;

    /**
     * @deprecated 使用 {@link #runtimeUsage} 代替。
     */
    @Deprecated
    private double ratio;

    /**
     * @deprecated 使用 {@link #contextUsagePercent} 代替。
     */
    @Deprecated
    private double usagePercent;

    /**
     * @deprecated 使用 {@link #peakContextUsagePercent} 代替。
     */
    @Deprecated
    private Double peakUsagePercent;

    /**
     * @deprecated 使用 {@link #peakPromptTokens} 代替。
     */
    @Deprecated
    private Integer peakTotalTokens;

    /**
     * @deprecated 使用 {@link #compressionLevel} 代替。
     */
    @Deprecated
    private String contextWarning;

    /** 分层明细，便于前端直接渲染（顺序即展示顺序）。 */
    private List<Component> components;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Component {
        /** 组件机器名：systemBase / tools / files / skill / memory / history。 */
        private String name;
        /** 组件中文展示名。 */
        private String label;
        /** 该组件 token 数。 */
        private int tokens;
        /** 占总量百分比（基于 promptTokens），保留 2 位小数。 */
        private double percent;
    }
}
