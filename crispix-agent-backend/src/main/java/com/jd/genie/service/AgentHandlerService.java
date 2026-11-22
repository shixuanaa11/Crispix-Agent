package com.jd.genie.service;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.model.req.AgentRequest;

/**
 * 策略+工厂模式处理
 */
public interface AgentHandlerService {

    /**
     * 处理Agent请求
     */
    String handle(AgentContext context, AgentRequest request);

    /**
     * 进入handler条件，判断是使用react还是plan and executew
     */
    Boolean support(AgentContext context, AgentRequest request);

}