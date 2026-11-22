package com.jd.genie.agent.memory.history;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.memory.history.dto.HistoryHydrationResult;

import java.util.ArrayList;

/**
 * 短期记忆读路径接口：每轮回合开始 hydrate 一次历史 messages[]。
 *
 * <p>实现需在回合开始前加载历史并注入 Agent {@link Memory}。
 * Plan 模式下 Executor hydrate 后可通过 {@link #copyHydratedMessages} 复制给 PlanningAgent，避免重复读库。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface HistoryHydrator {

    /**
     * 回合开始 hydrate 一次历史并注入 Agent。
     *
     * @param agent        当前 Agent，不能为 null
     * @param agentContext 当前 Agent 上下文，不能为 null
     * @return hydrate 结果（checkpoint / skipped）
     */
    HistoryHydrationResult hydrate(BaseAgent agent, AgentContext agentContext);

    /**
     * 返回最近一次 hydrate 结果（策略、注入条数等）。
     *
     * @return 最近一次 {@link HistoryHydrationResult}
     */
    HistoryHydrationResult lastHydration();

    /**
     * 将 {@code source} 已 hydrate 的历史消息复制到 {@code target}，避免重复 inject/读库。
     *
     * <p>典型场景：PlanSolve 中 Executor hydrate 后，PlanningAgent 复用同一份 messages[]。
     *
     * @param source 已 hydrate 的源 Agent，可为 null（为 null 时直接返回）
     * @param target 目标 Agent，可为 null（为 null 时直接返回）
     */
    default void copyHydratedMessages(BaseAgent source, BaseAgent target) {
        if (source == null || target == null || source.getMemory() == null) {
            return;
        }
        if (target.getMemory() == null) {
            target.setMemory(new Memory());
        }
        target.getMemory().addMessages(new ArrayList<>(source.getMemory().getMessages()));
    }
}
