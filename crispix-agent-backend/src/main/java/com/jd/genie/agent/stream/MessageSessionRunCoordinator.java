package com.jd.genie.agent.stream;

import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.common.ErrorCode;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.entity.MessageSession;
import com.jd.genie.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 消息段 Agent 运行态协调器，统一管理启动、结束与并发拦截。
 *
 * <p>同一 conversation 不允许并行 {@link AgentSessionRunStatus#RUNNING}，避免用户回页重发导致双 Agent。</p>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
public class MessageSessionRunCoordinator {

    @Autowired
    private MessageSessionService messageSessionService;

    /**
     * 新 query 前校验 conversation 是否空闲。
     *
     * @param conversationId 项目 ID（appId），可为 null（忽略）
     * @throws BusinessException 存在 RUNNING 消息段时抛出 {@link ErrorCode#AGENT_SESSION_RUNNING}
     */
    public void assertConversationIdle(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return;
        }
        if (messageSessionService.existsRunningByConversationId(conversationId)) {
            throw new BusinessException(ErrorCode.AGENT_SESSION_RUNNING);
        }
    }

    /**
     * 标记消息段进入执行中，并绑定本轮 requestId。
     *
     * @param sessionId 消息段 ID
     * @param requestId Agent 请求 ID（traceId）
     */
    public void markStarted(String sessionId, String requestId) {
        messageSessionService.markRunStarted(sessionId, requestId);
        log.info("[AgentStream] session RUNNING sessionId={} requestId={}", sessionId, requestId);
    }

    /**
     * 标记消息段正常结束。
     *
     * @param sessionId 消息段 ID
     */
    public void markCompleted(String sessionId) {
        finish(sessionId, AgentSessionRunStatus.COMPLETED);
    }

    /**
     * 标记消息段异常结束。
     *
     * @param sessionId 消息段 ID
     */
    public void markFailed(String sessionId) {
        finish(sessionId, AgentSessionRunStatus.FAILED);
    }

    /**
     * 解析 conversation 下最新消息段的运行态。
     *
     * @param conversationId 项目 ID
     * @return 最新运行态；尚无消息段时返回 {@code null}
     */
    public AgentSessionRunStatus resolveLatestRunStatus(String conversationId) {
        MessageSession latest = messageSessionService.findLatestByConversationId(conversationId);
        if (latest == null) {
            return null;
        }
        return AgentSessionRunStatus.fromCode(latest.getRunStatus());
    }

    private void finish(String sessionId, AgentSessionRunStatus status) {
        if (sessionId == null || sessionId.isEmpty()) {
            return;
        }
        messageSessionService.markRunFinished(sessionId, status);
        log.info("[AgentStream] session {} sessionId={}", status.code(), sessionId);
    }
}
