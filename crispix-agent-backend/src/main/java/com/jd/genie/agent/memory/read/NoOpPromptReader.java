package com.jd.genie.agent.memory.read;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;

/**
 * PromptReader 空实现：结构化记忆关闭（memory 未开启）时使用。
 *
 * <p>返回空注入结果 {@link InjectionResult#EMPTY}，避免空指针。
 *
 * @author axuan
 * @since 1.0.0
 */
public class NoOpPromptReader implements PromptReader {

    /** @return 始终返回空注入结果 {@link InjectionResult#EMPTY} */
    @Override
    public InjectionResult build(AgentContext agentContext) {
        return InjectionResult.EMPTY;
    }
}