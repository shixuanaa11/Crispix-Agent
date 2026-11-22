package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.agent.memory.dto.ToolPair;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Per-session 工具摘要管理器（per-session 实例）。
 *
 * 队列 + LLM 批量摘要，持久化落盘 offload jsonl（MySQL 镜像已移除）。
 * v7 P1 起工具结果落盘（对齐后端 offload）：
 * - L0 原文：writeRefMd 写入 .memory/context-offload/{agent}/refs/*.md
 * - L1 摘要：appendOffloadEntries 写入 offload-{sessionId}.jsonl（summary 异步回写）
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component("offloadManager")
@Scope("prototype")
public class OffloadManager {

    @Autowired
    private OffloadSummarizer offloadSummarizer;
    @Autowired
    private GenieConfig genieConfig;
    @Autowired
    private OffloadStorage offloadStorage;
    @Autowired
    private CanvasBuilder canvasBuilder;

    /** 待批量摘要的工具结果队列（FIFO，线程安全） */
    private final Queue<ToolPair> pendingBuffer = new ConcurrentLinkedQueue<>();
    /** 节点 → 已缓存摘要映射（nodeId → summary，线程安全） */
    private final Map<String, String> summaryCache = new ConcurrentHashMap<>();
    /** 节点 → 工具名映射（nodeId → toolName，线程安全） */
    private final Map<String, String> toolNameByNode = new ConcurrentHashMap<>();

    /** 会话隔离键 */
    private String sessionId;
    /** 对话 ID（空则回退 sessionId） */
    private String conversationId;
    /** 上次批量摘要时间，单位：毫秒 */
    private long lastSummarizeMs = 0;

    /**
     * 初始化，记录会话隔离键。
     *
     * @param sessionId     沙箱 / events 隔离键
     * @param conversationId 对话 ID（空则回退 sessionId）
     */
    public void init(String sessionId, String conversationId) {
        this.sessionId = sessionId;
        this.conversationId = StringUtils.defaultIfBlank(conversationId, sessionId);
        this.lastSummarizeMs = System.currentTimeMillis();
        log.info("[MemoryV2][OffloadManager] 初始化 sessionId={} conversationId={} batchSize={} idleMs={}",
                sessionId, this.conversationId,
                genieConfig.getMemoryOffloadBatchSize(), genieConfig.getMemoryOffloadIdleMs());
    }

    /**
     * 入队一个工具结果对（待批量摘要）。
     */
    public void addToolPair(ToolPair pair) {
        if (pair == null) {
            return;
        }
        pendingBuffer.add(pair);
    }

    /**
     * 按 nodeId 取已缓存摘要。
     *
     * @param nodeId 节点 ID，可为 null
     * @return 缓存摘要；未命中时返回空串
     */
    public String getSummary(String nodeId) {
        return summaryCache.getOrDefault(nodeId, "");
    }

    /**
     * 当前对话 ID。
     *
     * @return 对话 ID；未初始化前为 null
     */
    public String getConversationId() {
        return conversationId;
    }

    /**
     * 是否该触发批量摘要（达 batchSize 或超 idleMs 且有积压）。
     *
     * @return 需要触发时返回 true
     */
    public boolean shouldTriggerSummarization() {
        long now = System.currentTimeMillis();
        int batchSize = Math.max(1, genieConfig.getMemoryOffloadBatchSize());
        long idleMs = Math.max(1L, genieConfig.getMemoryOffloadIdleMs());
        boolean sizeTrigger = pendingBuffer.size() >= batchSize;
        boolean idleTrigger = (now - lastSummarizeMs) > idleMs && !pendingBuffer.isEmpty();
        return sizeTrigger || idleTrigger;
    }

    /**
     * 取出最多 max 个待摘要条目。
     *
     * @param max 最多取出的条数，大于 0
     * @return 取出的条目列表；队列为空时返回空列表
     */
    public List<ToolPair> takePending(int max) {
        List<ToolPair> batch = new ArrayList<>();
        int count = 0;
        while (count < max) {
            ToolPair pair = pendingBuffer.poll();
            if (pair == null) {
                break;
            }
            batch.add(pair);
            count++;
        }
        return batch;
    }

    /**
     * 写工具结果：L0 原文落盘 refs，L1 摘要行追加 offload jsonl。
     *
     * @param pair 工具调用对
     */
    public void writeToolResult(ToolPair pair) {
        if (pair == null || pair.getToolCallId() == null) {
            return;
        }
        try {
            toolNameByNode.put(pair.getNodeId(), StringUtils.defaultString(pair.getToolName()));
            String preview = truncate(pair.getResult(), 200);
            // ① L0 原文先落盘 refs（必须早于内部 LLM 摘要）
            String resultRef = offloadStorage.writeRefMd(sessionId, genieConfig.getMemoryOffloadAgentName(),
                    pair.getToolCallId(), OffloadStorage.refTimestamp(), pair.getResult());
            // ② L1 摘要行追加 offload-{sessionId}.jsonl（summary 先占位，LLM 摘要完成后回写）
            // v7 P2：node_id 初始为 null（L2 画布触发键），摘要回写按 tool_call_id 匹配
            OffloadEntry entry = OffloadEntry.builder()
                    .timestamp(pair.getTimestamp())
                    .nodeId(null)
                    .toolCall(buildToolCallDesc(pair))
                    .toolName(pair.getToolName())
                    .toolCallId(pair.getToolCallId())
                    .summary(preview)
                    .resultRef(resultRef)
                    .score(null)
                    .status(OffloadEntry.STATUS_PENDING)
                    .build();
            offloadStorage.appendOffloadEntries(sessionId, genieConfig.getMemoryOffloadAgentName(),
                    sessionId, List.of(entry));
            log.info("[MemoryV2][OffloadManager] writeToolResult sessionId={} tool={} nodeId={} ref={} resultLen={}",
                    sessionId, pair.getToolName(), pair.getNodeId(), resultRef,
                    pair.getResult() != null ? pair.getResult().length() : 0);
        } catch (Exception e) {
            log.warn("[MemoryV2][OffloadManager] writeToolResult 失败 nodeId={}: {}", pair.getNodeId(), e.getMessage());
        }
    }

    /**
     * 回写某 toolCallId 对应条目的 summary/score（L1 摘要完成后调用）。
     *
     * @param nodeId    节点 ID（可能为 null）
     * @param toolCallId 工具调用 ID
     * @param summary   摘要内容
     * @param score     相关度评分
     */
    public void updateSummary(String nodeId, String toolCallId, String summary, Integer score) {
        if (toolCallId == null || summary == null) {
            return;
        }
        if (nodeId != null) {
            summaryCache.put(nodeId, summary);
        }
        // jsonl 回写（经串行队列，与 append 同序）：
        // v7 P2 起 offload 条目 node_id=null（L2 触发键），摘要按 tool_call_id 匹配
        offloadStorage.updateSummaryByToolCallId(sessionId, genieConfig.getMemoryOffloadAgentName(),
                sessionId, toolCallId, summary, score);
    }

    /**
     * 触发批量摘要并检查 L2 画布触发。
     */
    public void flushPending() {
        if (!shouldTriggerSummarization()) {
            return;
        }
        int batchSize = Math.max(1, genieConfig.getMemoryOffloadBatchSize());
        List<ToolPair> batch = takePending(batchSize);
        if (batch.isEmpty()) {
            return;
        }
        lastSummarizeMs = System.currentTimeMillis();
        log.info("[MemoryV2][OffloadManager] 触发批量摘要 sessionId={} batchSize={} pendingLeft={}",
                sessionId, batch.size(), pendingBuffer.size());
        offloadSummarizer.summarizeBatch(sessionId, batch, this);
        // v7 P2：摘要完成后检查 L2 画布触发（node_id=null 累计或超时）
        try {
            canvasBuilder.maybeTrigger(sessionId, genieConfig.getMemoryOffloadAgentName());
        } catch (Exception e) {
            log.warn("[MemoryV2][OffloadManager] L2 触发检查失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    private String buildToolCallDesc(ToolPair pair) {
        StringBuilder sb = new StringBuilder(StringUtils.defaultString(pair.getToolName()));
        if (pair.getParams() != null && !pair.getParams().isEmpty()) {
            sb.append(": ").append(StringUtils.abbreviate(String.valueOf(pair.getParams()), 200));
        }
        return sb.toString();
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return "";
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen) + "...";
    }
}