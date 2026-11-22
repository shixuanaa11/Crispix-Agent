package com.jd.genie.agent.memory.core.store.retrieve;

import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;

import java.util.List;
import java.util.Map;

/**
 * 记忆检索层门面（TDD §5.4，P1 核心抽象）。
 *
 * <p>把「检索层」从具体存储实现中解耦，允许两种后端互斥装配：
 * <ul>
 *   <li>{@link SqliteMemoryStore}：本地模式（FTS5 BM25），默认/降级后端；</li>
 *   <li>{@code VikingDbMemoryStore}：线上模式（火山裸向量库 + 混合检索），P2 实现。</li>
 * </ul>
 *
 * <p>本接口只承载「检索层」职责（写入检索索引 + 召回 + 生命周期）。简单查库
 * （count / listByType / listL0After / listRecentL0 / findL0BySourceIds）按 TDD §6
 * 属于数据本体侧的增强查询，不在此接口——它们在线上模式读文件/JSONL，本地模式仍走
 * {@link SqliteMemoryStore} 的细粒度方法。
 *
 * <p>由 {@code autobots.autoagent.agent.memory.vector.provider} 决定装配哪个实现，
 * Spring {@code @ConditionalOnProperty} 互斥，默认 {@code sqlite}（matchIfMissing，保证现有行为不变）。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface MemoryVectorStore {

    /** 检索后端类型标识。 */
    String provider();

    /**
     * 写入一条记忆到检索索引（含 dense + sparse + 标量字段）。
     *
     * <p>本地实现：写入 l1_records + l1_fts；线上实现：向量库 upsert。
     *
     * @param workspaceId 会话隔离键（userId；匿名回退 sessionId）
     * @param memoryType  {@link MemoryRecordEntry#TYPE_PERSONA} / {@code EPISODIC} / {@code INSTRUCTION}
     * @param content     记忆文本
     * @param meta        标量字段（recordId / priority / sceneName / sourceMessageIds / timestamps / createdAt / updatedAt）
     * @return 写入的记忆 record_id；失败返回 null
     */
    String upsert(String workspaceId, String memoryType, String content, Map<String, Object> meta);

    /**
     * 语义 + 关键词混合检索，返回命中记忆。
     *
     * <p>本地实现：FTS5 BM25 + LIKE 兜底（等价关键词单路）；线上实现：向量库 SearchByVector 混合检索。
     *
     * @param workspaceId 会话隔离键
     * @param query       查询文本
     * @param limit       命中上限
     * @return 命中记忆（含来源），按相关度降序
     */
    default List<MemoryHit> search(String workspaceId, String query, int limit) {
        return search(workspaceId, query, limit, MemorySearchFilter.empty());
    }

    /**
     * 语义 + 关键词混合检索，支持 type / scene_name 过滤（SQL 或向量 payload 层完成）。
     *
     * @param workspaceId 会话隔离键
     * @param query       查询文本
     * @param limit       命中上限
     * @param filter      可选过滤；{@link MemorySearchFilter#empty()} 表示不过滤
     * @return 命中记忆，按相关度降序
     */
    List<MemoryHit> search(String workspaceId, String query, int limit, MemorySearchFilter filter);

    /**
     * 关键词单路检索（回退 / 降级用）。
     *
     * <p>本地实现：与 {@link #search} 相同（FTS + LIKE）；线上实现：纯关键词路。
     *
     * @param workspaceId 会话隔离键
     * @param query       查询文本
     * @param limit       命中上限
     * @return 命中记忆
     */
    List<MemoryHit> searchKeyword(String workspaceId, String query, int limit);

    /**
     * 按 workspaceId + 类型清理检索索引。
     *
     * @param workspaceId 会话隔离键
     * @param memoryType  记忆类型；null 表示清全部
     */
    void deleteByWorkspace(String workspaceId, String memoryType);

    /**
     * 连接生命周期管理（对标 closeWorkspace；P6 Reclaimer / session GC 调用）。
     *
     * @param workspaceId 会话隔离键
     */
    void closeWorkspace(String workspaceId);
}