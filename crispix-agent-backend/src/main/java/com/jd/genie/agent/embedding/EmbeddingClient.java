package com.jd.genie.agent.embedding;

/**
 * 文本向量化客户端抽象（供记忆检索层注入）。
 *
 * @see Embedding OpenAI 兼容实现
 */
public interface EmbeddingClient {

    float[] embed(String text);

    float[][] embedBatch(String[] texts);

    int dimension();
}
