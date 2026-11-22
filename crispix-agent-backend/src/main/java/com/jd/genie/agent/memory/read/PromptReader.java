package com.jd.genie.agent.memory.read;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;

/**
 * 提示词读取器：将记忆注入块填入 AgentContext 的占位符。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface PromptReader {

    /**
     * 构建注入结果（含 persona / scene / task_state / recalled / session_context）。
     *
     * @param agentContext 当前 Agent 上下文，不能为 null
     * @return 组装完成的注入结果；异常时返回空结果，不抛业务异常
     */
    InjectionResult build(AgentContext agentContext);
}
