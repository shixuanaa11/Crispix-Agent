package com.jd.genie.agent.memory.core.store.retrieve;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.agent.embedding.EmbeddingClient;
import com.jd.genie.agent.memory.vector.sparse.SparseBM25Encoder;
import com.jd.genie.agent.memory.vector.sparse.SparseVector;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.manager.vector.VikingDbManager;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 线上记忆检索层：火山引擎 VikingDB 向量库实现。
 *
 * <p>承接 {@link MemoryVectorStore} 的「检索层」职责，与 {@link SqliteMemoryStore} 互斥装配
 * （{@code memory.vector.provider=vikingdb} 时启用）。数据本体（L1 记录）仍以文件
 * JSONL 为唯一真源（TDD §0），本类只维护「可随时重建的检索索引」：
 * <ul>
 *   <li><b>upsert</b>：对 content 做 dense 向量化（{@link EmbeddingClient}）+ sparse 编码
 *       （{@link SparseBM25Encoder}），连同标量字段写入 VikingDB collection；</li>
 *   <li><b>search</b>：query 同样向量化 + sparse 编码后，走稠密+稀疏混合检索
 *       （同时携带 denseVector + sparseVector），并叠加 workspace_id 标量过滤保证会话隔离；</li>
 *   <li><b>searchKeyword</b>：纯关键词路（仅带 sparseVector）。</li>
 * </ul>
 *
 * <p>连接与网络调用统一委托 {@link VikingDbManager}（对齐 {@code CosManager} 范式），
 * 本类仅保留记忆侧的向量化与字段编排职责。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "vikingdb", matchIfMissing = false)
public class VikingDbMemoryStore implements MemoryVectorStore {

    /** 字段名常量（与 VikingDB collection schema 对齐）。 */
    public static final class Field {
        public static final String RECORD_ID = "record_id";
        public static final String WORKSPACE_ID = "workspace_id";
        public static final String CONTENT = "content";
        public static final String TYPE = "type";
        public static final String PRIORITY = "priority";
        public static final String SCENE_NAME = "scene_name";
        public static final String SOURCE_MESSAGE_IDS = "source_message_ids";
        public static final String DENSE_VECTOR = "dense_vector";
        public static final String SPARSE_VECTOR = "sparse_vector";
    }

    private static final int DEFAULT_LIMIT = 8;

    private final GenieConfig genieConfig;
    private final EmbeddingClient embeddingClient;
    private final SparseBM25Encoder sparseBM25Encoder;
    private final VikingDbManager vikingDbManager;

    public VikingDbMemoryStore(GenieConfig genieConfig,
                               EmbeddingClient embeddingClient,
                               SparseBM25Encoder sparseBM25Encoder,
                               VikingDbManager vikingDbManager) {
        this.genieConfig = genieConfig;
        this.embeddingClient = embeddingClient;
        this.sparseBM25Encoder = sparseBM25Encoder;
        this.vikingDbManager = vikingDbManager;
    }

    @Override
    public String provider() {
        return genieConfig.getMemoryVectorProvider();
    }

    @Override
    public String upsert(String workspaceId, String memoryType, String content, Map<String, Object> meta) {
        if (workspaceId == null || memoryType == null || content == null) {
            return null;
        }
        String recordId = meta != null && meta.get("recordId") != null
                ? String.valueOf(meta.get("recordId"))
                : "l1_" + UUID.randomUUID().toString().replace("-", "");
        int priority = meta != null && meta.get("priority") != null
                ? ((Number) meta.get("priority")).intValue() : 0;
        String sceneName = meta != null && meta.get("sceneName") != null
                ? strOrNull(meta.get("sceneName")) : null;
        List<String> sourceMessageIds = meta != null && meta.get("sourceMessageIds") != null
                ? listOrNull(meta.get("sourceMessageIds")) : List.of();

        float[] dense = embeddingClient.embed(content);
        SparseVector sparse = sparseBM25Encoder.enabled() ? sparseBM25Encoder.encode(content) : SparseVector.empty();

        Map<String, Object> row = new HashMap<>();
        row.put(Field.RECORD_ID, recordId);
        row.put(Field.WORKSPACE_ID, workspaceId);
        row.put(Field.CONTENT, content);
        row.put(Field.TYPE, memoryType);
        row.put(Field.PRIORITY, priority);
        if (sceneName != null) {
            row.put(Field.SCENE_NAME, sceneName);
        }
        row.put(Field.SOURCE_MESSAGE_IDS, JSON.toJSONString(sourceMessageIds));
        if (dense.length > 0) {
            row.put(Field.DENSE_VECTOR, toFloatList(dense));
        }
        if (!sparse.isEmpty()) {
            row.put(Field.SPARSE_VECTOR, sparse.weights());
        }

        boolean ok = vikingDbManager.upsertData(collection(), row);
        return ok ? recordId : null;
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit) {
        return doSearch(workspaceId, query, limit, true, MemorySearchFilter.empty());
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit, MemorySearchFilter filter) {
        return doSearch(workspaceId, query, limit, true, filter != null ? filter : MemorySearchFilter.empty());
    }

    @Override
    public List<MemoryHit> searchKeyword(String workspaceId, String query, int limit) {
        // 关键词单路：仅 sparse 关键词命中（与混合检索区分，供降级/回退）
        return doSearch(workspaceId, query, limit, false, MemorySearchFilter.empty());
    }

    private List<MemoryHit> doSearch(String workspaceId, String query, int limit, boolean withDense,
                                     MemorySearchFilter filter) {
        if (workspaceId == null || StringUtils.isBlank(query)) {
            return List.of();
        }
        int n = limit > 0 ? limit : DEFAULT_LIMIT;

        List<Float> queryDense = null;
        if (withDense) {
            float[] dense = embeddingClient.embed(query);
            if (dense.length > 0) {
                queryDense = toFloatList(dense);
            }
        }
        Map<String, Float> querySparse = null;
        if (sparseBM25Encoder.enabled()) {
            SparseVector qs = sparseBM25Encoder.encode(query);
            if (!qs.isEmpty()) {
                querySparse = toSparseMap(qs);
            }
        }

        if (withDense) {
            return vikingDbManager.searchHybrid(collection(), workspaceId, n, queryDense, querySparse, filter);
        }
        return vikingDbManager.searchSparseOnly(collection(), workspaceId, n, querySparse, filter);
    }

    @Override
    public void deleteByWorkspace(String workspaceId, String memoryType) {
        if (workspaceId == null) {
            return;
        }
        vikingDbManager.deleteByWorkspace(collection(), workspaceId, memoryType);
    }

    @Override
    public void closeWorkspace(String workspaceId) {
        // 线上向量库无连接需显式关闭；留空（对标 P6 Reclaimer 生命周期钩子）
    }

    // ─────────────────────────── 工具方法 ───────────────────────────

    private String collection() {
        return vikingDbManager.collectionName();
    }

    private Map<String, Float> toSparseMap(SparseVector v) {
        Map<String, Float> m = new HashMap<>();
        if (v.weights() != null) {
            m.putAll(v.weights());
        }
        return m;
    }

    private List<Float> toFloatList(float[] arr) {
        List<Float> list = new ArrayList<>(arr.length);
        for (float x : arr) {
            list.add(x);
        }
        return list;
    }

    private String strOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    @SuppressWarnings("unchecked")
    private List<String> listOrNull(Object o) {
        if (o == null) {
            return List.of();
        }
        if (o instanceof List<?> list) {
            return list.stream().map(String::valueOf).collect(Collectors.toList());
        }
        return List.of(String.valueOf(o));
    }
}