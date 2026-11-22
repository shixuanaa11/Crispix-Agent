package com.jd.genie.agent.memory.core.recall;

import com.jd.genie.agent.agent.AgentContext;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 记忆检索工具调用预算守卫（对齐腾讯 memory-tools-guide：每轮合计 ≤3 次）。
 *
 * <p>仅对 {@code memory_search} 与 {@code conversation_search} 计数；
 * 同一 {@link AgentContext}（单次用户请求 / ReAct 轮次）内共享计数。
 */
@Component
public class RetrievalBudgetGuard {

    /** 每轮 memory_search + conversation_search 合计上限。 */
    public static final int MAX_CALLS_PER_TURN = 3;

    private static final String BUDGET_EXCEEDED =
            "检索预算已用完（每轮 memory_search 与 conversation_search 合计最多 "
                    + MAX_CALLS_PER_TURN + " 次）。请基于已有记忆与对话信息回答，勿再搜索。";

    /**
     * 尝试消耗一次检索预算。
     *
     * @return 空表示允许并已计数；非空为应返回给 LLM 的拒绝文案
     */
    public Optional<String> tryConsume(AgentContext ctx) {
        if (ctx == null) {
            return Optional.of("Error: agent context not available");
        }
        if (ctx.getRetrievalCallCount() >= MAX_CALLS_PER_TURN) {
            return Optional.of(BUDGET_EXCEEDED);
        }
        ctx.setRetrievalCallCount(ctx.getRetrievalCallCount() + 1);
        return Optional.empty();
    }
}
