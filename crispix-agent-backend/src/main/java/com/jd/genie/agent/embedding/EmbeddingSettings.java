package com.jd.genie.agent.embedding;

import com.alibaba.fastjson.annotation.JSONField;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * Embedding 模型配置（对齐 {@link com.jd.genie.agent.llm.LLMSettings} 字段风格）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EmbeddingSettings {

    /** 模型名 / 方舟 Endpoint ID / DashScope model id */
    private String model;

    /** API 密钥（yml JSON 字段名 apikey，对齐 llm.settings） */
    @JSONField(name = "apikey")
    private String apiKey;

    /** API 基础 URL，如 https://ark.cn-beijing.volces.com/api/v3 */
    private String baseUrl;

    /** OpenAI 兼容 embeddings 路径，默认 /embeddings */
    private String interfaceUrl;

    /** 向量维度，须与 pgvector vector(N) 一致 */
    private int dimension;

    /** HTTP 读超时（秒） */
    private int timeoutSeconds;

    /** 额外请求参数（如 encoding_format） */
    private Map<String, Object> extParams;
}
