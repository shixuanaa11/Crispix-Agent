package com.jd.genie.agent.tool.memory;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.core.recall.RetrievalBudgetGuard;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 记忆搜索工具（memory_search，对齐腾讯 tdai_memory_search）。
 *
 * <p>搜索 L1 结构化记忆（偏好 / 事件 / 规则），供 LLM 在主动召回片段不足时按需检索。
 * 走 {@link MemoryVectorStore#search} 混合检索（sqlite FTS / pgvector dense+sparse+RRF / vikingdb 混合）。
 * {@code type}、{@code scene_name} 在 store 层 SQL 或向量 payload 过滤。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Data
public class MemorySearchTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "memory_search";
    }

    @Override
    public String getDescription() {
        return "搜索结构化长期记忆（L1），适用于回忆用户偏好、历史事件节点、规则约束等关键信息。"
                + "当 <relevant-memories> 注入的片段不足或需要更精确的关键词检索时主动调用。"
                + "可选 type（persona/episodic/instruction）与 scene_name 缩小范围。返回记忆内容、类型与来源消息 ID。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> query = new HashMap<>();
        query.put("type", "string");
        query.put("description", "搜索关键词，建议精炼，如 '健身计划'、'登录加密方式'");

        Map<String, Object> type = new HashMap<>();
        type.put("type", "string");
        type.put("description", "可选。记忆类型过滤：persona（用户画像）/ episodic（事件）/ instruction（指令规则）");

        Map<String, Object> sceneName = new HashMap<>();
        sceneName.put("type", "string");
        sceneName.put("description", "可选。场景名精确过滤，与 Scene Navigation 中的场景标题一致");

        Map<String, Object> limit = new HashMap<>();
        limit.put("type", "integer");
        limit.put("description", "可选。返回结果数量，默认 5，范围 1-10");

        Map<String, Object> properties = new HashMap<>();
        properties.put("query", query);
        properties.put("type", type);
        properties.put("scene_name", sceneName);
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
                return "Error: invalid input for memory_search";
            }
            Map<?, ?> params = (Map<?, ?>) input;
            String query = params.get("query") != null ? String.valueOf(params.get("query")).trim() : "";
            if (query.isEmpty()) {
                return "Error: query is required";
            }

            String typeFilter = params.get("type") != null ? String.valueOf(params.get("type")).trim() : null;
            String sceneFilter = params.get("scene_name") != null
                    ? String.valueOf(params.get("scene_name")).trim() : null;
            int topN = params.get("limit") != null
                    ? Math.max(1, Math.min(10, ((Number) params.get("limit")).intValue()))
                    : 5;

            String workspaceId = resolveWorkspaceId();
            if (workspaceId == null || workspaceId.isBlank()) {
                return "Error: workspace not available";
            }

            MemorySearchFilter filter = MemorySearchFilter.of(typeFilter, sceneFilter);
            MemoryVectorStore vectorStore = SpringContextHolder.getApplicationContext()
                    .getBean(MemoryVectorStore.class);
            List<MemoryHit> hits = vectorStore.search(workspaceId, query, topN, filter);

            StringBuilder sb = new StringBuilder();
            sb.append("记忆检索结果:\n\n");
            int count = 0;
            for (MemoryHit hit : hits) {
                if (hit.content() == null || hit.content().isBlank()) {
                    continue;
                }
                count++;
                sb.append("- [").append(hit.type() != null ? hit.type() : "unknown").append("] ")
                        .append(hit.content());
                if (hit.sceneName() != null && !hit.sceneName().isBlank()) {
                    sb.append(" (场景: ").append(hit.sceneName()).append(")");
                }
                if (hit.sourceMessageIds() != null && !hit.sourceMessageIds().isEmpty()) {
                    sb.append(" (引源: ").append(String.join(", ", hit.sourceMessageIds())).append(")");
                }
                sb.append("\n");
            }

            if (count == 0) {
                return "未找到与 '" + query + "' 相关的记忆。";
            }
            log.info("{} memory_search done, query={}, hits={}", getReqId(), query, count);
            return sb.toString().trim();
        } catch (Exception e) {
            log.error("{} memory_search error", getReqId(), e);
            return "记忆搜索执行异常: " + e.getMessage();
        }
    }

    private RetrievalBudgetGuard budgetGuard() {
        return SpringContextHolder.getApplicationContext().getBean(RetrievalBudgetGuard.class);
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
