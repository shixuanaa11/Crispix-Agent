package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.PgVectorMemoryStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 自托管 pgvector 模式数据本体实现（provider=pgvector）。
 *
 * <p>委托 {@link PgVectorMemoryStore} 的细粒度方法（{@code l1_records} / {@code l0_conversations}
 * 数据表 + dense/sparse 向量列）。与 {@link SqliteMemoryStore} 同构，pgvector 单库内数据体与
 * 检索索引同写（免双写），本类补充 L0/L1 的 JSONL 一致性镜像（对齐腾讯 memory.db + JSONL 双写）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "pgvector", matchIfMissing = false)
public class PgVectorMemoryRecordStore implements MemoryRecordStore {

    private final PgVectorMemoryStore pgVectorMemoryStore;
    private final MemoryFileStore fileStore;

    @Override
    public String provider() {
        return "pgvector";
    }

    @Override
    public boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        boolean ok = pgVectorMemoryStore.upsertL0(workspaceId, l0);
        // 数据本体镜像：pgvector 模式也落 conversations JSONL（对齐 sqlite 验收⑤）
        fileStore.appendL0(workspaceId, l0);
        return ok;
    }

    @Override
    public List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        return pgVectorMemoryStore.searchL0(workspaceId, query, topN);
    }

    @Override
    public int countL0(String workspaceId) {
        return pgVectorMemoryStore.countL0(workspaceId);
    }

    @Override
    public int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        return pgVectorMemoryStore.countL0BySessionAndRole(workspaceId, sessionKey, role);
    }

    @Override
    public List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        return pgVectorMemoryStore.listL0After(workspaceId, cursor, limit);
    }

    @Override
    public List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        return pgVectorMemoryStore.listRecentL0(workspaceId, limit);
    }

    @Override
    public List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        return pgVectorMemoryStore.findL0BySourceIds(workspaceId, sourceMessageIds);
    }

    @Override
    public String insertL1(String workspaceId, MemoryRecordEntry record) {
        String id = pgVectorMemoryStore.insertL1(workspaceId, record);
        if (id != null) {
            RecordStoreJsonlSync.mirrorInsert(fileStore, workspaceId, record);
        }
        return id;
    }

    @Override
    public boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                            List<String> sourceMessageIds) {
        boolean ok = pgVectorMemoryStore.updateL1(workspaceId, recordId, content, type, priority, sourceMessageIds);
        if (ok) {
            RecordStoreJsonlSync.mirrorUpsert(fileStore, workspaceId,
                    pgVectorMemoryStore.findL1ById(workspaceId, recordId));
        }
        return ok;
    }

    @Override
    public boolean deleteL1(String workspaceId, String recordId) {
        boolean ok = pgVectorMemoryStore.deleteL1(workspaceId, recordId);
        if (ok) {
            RecordStoreJsonlSync.mirrorDelete(fileStore, workspaceId, recordId);
        }
        return ok;
    }

    @Override
    public boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                           String type, int priority, List<String> timestamps) {
        boolean ok = pgVectorMemoryStore.mergeL1(workspaceId, primaryId, mergedIds, content, type, priority, timestamps);
        if (ok) {
            RecordStoreJsonlSync.mirrorUpsert(fileStore, workspaceId,
                    pgVectorMemoryStore.findL1ById(workspaceId, primaryId));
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
        return pgVectorMemoryStore.listByType(workspaceId, type, limit);
    }

    @Override
    public int countL1(String workspaceId) {
        return pgVectorMemoryStore.countL1(workspaceId);
    }
}