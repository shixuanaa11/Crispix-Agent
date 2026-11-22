package com.jd.genie.manager.vector;

import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.manager.CosManager;

import java.util.List;
import java.util.Map;

/**
 * 向量检索 Manager 门面（对齐 {@link CosManager} 封装范式）。
 *
 * <p>把「检索索引」的不同云端向量库接入统一收敛到同一组方法，供
 * {@code MemoryVectorStore} 检索层（{@code VikingDbMemoryStore}）无感切换：
 * <ul>
 *   <li>实现 {@link VikingDbManager}：火山引擎 VikingDB 裸向量库。</li>
 * </ul>
 *
 * <p>由 {@code autobots.autoagent.agent.memory.vector.provider} 决定装配哪个实现，
 * 与 {@code MemoryVectorStore} / {@code MemoryRecordStore} 的 provider 语义对齐。
 *
 * <p>item → {@link MemoryHit} 的字段映射由各实现内部完成，方法签名在两实现间保持一致，
 * 使上层 {@code VikingDbMemoryStore} 的向量化与编排逻辑完全复用。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface VectorSearchManager {

    /**
     * 写入一条数据到向量库（含 dense + sparse + 标量字段）。
     *
     * @param collectionName 数据集/Collection 名
     * @param row            数据行（含主键、标量字段、dense/sparse 向量）
     * @return 成功返回 {@code true}
     */
    boolean upsertData(String collectionName, Map<String, Object> row);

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
    List<MemoryHit> searchHybrid(String collectionName, String workspaceId, int size,
                                 List<Float> denseVector, Map<String, Float> sparseVector);

    /**
     * 关键词单路检索（仅稀疏向量）。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键
     * @param size           返回条数
     * @param sparseVector   稀疏向量
     * @return 命中记忆
     */
    List<MemoryHit> searchSparseOnly(String collectionName, String workspaceId, int size,
                                     Map<String, Float> sparseVector);

    /**
     * 按 workspaceId 清理数据。
     *
     * @param collectionName 数据集名
     * @param workspaceId    隔离键
     * @param memoryType     可选；非空时仅清理该类型
     */
    void deleteByWorkspace(String collectionName, String workspaceId, String memoryType);

    /**
     * 数据集名（从各自配置读取）。
     *
     * @return 数据集名
     */
    String collectionName();
}