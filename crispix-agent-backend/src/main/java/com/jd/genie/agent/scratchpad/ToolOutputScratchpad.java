package com.jd.genie.agent.scratchpad;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具输出暂存区（Scratchpad）
 *
 * <p>当工具输出超过配置阈值时，将完整内容存入此暂存区，
 * Memory 中只保留一条简短的引用消息（摘要 + ref key），
 * 避免大块工具输出常驻 Memory 累积 token。</p>
 *
 * <p>存储结构：{@code requestId -> (refId -> ScratchEntry)}
 * 生命周期与一次 Agent run 绑定；run 结束后调用 {@link #evict(String)} 释放。
 * 如需持久化或跨节点共享，可将底层实现替换为 Redis（接口不变）。</p>
 */
@Slf4j
@Component
public class ToolOutputScratchpad {

    /** 每条暂存记录最大保留时长（毫秒），兜底防止内存泄漏 */
    private static final long MAX_TTL_MS = 2 * 60 * 60 * 1000L; // 2 小时

    /** 外层 key：requestId；内层 key：refId */
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ScratchEntry>> store
            = new ConcurrentHashMap<>();

    // -------------------------------------------------------------------------
    // 写入
    // -------------------------------------------------------------------------

    /**
     * 将工具输出完整内容存入暂存区，返回用于上下文引用的 refId。
     *
     * @param requestId  本次 Agent run 的唯一标识（{@code AgentContext.requestId}）
     * @param toolCallId 工具调用 ID（{@code ToolCall.id}）
     * @param fullOutput 工具返回的完整输出文本
     * @return refId（格式 {@code requestId:toolCallId}），写入 Memory 的引用消息中
     */
    public String store(String requestId, String toolCallId, String fullOutput) {
        String refId = requestId + ":" + toolCallId;
        store.computeIfAbsent(requestId, k -> new ConcurrentHashMap<>())
                .put(refId, new ScratchEntry(fullOutput, Instant.now().toEpochMilli()));
        log.debug("Scratchpad stored refId={} size={}chars requestId={}", refId, fullOutput.length(), requestId);
        return refId;
    }

    // -------------------------------------------------------------------------
    // 读取
    // -------------------------------------------------------------------------

    /**
     * 根据 refId 检索完整工具输出。
     *
     * @param requestId 本次 Agent run 的唯一标识
     * @param refId     {@link #store} 返回的引用 ID
     * @return 完整输出内容；若已过期或不存在则返回 null
     */
    public String retrieve(String requestId, String refId) {
        ConcurrentHashMap<String, ScratchEntry> sessionMap = store.get(requestId);
        if (sessionMap == null) return null;
        ScratchEntry entry = sessionMap.get(refId);
        if (entry == null) return null;
        if (isExpired(entry)) {
            sessionMap.remove(refId);
            return null;
        }
        return entry.content;
    }

    // -------------------------------------------------------------------------
    // 生命周期
    // -------------------------------------------------------------------------

    /**
     * 释放指定 requestId 的所有暂存数据（Agent run 结束时调用）。
     */
    public void evict(String requestId) {
        ConcurrentHashMap<String, ScratchEntry> removed = store.remove(requestId);
        if (removed != null) {
            log.debug("Scratchpad evicted requestId={} entries={}", requestId, removed.size());
        }
    }

    /**
     * 全局过期扫描（可选，由定时任务调用）。清理超过 TTL 的孤儿条目。
     */
    public void sweepExpired() {
        int cleaned = 0;
        for (Map.Entry<String, ConcurrentHashMap<String, ScratchEntry>> session : store.entrySet()) {
            session.getValue().entrySet().removeIf(e -> isExpired(e.getValue()));
            if (session.getValue().isEmpty()) {
                store.remove(session.getKey());
                cleaned++;
            }
        }
        if (cleaned > 0) {
            log.debug("Scratchpad sweepExpired removed {} empty sessions", cleaned);
        }
    }

    // -------------------------------------------------------------------------
    // 私有
    // -------------------------------------------------------------------------

    private boolean isExpired(ScratchEntry entry) {
        return Instant.now().toEpochMilli() - entry.createdAtMs > MAX_TTL_MS;
    }

    private static class ScratchEntry {
        final String content;
        final long createdAtMs;

        ScratchEntry(String content, long createdAtMs) {
            this.content = content;
            this.createdAtMs = createdAtMs;
        }
    }
}
