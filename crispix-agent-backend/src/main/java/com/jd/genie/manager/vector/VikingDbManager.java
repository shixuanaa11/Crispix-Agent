package com.jd.genie.manager.vector;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.config.VikingDbClientConfig;
import com.jd.genie.manager.CosManager;
import com.volcengine.vikingdb.runtime.vector.model.request.DeleteDataRequest;
import com.volcengine.vikingdb.runtime.vector.model.request.SearchByVectorRequest;
import com.volcengine.vikingdb.runtime.vector.model.request.UpsertDataRequest;
import com.volcengine.vikingdb.runtime.vector.model.response.DataApiResponse;
import com.volcengine.vikingdb.runtime.vector.model.response.SearchItem;
import com.volcengine.vikingdb.runtime.vector.model.response.SearchResult;
import com.volcengine.vikingdb.runtime.vector.service.VectorService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 火山引擎 VikingDB 数据面通用方法类（对齐 {@link CosManager} 范式）。
 *
 * <p>封装数据面 {@link VectorService} 的 upsert / search / deleteByWorkspace 等操作，
 * 剥离连接细节（由 {@link VikingDbClientConfig} 提供），供记忆检索层 {@code VikingDbMemoryStore} 复用。
 *
 * @author axuan
 * @since 1.0.0
 */
@Component
@Slf4j
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "vikingdb", matchIfMissing = false)
public class VikingDbManager implements VectorSearchManager {

    /** 单批删除上限。 */
    public static final int DELETE_BATCH = 500;

    @Resource
    private VikingDbClientConfig vikingDbClientConfig;

    @Resource
    private VectorService vectorService;

    /**
     * 写入（新增/更新）一条数据到数据集。
     *
     * @param collectionName 数据集名
     * @param row            数据行（含主键与标量字段、dense/sparse 向量）
     * @return 成功返回 {@code true}
     */
    @Override
    public boolean upsertData(String collectionName, Map<String, Object> row) {
        if (collectionName == null || row == null || row.isEmpty()) {
            return false;
        }
        try {
            UpsertDataRequest request = UpsertDataRequest.builder()
                    .collectionName(collectionName)
                    .data(List.of(row))
                    .build();
            vectorService.upsertData(request);
            return true;
        } catch (Exception e) {
            log.warn("[VikingDbManager] upsertData 失败 collection={}: {}", collectionName, e.getMessage());
            return false;
        }
    }

    /**
     * 语义单路检索（仅稠密向量）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键（userId；匿名回退 sessionId）
     * @param size           返回条数
     * @param denseVector    稠密向量（非空）
     * @return 命中记忆（按相关度降序），失败返回空列表
     */
    public List<MemoryHit> searchDenseOnly(String collectionName, String workspaceId, int size,
                                           List<Float> denseVector) {
        return searchVectors(collectionName, workspaceId, size, denseVector, null, MemorySearchFilter.empty());
    }

    /**
     * 关键词单路检索（仅稀疏 BM25 向量）。
     *
     * <p>对应 L1 关键词回退/降级路（{@code MemoryVectorStore#searchKeyword}）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键（userId；匿名回退 sessionId）
     * @param size           返回条数
     * @param sparseVector   稀疏向量（非空）
     * @return 命中记忆（按相关度降序），失败返回空列表
     */
    @Override
    public List<MemoryHit> searchSparseOnly(String collectionName, String workspaceId, int size,
                                            Map<String, Float> sparseVector) {
        return searchSparseOnly(collectionName, workspaceId, size, sparseVector, MemorySearchFilter.empty());
    }

    public List<MemoryHit> searchSparseOnly(String collectionName, String workspaceId, int size,
                                            Map<String, Float> sparseVector, MemorySearchFilter filter) {
        return searchVectors(collectionName, workspaceId, size, null, sparseVector, filter);
    }

    /**
     * 语义 + 关键词混合检索（稠密 + 稀疏并行）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键（userId；匿名回退 sessionId）
     * @param size           返回条数
     * @param denseVector    稠密向量（语义路）
     * @param sparseVector   稀疏向量（关键词路）
     * @return 命中记忆（按相关度降序），失败返回空列表
     */
    @Override
    public List<MemoryHit> searchHybrid(String collectionName, String workspaceId, int size,
                                        List<Float> denseVector, Map<String, Float> sparseVector) {
        return searchHybrid(collectionName, workspaceId, size, denseVector, sparseVector, MemorySearchFilter.empty());
    }

    public List<MemoryHit> searchHybrid(String collectionName, String workspaceId, int size,
                                        List<Float> denseVector, Map<String, Float> sparseVector,
                                        MemorySearchFilter filter) {
        return searchVectors(collectionName, workspaceId, size, denseVector, sparseVector, filter);
    }

