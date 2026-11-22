package com.jd.genie.service;

import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.model.response.AgentResponse;

public interface MessagePersistenceService {
    void persistFinal(AgentRequest request, AgentResponse response, String finalResult);

    /**
     * 整段 Agent 执行结束后调用：按当前 message_session 上的累计 token，一次性累加到 conversation。
     */
    void flushConversationLlmTokens(AgentRequest request);
}