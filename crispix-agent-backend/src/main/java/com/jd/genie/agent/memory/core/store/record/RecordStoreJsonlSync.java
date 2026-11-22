package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;

/**
 * 结构化库模式（sqlite / pgvector）下 L1 的 JSONL 镜像同步（对齐腾讯 memory.db + records JSONL 双写）。
 *
 * <p>JSONL 为数据本体真源，DB 为检索引擎；写路径先落库再镜像 JSONL，便于 grep/备份/切换重建。
 */
final class RecordStoreJsonlSync {

    private RecordStoreJsonlSync() {
    }

    static void mirrorInsert(MemoryFileStore fileStore, String workspaceId, MemoryRecordEntry record) {
        if (record != null) {
            fileStore.appendL1(workspaceId, record);
        }
    }

    /** 按 DB 最新快照 upsert JSONL（insert 后或 update/merge 后调用）。 */
    static void mirrorUpsert(MemoryFileStore fileStore, String workspaceId, MemoryRecordEntry record) {
        if (record == null || record.recordId() == null) {
            return;
        }
        if (fileStore.findL1ById(workspaceId, record.recordId()) == null) {
            fileStore.appendL1(workspaceId, record);
        } else {
            fileStore.rewriteL1(workspaceId, record.recordId(), record);
        }
    }

    static void mirrorDelete(MemoryFileStore fileStore, String workspaceId, String recordId) {
        if (recordId != null) {
            fileStore.rewriteL1(workspaceId, recordId, null);
        }
    }
}
