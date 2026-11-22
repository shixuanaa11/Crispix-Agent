package com.jd.genie.agent.memory.core.record;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * core-L0 原始对话写入（对齐 v7 §7.7，P3 改走数据本体抽象）。
 *
 * <p>每次 {@code agent_end} 调用 {@link #record}，经 {@link MemoryRecordStore} 写入数据本体：
 * <ul>
 *   <li>本地模式（provider=sqlite）：写 SQLite {@code l0_conversations} + {@code l0_fts}；</li>
 *   <li>线上模式（provider=vikingdb）：写 {@code .memory/memory-core/conversations/YYYY-MM-DD.jsonl}
 *       （一行一消息，数据本体唯一真源）。</li>
 * </ul>
 *
 * <p>数据本体由 {@link MemoryRecordStore} 按 provider 路由，本类不再直接依赖
 * 具体存储实现（SQLite / JSONL）或手写文件写入。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class L0Recorder {

    private final MemoryRecordStore recordStore;

    /**
     * 记录一条对话消息。
     *
     * @param workspaceId    会话隔离键；为 null 时直接返回 null
     * @param sessionKey     会话标识
     * @param conversationId 对话 ID
     * @param role           角色（user / assistant / tool）
     * @param text           消息文本；为 null 时直接返回 null，超过 8000 字符截断
     * @return 生成的 recordId
     */
    public String record(String workspaceId, String sessionKey, String conversationId,
                         String role, String text) {
        if (workspaceId == null || text == null) {
            return null;
        }
        String recordId = UUID.randomUUID().toString().replace("-", "");
        long now = System.currentTimeMillis();
        String safeText = text.length() > 8000 ? text.substring(0, 8000) : text;

        boolean ok = recordStore.upsertL0(workspaceId, new MemoryL0Conversation(
                recordId, sessionKey, role, safeText, conversationId, now));
        if (ok) {
            log.info("[MemoryCore][L0Recorder] 写入完成 workspaceId={} role={} provider={} l0={}",
                    workspaceId, role, recordStore.provider(), recordStore.countL0(workspaceId));
        }
        return recordId;
    }
}
