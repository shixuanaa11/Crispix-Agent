package com.jd.genie.agent.memory.core.store.retrieve;

import com.jd.genie.agent.enums.vectorStore;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 向量存储分配器（根据 yml {@code memory.vector.provider} 选路到对应 {@link MemoryVectorStore} 实现）。
 *
 * <p>取代「各 store 各自 {@code @ConditionalOnProperty} 互斥装配」的散落判断，集中到一处
 * if-else：yml 配置 {@code sqlite} → {@link SqliteMemoryStore}，{@code vikingdb} →
 * {@link VikingDbMemoryStore}，{@code pgvector} → {@link PgVectorMemoryStore}。
 *
 * <p>作为唯一的 {@link MemoryVectorStore} Bean（{@code @Primary}），
 * 上层 {@code SpringContextHolder.getBean(MemoryVectorStore.class)} 与依赖注入无感。
 * 各具体 store 仍保留条件装配，仅装配当前 provider 对应的那个；分配器用
 * {@link ObjectProvider} 获取已装配实现，未装配的返回 null，按 provider 委托。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@Primary
public class VectorStoreDispatcher implements MemoryVectorStore {

    private final GenieConfig genieConfig;
    private final ObjectProvider<SqliteMemoryStore> sqliteProvider;
    private final ObjectProvider<VikingDbMemoryStore> vikingProvider;
    private final ObjectProvider<PgVectorMemoryStore> pgVectorProvider;

    public VectorStoreDispatcher(GenieConfig genieConfig,
                                 ObjectProvider<SqliteMemoryStore> sqliteProvider,
                                 ObjectProvider<VikingDbMemoryStore> vikingProvider,
                                 ObjectProvider<PgVectorMemoryStore> pgVectorProvider) {
        this.genieConfig = genieConfig;
        this.sqliteProvider = sqliteProvider;
        this.vikingProvider = vikingProvider;
        this.pgVectorProvider = pgVectorProvider;
    }

    /** 当前 provider 对应的实际检索实现。 */
    MemoryVectorStore delegate() {
        vectorStore store = vectorStore.fromValue(provider());
        if (store == null) {
            log.warn("[VectorStoreDispatcher] 未知 provider={}，回退 sqlite", provider());
            return sqliteProvider.getIfAvailable();
        }
        switch (store) {
            case SQLITE:
                return sqliteProvider.getIfAvailable();
            case VIKINGDB:
                return vikingProvider.getIfAvailable();
            case PGVECTOR:
                return pgVectorProvider.getIfAvailable();
            default:
                return sqliteProvider.getIfAvailable();
        }
    }

    @Override
    public String provider() {
        return genieConfig.getMemoryVectorProvider();
    }

    @Override
    public String upsert(String workspaceId, String memoryType, String content, Map<String, Object> meta) {
        MemoryVectorStore delegate = delegate();
        return delegate != null ? delegate.upsert(workspaceId, memoryType, content, meta) : null;
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit) {
        MemoryVectorStore delegate = delegate();
        return delegate != null ? delegate.search(workspaceId, query, limit) : List.of();
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit, MemorySearchFilter filter) {
        MemoryVectorStore delegate = delegate();
        return delegate != null ? delegate.search(workspaceId, query, limit, filter) : List.of();
    }

    @Override
    public List<MemoryHit> searchKeyword(String workspaceId, String query, int limit) {
        MemoryVectorStore delegate = delegate();
        return delegate != null ? delegate.searchKeyword(workspaceId, query, limit) : List.of();
    }

    @Override
    public void deleteByWorkspace(String workspaceId, String memoryType) {
        MemoryVectorStore delegate = delegate();
        if (delegate != null) {
            delegate.deleteByWorkspace(workspaceId, memoryType);
        }
    }

    @Override
    public void closeWorkspace(String workspaceId) {
        MemoryVectorStore delegate = delegate();
        if (delegate != null) {
            delegate.closeWorkspace(workspaceId);
        }
    }
}