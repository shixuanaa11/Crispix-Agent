package com.jd.genie.agent.memory.core.store.model;

import java.util.List;

/**
 * 召回命中的记忆（MemoryVectorStore 检索结果）。
 *
 * <p>与 {@link MemoryRecordEntry} 对齐，供 AutoRecall 等消费方组装
 * {@code <recalled_memory>} 块。score 供阈值过滤 / 排序使用（本地 FTS 用 bm25 值，
 * 线上用混合检索相似度）。
 *
 * @author axuan
 * @since 1.0.0
 */
public record MemoryHit(
        String recordId,
        String content,
        String type,
        int priority,
        String sceneName,
        List<String> sourceMessageIds,
        double score) {
}