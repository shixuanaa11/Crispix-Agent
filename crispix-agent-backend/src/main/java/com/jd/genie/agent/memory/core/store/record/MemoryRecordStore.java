package com.jd.genie.agent.memory.core.store.record;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;

import java.util.List;

/**
 * 记忆数据本体访问门面（TDD §6，P3 核心新增）。
 *
 * <p>承接「数据本体」（L0 原始对话 + L1 记忆记录）的增删改查与简单查库，与
 * {@link MemoryVectorStore}（检索索引）职责分离。两种实现按 provider 互斥装配：
 * <ul>
 *   <li>{@link SqliteMemoryRecordStore}：本地模式（provider=sqlite），委托
 *       {@link SqliteMemoryStore} 的细粒度方法（L0/L1 数据表 + FTS 索引同步），
 *       L0/L1 双写 JSONL 真源；</li>
 *   <li>{@link PgVectorMemoryRecordStore}：pgvector 模式，委托
 *       {@link PgVectorMemoryStore}（单库免向量库双写），L0/L1 双写 JSONL 真源；</li>
 *   <li>{@link FileMemoryRecordStore}：线上模式（provider=vikingdb），基于
 *       {@link MemoryFileStore} 的文件 JSONL（数据本体唯一真源）。</li>
 * </ul>
 *
 * <p>线上模式下，检索索引（向量库）由消费方另行调用 {@link MemoryVectorStore#upsert}
 * 维护；本门面只负责数据本体。本地模式下，{@link SqliteMemoryStore} 的数据方法本身
 * 同步 FTS，故无需额外向量检索写入。
 *
 * <p>由 {@code autobots.autoagent.agent.memory.vector.provider} 决定装配，
 * Spring {@code @ConditionalOnProperty} 互斥，默认 {@code sqlite}（matchIfMissing）。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface MemoryRecordStore {

    /** 后端类型标识（与 {@link MemoryVectorStore#provider()} 对齐）。 */
    String provider();

    // ─────────────────────────── L0 对话 ───────────────────────────

    /**
     * 写入一条 L0 对话。
     *
     * @param workspaceId 会话隔离键
     * @param l0          L0 对话记录
     * @return 成功返回 {@code true}
     */
    boolean upsertL0(String workspaceId, MemoryL0Conversation l0);

    /**
     * L0 关键词检索（本地回退用）。
     *
     * @param workspaceId 会话隔离键
     * @param query       查询文本
     * @param topN        命中上限
     * @return 命中 L0 对话
     */
    List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN);

    /**
     * L0 总数。
     *
     * @param workspaceId 会话隔离键
     * @return L0 消息数
     */
    int countL0(String workspaceId);

    /**
     * 按会话 + 角色统计 L0 消息数（轮次序号）。
     *
     * @param workspaceId 会话隔离键
     * @param sessionKey  会话标识
     * @param role        消息角色
     * @return 统计数
     */
    int countL0BySessionAndRole(String workspaceId, String sessionKey, String role);

    /**
     * 按时间游标增量读 L0（断点续跑）。
     *
     * @param workspaceId 会话隔离键
     * @param cursor      游标（recordedAt 毫秒）
     * @param limit       上限
     * @return 按 recordedAt 升序的 L0 列表
     */
    List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit);

    /**
     * 最近 N 条 L0（断点记忆）。
     *
     * @param workspaceId 会话隔离键
     * @param limit       上限
     * @return 最近 N 条 L0
     */
    List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit);

    /**
     * 按来源消息 ID 反查 L0。
     *
     * @param workspaceId       会话隔离键
     * @param sourceMessageIds  来源消息 ID
     * @return 命中 L0 对话
     */
    List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds);

    // ─────────────────────────── L1 记录 ───────────────────────────

    /**
     * 写入一条 L1 记忆。
     *
     * @param workspaceId 会话隔离键
     * @param record      L1 记忆记录
     * @return 写入的 record_id；失败返回 {@code null}
     */
    String insertL1(String workspaceId, MemoryRecordEntry record);

    /**
     * 更新一条 L1 记忆正文。
     *
     * @param workspaceId       会话隔离键
     * @param recordId          记忆 record_id
     * @param content           新内容
     * @param type              新类型
     * @param priority          新优先级
     * @param sourceMessageIds  来源消息 ID
     * @return 成功返回 {@code true}
     */
    boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                     List<String> sourceMessageIds);

    /**
     * 删除一条 L1 记忆。
     *
     * @param workspaceId 会话隔离键
     * @param recordId    记忆 record_id
     * @return 成功返回 {@code true}
     */
    boolean deleteL1(String workspaceId, String recordId);

    /**
     * 合并多条 L1 记忆为一条。
     *
     * @param workspaceId 会话隔离键
     * @param primaryId   保留的主记忆 record_id
     * @param mergedIds   被合并的其余记忆 record_id
     * @param content     合并后的完整内容
     * @param type        合并后的类型
     * @param priority    合并后的优先级
     * @param timestamps  合并后的时间戳数组
     * @return 成功返回 {@code true}
     */
    boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                    String type, int priority, List<String> timestamps);

    /**
     * 按类型过滤 L1 记忆。
     *
     * @param workspaceId 会话隔离键
     * @param type        记忆类型；null 表示全部
     * @param limit       上限
     * @return 命中记忆
     */
    List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit);

    /**
     * L1 总数。
     *
     * @param workspaceId 会话隔离键
     * @return L1 记忆数
     */
    int countL1(String workspaceId);
}