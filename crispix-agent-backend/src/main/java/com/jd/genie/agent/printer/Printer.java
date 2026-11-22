package com.jd.genie.agent.printer;

import com.jd.genie.agent.enums.AgentType;
import com.jd.genie.agent.llm.LLM;

public interface Printer {
    /**
     * 发送消息
     *
     * @param message 消息内容
     */

    /**
     * @param usage 可选；来自 ask 的 {@link LLM.OpenAIResponse#getUsage()} 或 askTool 的 {@link LLM.ToolCallResponse#getUsage()}，非空时写入 AgentResponse 供落库
     */
    void send(String messageId, String messageType, Object message, String digitalEmployee, Boolean isFinal, LLM.Usage usage);

    default void send(String messageId, String messageType, Object message, String digitalEmployee, Boolean isFinal) {
        send(messageId, messageType, message, digitalEmployee, isFinal, null);
    }

    void send(String messageType, Object message);

    void send(String messageType, Object message, String digitalEmployee);

    void send(String messageId, String messageType, Object message, Boolean isFinal);

    void close();

    void updateAgentType(AgentType agentType);
}