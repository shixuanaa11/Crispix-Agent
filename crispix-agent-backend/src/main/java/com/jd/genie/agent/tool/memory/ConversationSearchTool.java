package com.jd.genie.agent.tool.memory;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.core.recall.RetrievalBudgetGuard;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 对话搜索工具（conversation_search，对齐腾讯 tdai_conversation_search）。
 *
 * <p>搜索 L0 原始对话，适用于查找具体消息原文、时间线、上下文细节，
 * 也可用于补充或校验 {@code memory_search} 的结果。
 * 走 {@link MemoryRecordStore#searchL0}（sqlite FTS5 trigram / pgvector pg_trgm / 文件 BM25）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Data
public class ConversationSearchTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "conversation_search";
    }

    @Override
    public String getDescription() {
        return "搜索原始对话记录（L0），适用于查找具体消息原文、时间线、上下文细节，"
                + "也可用于核实某条记忆的原始来源。当需要精确原文或时间信息时主动调用。"
                + "返回角色、消息内容、时间与 session 标识。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> query = new HashMap<>();
        query.put("type", "string");
        query.put("description", "搜索关键词，如 'bcrypt'、'健身计划'、'banner_v1'");

        Map<String, Object> limit = new HashMap<>();
        limit.put("type", "integer");
        limit.put("description", "可选。返回结果数量，默认 5，范围 1-10");

        Map<String, Object> properties = new HashMap<>();
        properties.put("query", query);
        properties.put("limit", limit);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", List.of("query"));

        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            Optional<String> budgetBlock = budgetGuard().tryConsume(agentContext);
            if (budgetBlock.isPresent()) {
                return budgetBlock.get();
            }
            if (!(input instanceof Map)) {
                return "Error: invalid input for conversation_search";
            }
            Map<?, ?> params = (Map<?, ?>) input;
            String query = params.get("query") != null ? String.valueOf(params.get("query")).trim() : "";
            if (query.isEmpty()) {
                return "Error: query is required";
            }
            int topN = params.get("limit") != null
                    ? Math.max(1, Math.min(10, ((Number) params.get("limit")).intValue()))
                    : 5;

            String workspaceId = resolveWorkspaceId();
            if (workspaceId == null || workspaceId.isBlank()) {
                return "Error: workspace not available";
            }

            MemoryRecordStore recordStore = SpringContextHolder.getApplicationContext()
                    .getBean(MemoryRecordStore.class);
            List<MemoryL0Conversation> convs = recordStore.searchL0(workspaceId, query, topN);

            StringBuilder sb = new StringBuilder();
            sb.append("对话检索结果:\n\n");
            int count = 0;
            for (MemoryL0Conversation c : convs) {
                if (c.messageText() == null || c.messageText().isBlank()) {
                    continue;
                }
                count++;
                sb.append("- [").append(c.role() != null ? c.role() : "unknown").append("] ")
                        .append(truncate(c.messageText(), 200));
                if (c.sessionKey() != null && !c.sessionKey().isBlank()) {
                    sb.append(" (session: ").append(c.sessionKey()).append(")");
                }
                if (c.conversationId() != null && !c.conversationId().isBlank()) {
                    sb.append(" (conversation: ").append(c.conversationId()).append(")");
                }
                if (c.recordedAt() > 0) {
                    sb.append(" (时间: ").append(formatTime(c.recordedAt())).append(")");
                }
                sb.append("\n");
            }

            if (count == 0) {
                return "未找到与 '" + query + "' 相关的对话记录。";
            }
            log.info("{} conversation_search done, query={}, hits={}", getReqId(), query, count);
            return sb.toString().trim();
        } catch (Exception e) {
            log.error("{} conversation_search error", getReqId(), e);
            return "对话搜索执行异常: " + e.getMessage();
        }
    }

    private RetrievalBudgetGuard budgetGuard() {
        return SpringContextHolder.getApplicationContext().getBean(RetrievalBudgetGuard.class);
    }

    private String truncate(String text, int maxLen) {
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }

    private String formatTime(long epochMs) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date(epochMs));
    }

    private String resolveWorkspaceId() {
        if (agentContext == null) {
            return null;
        }
        String userId = agentContext.getUserId();
        if (userId != null && !userId.isBlank()) {
            return userId;
        }
        String sessionId = agentContext.getSessionId();
        if (sessionId != null && !sessionId.isBlank()) {
            return sessionId;
        }
        return agentContext.getConversationId();
    }

    private String getReqId() {
        return agentContext != null && agentContext.getRequestId() != null
                ? agentContext.getRequestId() : "n/a";
    }
}
