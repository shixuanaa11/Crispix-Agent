package com.jd.genie.agent.memory.embedding;

import com.jd.genie.agent.embedding.Embedding;
import com.jd.genie.agent.embedding.EmbeddingClient;
import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 记忆模块统一 Embedding 客户端（对齐 {@link com.jd.genie.agent.memory.llm.MemoryLlmClient}）。
 */
@Component
@RequiredArgsConstructor
public class MemoryEmbeddingClient implements EmbeddingClient {

    private static final String DEFAULT_MODEL_KEY = "doubao-embedding";

    private final GenieConfig genieConfig;

    private volatile Embedding delegate;

    /**
     * 按配置创建 {@link Embedding} 实例。
     */
    public Embedding create() {
        return new Embedding(resolveModelKey());
    }

    @Override
    public float[] embed(String text) {
        return embedding().embed(text);
    }

    @Override
    public float[][] embedBatch(String[] texts) {
        return embedding().embedBatch(texts);
    }

    @Override
    public int dimension() {
        return embedding().dimension();
    }

    private Embedding embedding() {
        Embedding local = delegate;
        if (local == null) {
            synchronized (this) {
                if (delegate == null) {
                    delegate = create();
                }
                local = delegate;
            }
        }
        return local;
    }

    /**
     * 解析 embedding.settings 的 key。
     *
     * <p>优先级：{@code memory.vector.embedding.model} → {@code doubao-embedding}
     */
    public String resolveModelKey() {
        String model = genieConfig.getMemoryVectorEmbeddingModel();
        if (StringUtils.isNotBlank(model)) {
            return model.trim();
        }
        return DEFAULT_MODEL_KEY;
    }
}
