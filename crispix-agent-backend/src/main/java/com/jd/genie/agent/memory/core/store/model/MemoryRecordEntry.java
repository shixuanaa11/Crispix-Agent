package com.jd.genie.agent.memory.core.store.model;

import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;

import java.util.List;

/**
 * L1 核心记忆数据类（对齐附录 A.4 l1_records 字段）。
 *
 * <p>从 {@link SqliteMemoryStore} 中抽出的独立数据类，供数据本体访问门面
 * {@link MemoryRecordStore}、检索门面 {@link MemoryVectorStore} 及文件存储
 * {@link MemoryFileStore} 共用，避免数据类型挂在具体实现（SQLite）名下。
 *
 * @author axuan
 * @since 1.0.0
 */
public record MemoryRecordEntry(
        String recordId,
        String content,
        String type,
        int priority,
        String sceneName,
        String conversationId,
        List<String> sourceMessageIds,
        List<String> timestamps,
        long createdAt,
        long updatedAt) {

    public static final String TYPE_PERSONA = "persona";
    public static final String TYPE_EPISODIC = "episodic";
    public static final String TYPE_INSTRUCTION = "instruction";
}