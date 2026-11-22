package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 本地模式数据本体实现（provider=sqlite，默认/降级后端）。
 *
 * <p>委托 {@link SqliteMemoryStore} 的细粒度方法（{@code l1_records} / {@code l0_conversations}
 * 数据表 + FTS 索引同步）。本地模式下 SQLite 数据方法本身即数据本体 + 检索索引合一，
 * 与 {@link SqliteMemoryStore} 既作为 {@link MemoryVectorStore} 又作为数据本体的角色一致。
 *
 * <p>L0/L1 与 JSONL 双写（对齐腾讯：JSONL 为数据本体真源，DB 为检索引擎），
 * 保证本地/线上切换时数据本体一致。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "sqlite", matchIfMissing = true)
public class SqliteMemoryRecordStore implements MemoryRecordStore {

    private final SqliteMemoryStore sqliteMemoryStore;
    private final MemoryFileStore fileStore;

    @Override
    public String provider() {
        return "sqlite";
    }

    @Override
    public boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        sqliteMemoryStore.init(workspaceId);
        boolean ok = sqliteMemoryStore.upsertL0(workspaceId, l0);
        // 数据本体双写：本地模式也落 conversations JSONL（验收⑤），保证切换一致性
        fileStore.appendL0(workspaceId, l0);
        return ok;
    }

    @Override
    public List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.searchL0(workspaceId, query, topN);
    }

    @Override
    public int countL0(String workspaceId) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.countL0(workspaceId);
    }

    @Override
    public int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.countL0BySessionAndRole(workspaceId, sessionKey, role);
    }

    @Override
    public List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.listL0After(workspaceId, cursor, limit);
    }

    @Override
    public List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.listRecentL0(workspaceId, limit);
    }

    @Override
    public List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.findL0BySourceIds(workspaceId, sourceMessageIds);
    }

    @Override
    public String insertL1(String workspaceId, MemoryRecordEntry record) {
        sqliteMemoryStore.init(workspaceId);
        String id = sqliteMemoryStore.insertL1(workspaceId, record);
        if (id != null) {
            RecordStoreJsonlSync.mirrorInsert(fileStore, workspaceId, record);
        }
        return id;
    }

    @Override
    public boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                            List<String> sourceMessageIds) {
        sqliteMemoryStore.init(workspaceId);
        boolean ok = sqliteMemoryStore.updateL1(workspaceId, recordId, content, type, priority, sourceMessageIds);
        if (ok) {
            RecordStoreJsonlSync.mirrorUpsert(fileStore, workspaceId,
                    sqliteMemoryStore.findL1ById(workspaceId, recordId));
        }
        return ok;
    }

    @Override
    public boolean deleteL1(String workspaceId, String recordId) {
        sqliteMemoryStore.init(workspaceId);
        boolean ok = sqliteMemoryStore.deleteL1(workspaceId, recordId);
        if (ok) {
            RecordStoreJsonlSync.mirrorDelete(fileStore, workspaceId, recordId);
        }
        return ok;
    }

    @Override
    public boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                           String type, int priority, List<String> timestamps) {
        sqliteMemoryStore.init(workspaceId);
        boolean ok = sqliteMemoryStore.mergeL1(workspaceId, primaryId, mergedIds, content, type, priority, timestamps);
        if (ok) {
            RecordStoreJsonlSync.mirrorUpsert(fileStore, workspaceId,
                    sqliteMemoryStore.findL1ById(workspaceId, primaryId));
            if (mergedIds != null) {
                for (String id : mergedIds) {
                    if (id != null && !id.equals(primaryId)) {
                        RecordStoreJsonlSync.mirrorDelete(fileStore, workspaceId, id);
                    }
                }
            }
        }
        return ok;
    }

    @Override
    public List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.listByType(workspaceId, type, limit);
    }

    @Override
    public int countL1(String workspaceId) {
        sqliteMemoryStore.init(workspaceId);
        return sqliteMemoryStore.countL1(workspaceId);
    }
}