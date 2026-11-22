package com.jd.genie.agent.memory.vector.sparse;

import java.util.Map;

/**
 * 稀疏向量表示（Sparse-BM25 关键词权重）。
 *
 * <p>以「词项 -> 权重」的稀疏 Map 表达，与稠密向量（{@code float[]}）配套。
 * 词项由 {@link SparseBM25Encoder} 的中文分词产生（词项=中文分词 token，维度对齐查询/文档侧）。
 *
 * @author axuan
 * @since 1.0.0
 */
public record SparseVector(Map<String, Float> weights) {

    public static SparseVector empty() {
        return new SparseVector(Map.of());
    }

    public boolean isEmpty() {
        return weights == null || weights.isEmpty();
    }

    public int size() {
        return weights == null ? 0 : weights.size();
    }
}