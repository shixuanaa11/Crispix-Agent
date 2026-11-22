package com.jd.genie.agent.memory.core.store.model;

import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;

/**
 * L0 原始对话行数据类（对齐附录 A.4 l0_conversations 字段）。
 *
 * <p>从 {@link SqliteMemoryStore} 中抽出的独立数据类，供数据本体访问门面
 * {@link MemoryRecordStore}、检索门面 {@link MemoryVectorStore} 及文件存储
 * {@link MemoryFileStore} 共用，避免数据类型挂在具体实现（SQLite）名下。
 *
 * @author axuan
 * @since 1.0.0
 */
public record MemoryL0Conversation(
        String recordId,
        String sessionKey,
        String role,
        String messageText,
        String conversationId,
        long recordedAt) {
}