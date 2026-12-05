package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.enums.RoleType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 解析当前轮次序号（1-based）：统计已注入 Memory 中的非临时 USER 消息数 + 1。
 */
@Slf4j
@Component
public class TurnIndexResolver {

    public static int resolve(BaseAgent agent) {
        if (agent == null || agent.getMemory() == null) {
            return 1;
        }
        return resolve(agent.getMemory());
    }

    public static int resolve(Memory memory) {
        if (memory == null || memory.getMessages() == null || memory.getMessages().isEmpty()) {
            return 1;
        }
        int priorUserTurns = (int) memory.getMessages().stream()
                .filter(m -> m != null && !m.isEphemeral() && RoleType.USER == m.getRole())
                .count();
        return priorUserTurns + 1;
    }

    public int resolve(String sessionId, Memory memory) {
        return resolve(memory);
    }

    public int resolve(String sessionId, String userId, Memory memory) {
        return resolve(memory);
    }
}
