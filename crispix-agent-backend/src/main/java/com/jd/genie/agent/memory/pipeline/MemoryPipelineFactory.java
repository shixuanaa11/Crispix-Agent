package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

/**
 * 按 session 打开 {@link MemoryPipeline} 门面（prototype 实例）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Component
@RequiredArgsConstructor
public class MemoryPipelineFactory {

    private final ApplicationContext applicationContext;
    private final GenieConfig genieConfig;

    /**
     * 判断 MemoryPipeline 是否可用。
     *
     * @return {@code memory.enabled=true} 时返回 true
     */
    public boolean isAvailable() {
        return genieConfig.isMemoryEnabled();
    }

    /**
     * 打开并初始化一个会话级记忆门面。
     *
     * @param conversationId    对话 ID（= appId），不能为 null 或空白
     * @param sandboxSessionId  沙箱 / events 隔离键（= appId），不能为 null 或空白
     * @param currentSessionId  本轮 MessageSession ID，不能为 null 或空白
     * @return 已初始化的记忆门面
     * @throws IllegalArgumentException 三个参数任一为空或空白时抛出
     */
    public MemoryPipeline open(String conversationId, String sandboxSessionId, String currentSessionId) {
        if (StringUtils.isAnyBlank(conversationId, sandboxSessionId, currentSessionId)) {
            throw new IllegalArgumentException("conversationId, sandboxSessionId, currentSessionId must not be blank");
        }
        MemoryPipeline pipeline = applicationContext.getBean(MemoryPipeline.class);
        pipeline.init(conversationId, sandboxSessionId, currentSessionId);
        return pipeline;
    }

    /**
     * 打开并初始化一个会话级记忆门面（旧版，sandboxSessionId 复用 conversationId）。
     *
     * @param sessionId     本轮 MessageSession ID
     * @param conversationId 对话 ID（= appId）
     * @return 已初始化的记忆门面
     * @deprecated 使用 {@link #open(String, String, String)}，sandboxSessionId 应传 appId
     */
    @Deprecated
    public MemoryPipeline open(String sessionId, String conversationId) {
        return open(conversationId, conversationId, sessionId);
    }
}
