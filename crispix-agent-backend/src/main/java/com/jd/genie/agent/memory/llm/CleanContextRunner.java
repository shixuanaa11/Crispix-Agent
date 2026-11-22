package com.jd.genie.agent.memory.llm;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 内务 LLM 调用的隔离执行器（v7 P5 前置）。
 *
 * <p>记忆管线内部的 LLM 调用（L1 抽取 / L2 场景整合 / L3 persona / L1 去重等）使用独立的
 * 临时 {@link AgentContext} 执行，保证：
 * <ul>
 *   <li><b>不污染主 Agent</b>：内务调用无打印机、无 base message 列表、无会话状态，纯单次问答；</li>
 *   <li><b>可观测</b>：每个任务独立 requestId（{@code memory-{task}-{uuid}}），便于日志追踪与成本核算；</li>
 *   <li><b>并发安全</b>：每次调用新建 context，无跨会话共享。</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Component
public class CleanContextRunner {

    private static final String INTERNAL_SESSION = "memory-internal";

    /**
     * 为内务 LLM 调用构建隔离的临时上下文。
     *
     * @param task 记忆任务类型，决定 requestId 前缀；为 {@code null} 时回退到 {@link MemoryLlmTask#DEFAULT}
     * @return 新建的隔离 {@link AgentContext}，永不返回 {@code null}
     */
    public AgentContext create(MemoryLlmTask task) {
        return AgentContext.builder()
                .requestId("memory-" + (task != null ? task : MemoryLlmTask.DEFAULT)
                        + "-" + UUID.randomUUID().toString().substring(0, 8))
                .sessionId(INTERNAL_SESSION)
                .conversationId(INTERNAL_SESSION)
                .build();
    }

    /**
     * 默认任务（未知任务类型）的隔离上下文。
     *
     * @return 以 {@link MemoryLlmTask#DEFAULT} 构建的隔离 {@link AgentContext}，永不返回 {@code null}
     */
    public AgentContext create() {
        return create(MemoryLlmTask.DEFAULT);
    }
}
