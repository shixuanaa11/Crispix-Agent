package com.jd.genie.agent.memory.history;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.memory.history.dto.HistoryHydrationResult;

/**
 * {@link HistoryHydrator} 空实现：{@code memory.enabled=false} 时使用。
 *
 * <p>所有读取方法返回 skipped，保证上层调用无副作用。</p>
 */
public class NoOpHistoryHydrator implements HistoryHydrator {

    /**
     * 空实现，直接返回 skipped 结果。
     */
    @Override
    public HistoryHydrationResult hydrate(BaseAgent agent, AgentContext agentContext) {
        return HistoryHydrationResult.skipped();
    }

    /**
     * 空实现，返回 skipped 结果。
     */
    @Override
    public HistoryHydrationResult lastHydration() {
        return HistoryHydrationResult.skipped();
    }
}
