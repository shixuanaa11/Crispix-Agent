package com.jd.genie.agent.context;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.SpringContextHolder;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 按需读取已外置工具产物（Artifact）的工具。
 *
 * <p>配合 {@link ArtifactOffloader} 实现 Just-in-Time 上下文加载：
 * 大体积工具输出先落盘，上下文只保留轻量指针，模型仅在需要细节时调用本工具分段读取。
 */
@Slf4j
@Data
public class ReadArtifactTool implements BaseTool {

    private AgentContext agentContext;

    @Override
    public String getName() {
        return "read_artifact";
    }

    @Override
    public String getDescription() {
        return "按需分段读取已外置存储的大体积工具输出（Artifact）。当上下文中出现 [Artifact Offloaded | id=...] 指针且需要查看精确细节时调用。";
    }

    @Override
    public String getDisplayName() {
        return "读取外置产物";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> artifactIdParam = new HashMap<>();
        artifactIdParam.put("type", "string");
        artifactIdParam.put("description", "外置产物的 artifact_id，例如 art_web_search_1a2b3c4d");

        Map<String, Object> offsetParam = new HashMap<>();
        offsetParam.put("type", "integer");
        offsetParam.put("description", "起始字符偏移量，默认 0");

        Map<String, Object> limitParam = new HashMap<>();
        limitParam.put("type", "integer");
        limitParam.put("description", "本次读取的最大字符数，默认 3000，上限 8000");

        Map<String, Object> properties = new HashMap<>();
        properties.put("artifact_id", artifactIdParam);
        properties.put("offset", offsetParam);
        properties.put("limit", limitParam);

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        parameters.put("properties", properties);
        parameters.put("required", List.of("artifact_id"));
        return parameters;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Object execute(Object input) {
        if (!(input instanceof Map<?, ?> rawMap)) {
            return "Error: invalid arguments for read_artifact";
        }
        Map<String, Object> params = (Map<String, Object>) rawMap;
        String artifactId = params.get("artifact_id") != null ? params.get("artifact_id").toString() : "";
        int offset = parseInt(params.get("offset"), 0);
        int limit = parseInt(params.get("limit"), 3000);

        String conversationId = resolveConversationId();
        ArtifactOffloader offloader = SpringContextHolder.getApplicationContext().getBean(ArtifactOffloader.class);
        return offloader.readArtifact(conversationId, artifactId, offset, limit);
    }

    private String resolveConversationId() {
        if (agentContext == null) {
            return "default";
        }
        return StringUtils.defaultIfBlank(agentContext.getConversationId(), agentContext.getSessionId());
    }

    private int parseInt(Object value, int defaultVal) {
        if (value == null) {
            return defaultVal;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }
}
