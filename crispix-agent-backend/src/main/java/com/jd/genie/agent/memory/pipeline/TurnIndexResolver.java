package com.jd.genie.agent.memory.pipeline;

import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 解析当前轮次序号（1-based）。
 *
 * <p>从已注入 Memory 或 core-L0（数据本体）解析轮次序号。
 * v7 P5：events.jsonl 已停写并移除，fallback 从 core L0 统计
 * （经 {@link MemoryRecordStore} 路由：本地 SQLite / 线上 conversations JSONL）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnIndexResolver {

    private final GenieConfig genieConfig;
    private final MemoryRecordStore recordStore;

    /**
     * 解析轮次序号（userId 未知场景）。
     *
     * @param sessionId 会话标识，不能为 null
     * @param memory    已注入的 Memory，可为 null
     * @return 轮次序号，从 1 开始；无数据时返回 1
     */
    public int resolve(String sessionId, Memory memory) {
        return resolve(sessionId, null, memory);
    }

    /**
     * 解析轮次序号（1-based）。
     *
     * <p>优先从 Memory 消息中统计 user 消息数 +1；无 Memory 时若 memory 开启，
     * 从 core-L0 数据本体按 session+role 统计；两者均不可用时返回 1。
     *
     * @param sessionId 会话标识，不能为 null
     * @param userId    用户标识，可为 null，作为 core 隔离键回退 sessionId
     * @param memory    已注入的 Memory，可为 null
     * @return 轮次序号，从 1 开始；解析失败时返回 1
     */
    public int resolve(String sessionId, String userId, Memory memory) {
        if (memory != null && memory.getMessages() != null && !memory.getMessages().isEmpty()) {
            int priorUserTurns = (int) memory.getMessages().stream()
                    .filter(m -> RoleType.USER == m.getRole())
                    .count();
            int turnIndex = priorUserTurns + 1;
            log.info("[Memory][TurnIndex] 从 Memory 解析 sessionId={} priorUserTurns={} turnIndex={}",
                    sessionId, priorUserTurns, turnIndex);
            return turnIndex;
        }
        if (genieConfig.isMemoryEnabled()) {
            // events.jsonl 已停写（P5），从 core-L0 数据本体统计 user 消息
            try {
                String coreWorkspaceId = StringUtils.defaultIfBlank(userId, sessionId);
                long priorUserTurns = recordStore.countL0BySessionAndRole(coreWorkspaceId, sessionId, "user");
                int turnIndex = (int) priorUserTurns + 1;
                log.info("[Memory][TurnIndex] 从 core-L0 解析 sessionId={} workspaceId={} priorUserTurns={} turnIndex={}",
                        sessionId, coreWorkspaceId, priorUserTurns, turnIndex);
                return turnIndex;
            } catch (Exception e) {
                log.warn("[Memory][TurnIndex] 从 core-L0 解析失败 sessionId={}: {}", sessionId, e.getMessage());
                return 1;
            }
        }
        return 1;
    }
}
