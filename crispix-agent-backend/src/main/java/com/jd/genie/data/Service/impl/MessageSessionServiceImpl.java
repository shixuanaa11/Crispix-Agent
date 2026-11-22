package com.jd.genie.data.Service.impl;

import com.mybatisflex.core.query.QueryWrapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.data.entity.MessageSession;
import com.jd.genie.data.mapper.MessageSessionMapper;
import com.jd.genie.data.Service.MessageSessionService;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;



/**
 * 用户消息段表（每次用户发送消息创建一条记录） 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageSessionServiceImpl extends ServiceImpl<MessageSessionMapper, MessageSession> implements MessageSessionService {

    @Override
    public boolean existsByConversationId(String conversationId) {
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("conversation_id",conversationId);
        return this.count(queryWrapper) > 0;
    }

    @Override
    public void addLlmTokens(String sessionId, int inputDelta, int outputDelta, int totalDelta) {
        if (sessionId == null || sessionId.isEmpty()) {
            return;
        }
        if (inputDelta == 0 && outputDelta == 0 && totalDelta == 0) {
            return;
        }
        getMapper().addLlmTokens(sessionId, inputDelta, outputDelta, totalDelta, LocalDateTime.now());
    }

    @Override
    public void saveContextBreakdown(String sessionId, String breakdownJson) {
        if (sessionId == null || sessionId.isEmpty() || breakdownJson == null) {
            return;
        }
        getMapper().saveContextBreakdown(sessionId, breakdownJson, LocalDateTime.now());
    }

    @Override
    public void markRunStarted(String sessionId, String requestId) {
        if (sessionId == null || sessionId.isEmpty() || requestId == null || requestId.isEmpty()) {
            return;
        }
        getMapper().markRunStarted(sessionId, requestId, AgentSessionRunStatus.RUNNING.code(), LocalDateTime.now());
    }

    @Override
    public void markRunFinished(String sessionId, AgentSessionRunStatus runStatus) {
        if (sessionId == null || sessionId.isEmpty() || runStatus == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        getMapper().markRunFinished(sessionId, runStatus.code(), now, now);
    }

    @Override
    public boolean existsRunningByConversationId(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return false;
        }
        QueryWrapper queryWrapper = QueryWrapper.create()
                .eq("conversation_id", conversationId)
                .eq("run_status", AgentSessionRunStatus.RUNNING.code());
        return this.count(queryWrapper) > 0;
    }

    @Override
    public MessageSession findLatestByConversationId(String conversationId) {
        if (conversationId == null || conversationId.isEmpty()) {
            return null;
        }
        return getOne(QueryWrapper.create()
                .eq("conversation_id", conversationId)
                .orderBy("created_at", false)
                .limit(1));
    }
}