    /**
     * 向量检索公共实现（dense/sparse 任意组合，至少一个非空）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键
     * @param size           返回条数
     * @param denseVector    可选稠密向量
     * @param sparseVector   可选稀疏向量
     * @param filter         type / scene_name 过滤
     * @return 命中记忆
     */
    private List<MemoryHit> searchVectors(String collectionName, String workspaceId, int size,
                                          List<Float> denseVector, Map<String, Float> sparseVector,
                                          MemorySearchFilter filter) {
        if (collectionName == null || StringUtils.isBlank(workspaceId)) {
            return List.of();
        }
        MemorySearchFilter f = filter != null ? filter : MemorySearchFilter.empty();
        try {
            Map<String, Object> queryFilter = buildQueryFilter(workspaceId, f);

            SearchByVectorRequest.SearchByVectorRequestBuilder builder = SearchByVectorRequest.builder()
                    .collectionName(collectionName)
                    .limit(size)
                    .filter(queryFilter)
                    .outputFields(List.of("record_id", "content", "type", "priority",
                            "scene_name", "source_message_ids"));

            if (denseVector != null && !denseVector.isEmpty()) {
                builder.denseVector(denseVector);
            }
            if (sparseVector != null && !sparseVector.isEmpty()) {
                builder.sparseVector(sparseVector);
            }

            DataApiResponse resp = vectorService.searchByVector(builder.build());
            SearchResult result = (SearchResult) resp.getResult();
            if (result == null || result.getData() == null) {
                return List.of();
            }
            List<MemoryHit> hits = new ArrayList<>();
            for (SearchItem item : result.getData()) {
                MemoryHit hit = toHit(item);
                if (hit != null) {
                    hits.add(hit);
                }
            }
            return hits;
        } catch (Exception e) {
            log.warn("[VikingDbManager] searchVectors 失败 workspaceId={}: {}",
                    workspaceId, e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> buildQueryFilter(String workspaceId, MemorySearchFilter filter) {
        Map<String, Object> wsFilter = new HashMap<>();
        wsFilter.put("op", "eq");
        wsFilter.put("field", "workspace_id");
        wsFilter.put("value", workspaceId);
        if (filter == null || filter.isEmpty()) {
            return wsFilter;
        }
        List<Map<String, Object>> must = new ArrayList<>();
        must.add(wsFilter);
        if (filter.hasType()) {
            Map<String, Object> typeFilter = new HashMap<>();
            typeFilter.put("op", "eq");
            typeFilter.put("field", "type");
            typeFilter.put("value", filter.type());
            must.add(typeFilter);
        }
        if (filter.hasSceneName()) {
            Map<String, Object> sceneFilter = new HashMap<>();
            sceneFilter.put("op", "eq");
            sceneFilter.put("field", "scene_name");
            sceneFilter.put("value", filter.sceneName());
            must.add(sceneFilter);
        }
        if (must.size() == 1) {
            return wsFilter;
        }
        return Map.of("op", "and", "must", must);
    }

    /**
     * 按 workspaceId 清理数据（先检索 record_id 再分批删）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键
     * @param memoryType     可选；非空时仅清理该类型
     */
    @Override
    public void deleteByWorkspace(String collectionName, String workspaceId, String memoryType) {
        if (collectionName == null || StringUtils.isBlank(workspaceId)) {
            return;
        }
        try {
            Map<String, Object> filter = new HashMap<>();
            filter.put("op", "eq");
            filter.put("field", "workspace_id");
            filter.put("value", workspaceId);

            SearchByVectorRequest.SearchByVectorRequestBuilder builder = SearchByVectorRequest.builder()
                    .collectionName(collectionName)
                    .limit(Integer.MAX_VALUE)
                    .outputFields(List.of("record_id"))
                    .filter(filter);
            if (memoryType != null) {
                Map<String, Object> typeFilter = new HashMap<>();
                typeFilter.put("op", "eq");
                typeFilter.put("field", "type");
                typeFilter.put("value", memoryType);
                builder.filter(Map.of("op", "and", "must", List.of(filter, typeFilter)));
            }

            DataApiResponse resp = vectorService.searchByVector(builder.build());
            SearchResult result = (SearchResult) resp.getResult();
            if (result == null || result.getData() == null || result.getData().isEmpty()) {
                return;
            }
            List<Object> ids = result.getData().stream()
                    .filter(it -> it != null && it.getId() != null)
                    .map(SearchItem::getId)
                    .collect(Collectors.toList());
            for (int i = 0; i < ids.size(); i += DELETE_BATCH) {
                List<Object> batch = ids.subList(i, Math.min(i + DELETE_BATCH, ids.size()));
                DeleteDataRequest req = DeleteDataRequest.builder()
                        .collectionName(collectionName)
                        .ids(batch)
                        .build();
                vectorService.deleteData(req);
            }
        } catch (Exception e) {
            log.warn("[VikingDbManager] deleteByWorkspace 失败 workspaceId={}: {}",
                    workspaceId, e.getMessage());
        }
    }

    /** 数据集名（从配置读取）。 */
    @Override
    public String collectionName() {
        return vikingDbClientConfig.getCollection();
    }

    // ─────────────────────────── 工具 ───────────────────────────

    private MemoryHit toHit(SearchItem item) {
        if (item == null || item.getFields() == null) {
            return null;
        }
        Map<String, Object> f = item.getFields();
        String recordId = String.valueOf(item.getId() != null ? item.getId()
                : f.getOrDefault("record_id", ""));
        Object contentObj = f.get("content");
        if (contentObj == null) {
            return null;
        }
        String content = String.valueOf(contentObj);
        String type = strOrNull(f.get("type"));
        int priority = f.get("priority") != null ? ((Number) f.get("priority")).intValue() : 0;
        String sceneName = strOrNull(f.get("scene_name"));
        List<String> sourceMessageIds = parseSourceIds(f.get("source_message_ids"));
        double score = item.getScore() != null ? item.getScore().doubleValue() : 0d;
        return new MemoryHit(recordId, content, type, priority, sceneName, sourceMessageIds, score);
    }

    private String strOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private List<String> parseSourceIds(Object o) {
        if (o == null) {
            return List.of();
        }
        try {
            JSONArray arr = JSON.parseArray(String.valueOf(o));
            List<String> result = new ArrayList<>();
            for (int i = 0; i < arr.size(); i++) {
                result.add(arr.getString(i));
            }
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }
}