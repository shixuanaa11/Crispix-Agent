package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.enums.vectorStore;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 记忆数据本体访问分配器（根据 yml {@code memory.vector.provider} 选路到具体 {@link MemoryRecordStore}）。
 *
 * <p>作为唯一的 {@link MemoryRecordStore} Bean（{@code @Primary}），
 * 上层 {@code SpringContextHolder.getBean(MemoryRecordStore.class)} 与依赖注入无感。
 * 选路规则与检索层 {@code VectorStoreDispatcher} 对齐：
 * <ul>
 *   <li>{@code sqlite} → {@link SqliteMemoryRecordStore}（委托 SQLite 数据表 + FTS）；</li>
 *   <li>{@code pgvector} → {@link PgVectorMemoryRecordStore}（委托 PgVector 数据表 + 向量列，单库免双写）；</li>
 *   <li>{@code vikingdb} → {@link FileMemoryRecordStore}
 *       （文件 JSONL 作为线上模式数据本体唯一真源）。</li>
 * </ul>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@Primary
public class MemoryRecordStoreDispatcher implements MemoryRecordStore {

    private final GenieConfig genieConfig;
    private final ObjectProvider<SqliteMemoryRecordStore> sqliteProvider;
    private final ObjectProvider<FileMemoryRecordStore> fileProvider;
    private final ObjectProvider<PgVectorMemoryRecordStore> pgVectorProvider;

    public MemoryRecordStoreDispatcher(GenieConfig genieConfig,
                                       ObjectProvider<SqliteMemoryRecordStore> sqliteProvider,
                                       ObjectProvider<FileMemoryRecordStore> fileProvider,
                                       ObjectProvider<PgVectorMemoryRecordStore> pgVectorProvider) {
        this.genieConfig = genieConfig;
        this.sqliteProvider = sqliteProvider;
        this.fileProvider = fileProvider;
        this.pgVectorProvider = pgVectorProvider;
    }

    /** 当前 provider 对应的实际数据本体实现。 */
    private MemoryRecordStore delegate() {
        vectorStore store = vectorStore.fromValue(provider());
        if (store == null) {
            log.warn("[MemoryRecordStoreDispatcher] 未知 provider={}，回退 sqlite", provider());
            return sqliteProvider.getIfAvailable();
        }
        switch (store) {
            case SQLITE:
                return sqliteProvider.getIfAvailable();
            case PGVECTOR:
                return pgVectorProvider.getIfAvailable();
            case VIKINGDB:
                return fileProvider.getIfAvailable();
            default:
                return sqliteProvider.getIfAvailable();
        }
    }

    @Override
    public String provider() {
        return genieConfig.getMemoryVectorProvider();
    }

    @Override
    public boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        MemoryRecordStore delegate = delegate();
        return delegate != null && delegate.upsertL0(workspaceId, l0);
    }

    @Override
    public List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.searchL0(workspaceId, query, topN) : List.of();
    }

    @Override
    public int countL0(String workspaceId) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.countL0(workspaceId) : 0;
    }

    @Override
    public int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.countL0BySessionAndRole(workspaceId, sessionKey, role) : 0;
    }

    @Override
    public List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.listL0After(workspaceId, cursor, limit) : List.of();
    }

    @Override
    public List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.listRecentL0(workspaceId, limit) : List.of();
    }

    @Override
    public List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.findL0BySourceIds(workspaceId, sourceMessageIds) : List.of();
    }

    @Override
    public String insertL1(String workspaceId, MemoryRecordEntry record) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.insertL1(workspaceId, record) : null;
    }

    @Override
    public boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                            List<String> sourceMessageIds) {
        MemoryRecordStore delegate = delegate();
        return delegate != null && delegate.updateL1(workspaceId, recordId, content, type, priority, sourceMessageIds);
    }

    @Override
    public boolean deleteL1(String workspaceId, String recordId) {
        MemoryRecordStore delegate = delegate();
        return delegate != null && delegate.deleteL1(workspaceId, recordId);
    }

    @Override
    public boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                           String type, int priority, List<String> timestamps) {
        MemoryRecordStore delegate = delegate();
        return delegate != null && delegate.mergeL1(workspaceId, primaryId, mergedIds, content, type, priority, timestamps);
    }

    @Override
    public List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.listByType(workspaceId, type, limit) : List.of();
    }

    @Override
    public int countL1(String workspaceId) {
        MemoryRecordStore delegate = delegate();
        return delegate != null ? delegate.countL1(workspaceId) : 0;
    }
}