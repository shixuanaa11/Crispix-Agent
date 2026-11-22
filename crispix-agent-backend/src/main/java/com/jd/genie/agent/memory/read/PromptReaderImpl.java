package com.jd.genie.agent.memory.read;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.injection.ContextInjector;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import lombok.RequiredArgsConstructor;

/**
 * PromptReader 默认实现：委托 {@link ContextInjector} 组装五字段注入结果。
 *
 * <p>把 persona / scene / task_state / recalled / session_context 五类记忆注入块
 * 组装成 {@link InjectionResult}，供调用方填充到 Prompt 占位符。
 *
 * @author axuan
 * @since 1.0.0
 */
@RequiredArgsConstructor
public class PromptReaderImpl implements PromptReader {

    private final ContextInjector contextInjector;

    /**
     * 构建注入结果。
     *
     * @param agentContext 当前 Agent 上下文，用于取 userId 作为隔离键，不能为 null
     * @return 组装完成的五字段注入结果
     */
    @Override
    public InjectionResult build(AgentContext agentContext) {
        return contextInjector.build(agentContext, agentContext.getUserId());
    }
}