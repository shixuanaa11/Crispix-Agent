package com.jd.genie.data.Service;

import com.mybatisflex.core.service.IService;
import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.data.entity.MessageSession;

/**
 * 用户消息段表服务层。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface MessageSessionService extends IService<MessageSession> {

    /**
     * 判断指定conversationId下是否存在MessageSession记录
     * @param conversationId 会话ID
     * @return 存在返回true，不存在返回false
     */
    boolean existsByConversationId(String conversationId);

    /**
     * 按消息段累加 LLM token 用量（原子 UPDATE）。
     */
    void addLlmTokens(String sessionId, int inputDelta, int outputDelta, int totalDelta);

    /**
     * 保存本轮最终上下文窗口快照到 context_breakdown_json（UPSERT 语义，直接 UPDATE 已有记录）。
     * 历史记录页通过此字段初始化圆环，保证与 SSE 数据源一致。
     *
     * @param sessionId     消息段 ID
     * @param breakdownJson ContextBreakdown 序列化 JSON
     */
    void saveContextBreakdown(String sessionId, String breakdownJson);

    /**
     * 标记消息段进入 Agent 运行态，并写入 requestId。
     *
     * @param sessionId 消息段 ID
     * @param requestId Agent 请求 ID（traceId）
     */
    void markRunStarted(String sessionId, String requestId);

    /**
     * 标记消息段运行结束，并写入 completed_at。
     *
     * @param sessionId  消息段 ID
     * @param runStatus  终态，不能为 null
     */
    void markRunFinished(String sessionId, AgentSessionRunStatus runStatus);

    /**
     * 查询 conversation 下是否存在 RUNNING 消息段。
     *
     * @param conversationId 项目 ID
     * @return 存在 RUNNING 时返回 {@code true}
     */
    boolean existsRunningByConversationId(String conversationId);

    /**
     * 查询 conversation 下最新一条消息段。
     *
     * @param conversationId 项目 ID
     * @return 最新消息段；不存在时返回 {@code null}
     */
    MessageSession findLatestByConversationId(String conversationId);
}
