package com.jd.genie.agent.memory.core.store.retrieve;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 长期记忆 core 存储（对齐腾讯 {@code src/core/store/sqlite.ts}）。
 *
 * <p>数据库文件为 workspace 内普通文件 {@code .memory/memory-core/memory.db}，
 * 持久化与 persona.md / scene_blocks 相同走文件系统（local 直连 JDBC；
 * sandbox 由外部统一同步该文件）。
 *
 * <p><b>隔离（v7 §1.2 / Cookbook §P4 存储级隔离）</b>：memory-core 按 {@code workspaceId} 隔离，
 * 每个 workspace 一份独立的 memory.db。本类维护 {@code Map<workspaceId, Connection>} 懒加载连接池：
 * 每个 workspace 首次访问时打开自己的库，此后所有读写都落在对应连接上，天然互不串扰。
 * 多连接并发下依赖 WAL 模式 + {@code busy_timeout} 处理 SQLITE_BUSY。
 *
 * <p>表结构（对齐附录 A.4）：
 * <ul>
 *   <li>{@code l0_conversations}：原始对话行（record_id, session_key, role, message_text, recorded_at）</li>
 *   <li>{@code l1_records}：抽取的核心记忆（content, type=persona|episodic|instruction, priority, scene_name, ...）</li>
 *   <li>{@code l0_fts} / {@code l1_fts}：FTS5 虚拟表（BM25 排序），供 AutoRecall 检索</li>
 * </ul>
 *
 * <p>访问安全：方法级 {@code synchronized} 串行化 + per-workspace 连接，core 链路低频写，性能足够。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "sqlite", matchIfMissing = true)
@RequiredArgsConstructor
public class SqliteMemoryStore implements MemoryVectorStore {

    private static final String DB_REL_PATH = ".memory/memory-core/memory.db";

    private final StorageTemplate workspaceStorage;

    /** per-workspace 懒加载连接池（v7 §1.2：memory-core 按 userId 隔离，每用户一个库）。 */
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    /**
     * 确保指定 workspace 的连接已就绪（幂等）。
     *
     * @param workspaceId 会话隔离键（userId；匿名回退 sessionId）
     */
    public synchronized void init(String workspaceId) {
        getConnection(workspaceId);
    }

    /**
     * 获取（或懒加载打开）指定 workspace 的连接。
     *
     * <p>每个 workspace 首次访问时打开独立 {@code .memory/memory-core/memory.db}，
     * 打开失败返回 null（不缓存，下次调用重试），由调用方防御性判空。
     */
    private Connection getConnection(String workspaceId) {
        if (workspaceId == null) {
            return null;
        }
        Connection conn = connections.get(workspaceId);
        if (conn != null && !isClosed(conn)) {
            return conn;
        }
        synchronized (this) {
            conn = connections.get(workspaceId);
            if (conn != null && !isClosed(conn)) {
                return conn;
            }
            Connection opened = openConnection(workspaceId);
            if (opened != null) {
                connections.put(workspaceId, opened);
            }
            return opened;
        }
    }

    /**
     * 打开（或初始化）指定 workspace 的 memory.db。
     *
     * @return 连接；打开失败返回 null
     */
    private Connection openConnection(String workspaceId) {
        try {
            String dbPath = workspaceStorage.getWorkspacePath(workspaceId, DB_REL_PATH);
            if (dbPath == null) {
                log.warn("[MemoryCore][SqliteStore] 存储实现不支持本地路径，跳过 workspaceId={}", workspaceId);
                return null;
            }
            java.nio.file.Path dbFile = java.nio.file.Paths.get(dbPath);
            dbFile.toFile().getParentFile().mkdirs();
            Class.forName("org.sqlite.JDBC");
            Connection conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath);
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("PRAGMA journal_mode=WAL;");
                st.executeUpdate("PRAGMA synchronous=NORMAL;");
                // 多连接并发（多 workspace / 同一 workspace 多线程）时避免 SQLITE_BUSY
                st.executeUpdate("PRAGMA busy_timeout=5000;");
                createTables(st);
            }
            log.info("[MemoryCore][SqliteStore] 已打开 memory.db workspaceId={} path={}", workspaceId, dbPath);
            return conn;
        } catch (Exception e) {
            log.warn("[MemoryCore][SqliteStore] 打开失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return null;
        }
    }

    /**
     * 关闭并移除指定 workspace 的连接（连接生命周期管理；P6 Reclaimer / session GC 调用）。
     */
    @Override
    public synchronized void closeWorkspace(String workspaceId) {
        Connection conn = connections.remove(workspaceId);
        if (conn != null) {
            try {
                conn.close();
            } catch (SQLException e) {
                log.warn("[MemoryCore][SqliteStore] 关闭连接失败 workspaceId={}: {}", workspaceId, e.getMessage());
            }
        }
    }

    private boolean isClosed(Connection conn) {
        try {
            return conn.isClosed();
        } catch (SQLException e) {
            return true;
        }
    }

    private void createTables(Statement st) throws SQLException {
        st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS l0_conversations (
                    record_id   TEXT PRIMARY KEY,
                    session_key TEXT NOT NULL,
                    role        TEXT NOT NULL,
                    message_text TEXT NOT NULL,
                    conversation_id TEXT,
                    recorded_at INTEGER NOT NULL
                );
                """);
        st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS l1_records (
                    record_id       TEXT PRIMARY KEY,
                    content         TEXT NOT NULL,
                    type            TEXT NOT NULL,
                    priority        INTEGER DEFAULT 0,
                    scene_name      TEXT,
                    conversation_id TEXT,
                    source_message_ids TEXT,
                    timestamps      TEXT,
                    created_at      INTEGER NOT NULL,
                    updated_at      INTEGER NOT NULL
                );
                """);
        st.executeUpdate("""
                CREATE VIRTUAL TABLE IF NOT EXISTS l1_fts USING fts5(
                    content, type, scene_name, content='', tokenize='trigram'
                );
                """);
        st.executeUpdate("""
                CREATE VIRTUAL TABLE IF NOT EXISTS l0_fts USING fts5(
                    message_text, session_key, content='', tokenize='trigram'
                );
                """);
    }

    // ─────────────────────────── L0（原始对话） ───────────────────────────

    /**
     * 写入一条 L0 原始对话，并同步到 FTS。
     *
     * @return 是否成功
     */
    public synchronized boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return false;
        }
        try {
            // 先查是否已存在（upsert 语义），取既有 rowid
            Long existingRowId = rowIdOf(conn, "l0_conversations", l0.recordId());
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO l0_conversations (record_id, session_key, role, message_text, conversation_id, recorded_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    ON CONFLICT(record_id) DO UPDATE SET
                        message_text = excluded.message_text,
                        session_key = excluded.session_key,
                        role = excluded.role,
                        conversation_id = excluded.conversation_id,
                        recorded_at = excluded.recorded_at
                    """)) {
                ps.setString(1, l0.recordId());
                ps.setString(2, l0.sessionKey());
                ps.setString(3, l0.role());
                ps.setString(4, l0.messageText());
                ps.setString(5, l0.conversationId());
                ps.setLong(6, l0.recordedAt());
                ps.executeUpdate();
            }
            long rowId = existingRowId != null
                    ? existingRowId
                    : lastInsertRowId(conn);
            // FTS 同步：
            //  - 更新场景：旧索引行存在 → 先 delete 再 insert，避免 FTS 残留重复行；
            //  - 新行场景：FTS 中无该 rowid → 跳过 delete。
            //  （contentless fts5 不支持 DELETE，须用特殊 delete 命令；且 trigram 对
            //   不存在的 rowid 执行 delete 会抛 SQLITE_CORRUPT_VTAB，故必须跳过）
            if (existingRowId != null) {
                try (PreparedStatement del = conn.prepareStatement(
                        "INSERT INTO l0_fts(l0_fts, rowid) VALUES('delete', ?)")) {
                    del.setLong(1, rowId);
                    del.executeUpdate();
                }
            }
            try (PreparedStatement fts = conn.prepareStatement("""
                    INSERT INTO l0_fts (rowid, message_text, session_key) VALUES (?, ?, ?)
                    """)) {
                fts.setLong(1, rowId);
                fts.setString(2, l0.messageText());
                fts.setString(3, l0.sessionKey());
                fts.executeUpdate();
            }
            return true;
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] upsertL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    /**
     * 按关键词检索原始对话（FTS5 trigram + LIKE 兜底）。
     */
    public synchronized List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null || query == null || query.trim().isEmpty()) {
            return result;
        }
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        // ① FTS trigram（≥3 字符词有效）
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT c.record_id, c.session_key, c.role, c.message_text, c.conversation_id, c.recorded_at
                FROM l0_fts f JOIN l0_conversations c ON c.rowid = f.rowid
                WHERE l0_fts MATCH ?
                ORDER BY bm25(l0_fts) LIMIT ?
                """)) {
            ps.setString(1, buildMatchQuery(query));
            ps.setInt(2, topN);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MemoryL0Conversation conv = new MemoryL0Conversation(
                            rs.getString("record_id"),
                            rs.getString("session_key"),
                            rs.getString("role"),
                            rs.getString("message_text"),
                            rs.getString("conversation_id"),
                            rs.getLong("recorded_at"));
                    result.add(conv);
                    seen.add(conv.recordId());
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] searchL0 FTS 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        // ② LIKE 兜底（短词/未被 FTS 分词的场景；多词按 token OR 匹配）
        if (result.size() < topN) {
            List<String> tokens = splitTokens(query);
            if (!tokens.isEmpty()) {
                String where = tokens.stream()
                        .map(t -> "message_text LIKE ?")
                        .collect(java.util.stream.Collectors.joining(" OR "));
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT record_id, session_key, role, message_text, conversation_id, recorded_at "
                                + "FROM l0_conversations WHERE " + where
                                + " ORDER BY recorded_at DESC LIMIT ?")) {
                    int idx = 1;
                    for (String token : tokens) {
                        ps.setString(idx++, "%" + token + "%");
                    }
                    ps.setInt(idx, topN);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next() && result.size() < topN) {
                            MemoryL0Conversation conv = new MemoryL0Conversation(
                                    rs.getString("record_id"),
                                    rs.getString("session_key"),
                                    rs.getString("role"),
                                    rs.getString("message_text"),
                                    rs.getString("conversation_id"),
                                    rs.getLong("recorded_at"));
                            if (seen.add(conv.recordId())) {
                                result.add(conv);
                            }
                        }
                    }
                } catch (SQLException e) {
                    log.warn("[MemoryCore][SqliteStore] searchL0 LIKE 兜底失败 workspaceId={}: {}", workspaceId, e.getMessage());
                }
            }
        }
        return result;
    }

    /**
     * L0 总行数（验收：JSONL 行数 = SQLite 新增 l0 行数）。
     */
    public synchronized int countL0(String workspaceId) {
        Connection conn = getConnection(workspaceId);
        return countOf(conn, "l0_conversations");
    }

    /**
     * 统计某会话中指定角色的 L0 消息数（events 停写后 TurnIndex 换源用）。
     *
     * @param sessionKey 会话标识（写入时传入的 sessionKey）
     * @param role       user / assistant
     */
    public synchronized int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        Connection conn = getConnection(workspaceId);
        if (conn == null || sessionKey == null || role == null) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) AS cnt FROM l0_conversations WHERE session_key = ? AND role = ?")) {
            ps.setString(1, sessionKey);
            ps.setString(2, role);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("cnt") : 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] countL0BySessionAndRole 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return 0;
        }
    }

    /**
     * 按 {@code recorded_at > cursor} 增量读取 L0 原始消息（Checkpoint 断点续跑用）。
     *
     * @param cursor 上次已处理的最大 {@code recorded_at}；0 表示全量
     * @param limit  上限
     */
    public synchronized List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, session_key, role, message_text, conversation_id, recorded_at
                FROM l0_conversations
                WHERE recorded_at > ?
                ORDER BY recorded_at ASC LIMIT ?
                """)) {
            ps.setLong(1, cursor);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new MemoryL0Conversation(
                            rs.getString("record_id"),
                            rs.getString("session_key"),
                            rs.getString("role"),
                            rs.getString("message_text"),
                            rs.getString("conversation_id"),
                            rs.getLong("recorded_at")));
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] listL0After 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        return result;
    }

    // ─────────────────────────── L1（核心记忆） ───────────────────────────

    /**
     * 读取最近 N 条 L0 原始对话（S2 · 断点记忆输入）。
     *
     * @param workspaceId 会话隔离键
     * @param limit       读取条数上限
     * @return 最近 N 条 L0 对话（按 recorded_at 升序）；库不可用时返回空列表
     */
    public synchronized List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, session_key, role, message_text, conversation_id, recorded_at
                FROM l0_conversations
                ORDER BY recorded_at DESC LIMIT ?
                """)) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(new MemoryL0Conversation(
                            rs.getString("record_id"),
                            rs.getString("session_key"),
                            rs.getString("role"),
                            rs.getString("message_text"),
                            rs.getString("conversation_id"),
                            rs.getLong("recorded_at")));
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] listRecentL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        java.util.Collections.reverse(result);
        return result;
    }

    /**
     * 按来源消息 ID 反查 L0 原始对话（来源链接消费，S1）。
     *
     * <p>供召回记忆"可下钻"使用：L1 记忆携带 {@code source_message_ids}，
     * 调用方据此反查原始对话原文，建立"原子记忆 → 原始对话"的溯源链路。
     *
     * @param workspaceId      会话隔离键
     * @param sourceMessageIds 来源消息 ID 列表；为空时返回空列表
     * @return 命中的 L0 原始对话列表（按 recorded_at 升序），去重
     */
    public synchronized List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        if (workspaceId == null || sourceMessageIds == null || sourceMessageIds.isEmpty()) {
            return result;
        }
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return result;
        }
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        for (String id : sourceMessageIds) {
            if (id == null || id.isBlank()) {
                continue;
            }
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT record_id, session_key, role, message_text, conversation_id, recorded_at
                    FROM l0_conversations WHERE record_id = ?
                    """)) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String recordId = rs.getString("record_id");
                        if (!seen.add(recordId)) {
                            continue;
                        }
                        result.add(new MemoryL0Conversation(
                                recordId,
                                rs.getString("session_key"),
                                rs.getString("role"),
                                rs.getString("message_text"),
                                rs.getString("conversation_id"),
                                rs.getLong("recorded_at")));
                    }
                }
            } catch (SQLException e) {
                log.warn("[MemoryCore][SqliteStore] findL0BySourceIds 失败 workspaceId={} id={}: {}",
                        workspaceId, id, e.getMessage());
            }
        }
        return result;
    }

    /**
     * 写入一条 L1 记忆，并同步 FTS。
     *
     * @return record_id
     */
    public synchronized String insertL1(String workspaceId, MemoryRecordEntry record) {
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return null;
        }
        try {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO l1_records (record_id, content, type, priority, scene_name, conversation_id,
                                            source_message_ids, timestamps, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, record.recordId());
                ps.setString(2, record.content());
                ps.setString(3, record.type());
                ps.setInt(4, record.priority());
                ps.setString(5, record.sceneName());
                ps.setString(6, record.conversationId());
                ps.setString(7, JSON.toJSONString(record.sourceMessageIds()));
                ps.setString(8, JSON.toJSONString(record.timestamps()));
                ps.setLong(9, record.createdAt());
                ps.setLong(10, record.updatedAt());
                ps.executeUpdate();
            }
            long rowId = lastInsertRowId(conn);
            try (PreparedStatement fts = conn.prepareStatement("""
                    INSERT INTO l1_fts (rowid, content, type, scene_name) VALUES (?, ?, ?, ?)
                    """)) {
                fts.setLong(1, rowId);
                fts.setString(2, record.content());
                fts.setString(3, record.type());
                fts.setString(4, record.sceneName());
                fts.executeUpdate();
            }
            return record.recordId();
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] insertL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return null;
        }
    }

    /**
     * 更新 L1 记忆正文（去重 update/merge 用），并重建 FTS 索引。
     */
    public synchronized boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                                         List<String> sourceMessageIds) {
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return false;
        }
        try {
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE l1_records SET content = ?, type = ?, priority = ?, updated_at = ?
                    WHERE record_id = ?
                    """)) {
                ps.setString(1, content);
                ps.setString(2, type);
                ps.setInt(3, priority);
                ps.setLong(4, System.currentTimeMillis());
                ps.setString(5, recordId);
                int rows = ps.executeUpdate();
                if (rows > 0) {
                    rebuildFtsFor(conn, recordId);
                }
                return rows > 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] updateL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    /**
     * 删除一条 L1 记忆及其 FTS 索引（去重 merge 清理用）。
     */
    public synchronized boolean deleteL1(String workspaceId, String recordId) {
        Connection conn = getConnection(workspaceId);
        if (conn == null || recordId == null) {
            return false;
        }
        try {
            Long rowId = rowIdOf(conn, "l1_records", recordId);
            if (rowId != null) {
                // contentless fts5 不支持 DELETE，须用特殊 delete 命令
                try (PreparedStatement delFts = conn.prepareStatement(
                        "INSERT INTO l1_fts(l1_fts, rowid) VALUES('delete', ?)")) {
                    delFts.setLong(1, rowId);
                    delFts.executeUpdate();
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM l1_records WHERE record_id = ?")) {
                ps.setString(1, recordId);
                return ps.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] deleteL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    /**
     * 合并多条 L1 记忆为一条（去重 merge 用）：主记忆更新为合并内容，其余删除。
     *
     * @param primaryId   保留的主记忆 record_id
     * @param mergedIds   被合并的其余记忆 record_id
     * @param content     合并后的完整内容
     * @param type        合并后的类型
     * @param priority    合并后的优先级
     * @param timestamps  合并后的时间戳数组
     */
    public synchronized boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                                        String type, int priority, List<String> timestamps) {
        if (workspaceId == null || primaryId == null) {
            return false;
        }
        boolean updated = updateL1(workspaceId, primaryId, content, type, priority, List.of());
        if (!updated) {
            return false;
        }
        Connection conn = getConnection(workspaceId);
        if (timestamps != null && !timestamps.isEmpty() && conn != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE l1_records SET timestamps = ? WHERE record_id = ?")) {
                ps.setString(1, JSON.toJSONString(timestamps));
                ps.setString(2, primaryId);
                ps.executeUpdate();
            } catch (SQLException e) {
                log.warn("[MemoryCore][SqliteStore] mergeL1 时间戳更新失败 workspaceId={}: {}", workspaceId, e.getMessage());
            }
        }
        if (mergedIds != null) {
            for (String id : mergedIds) {
                if (id != null && !id.equals(primaryId)) {
                    deleteL1(workspaceId, id);
                }
            }
        }
        return true;
    }

    /**
     * 按关键词检索核心记忆（FTS5 trigram + LIKE 兜底）。
     */
    public synchronized List<MemoryRecordEntry> searchL1(String workspaceId, String query, int topN) {
        return searchL1(workspaceId, query, topN, MemorySearchFilter.empty());
    }

    /**
     * 按关键词检索核心记忆，支持 type / scene_name SQL 层过滤。
     */
    public synchronized List<MemoryRecordEntry> searchL1(String workspaceId, String query, int topN,
                                                           MemorySearchFilter filter) {
        MemorySearchFilter f = filter != null ? filter : MemorySearchFilter.empty();
        List<MemoryRecordEntry> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null || query == null || query.trim().isEmpty()) {
            return result;
        }
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        String filterSql = buildL1FilterSql(f);
        // ① FTS trigram（≥3 字符词有效）
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT r.record_id, r.content, r.type, r.priority, r.scene_name, r.conversation_id,
                       r.source_message_ids, r.timestamps, r.created_at, r.updated_at
                FROM l1_fts f JOIN l1_records r ON r.rowid = f.rowid
                WHERE l1_fts MATCH ?""" + filterSql + """
                ORDER BY bm25(l1_fts) LIMIT ?
                """)) {
            int idx = 1;
            ps.setString(idx++, buildMatchQuery(query));
            idx = bindL1Filter(ps, idx, f);
            ps.setInt(idx, topN);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    MemoryRecordEntry record = mapRecord(rs);
                    result.add(record);
                    seen.add(record.recordId());
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] searchL1 FTS 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        // ② LIKE 兜底（短词/未被 FTS 分词的场景；多词按 token OR 匹配）
        if (result.size() < topN) {
            List<String> tokens = splitTokens(query);
            if (!tokens.isEmpty()) {
                String tokenWhere = tokens.stream()
                        .map(t -> "(content LIKE ? OR scene_name LIKE ?)")
                        .collect(java.util.stream.Collectors.joining(" OR "));
                String likeFilterSql = buildL1FilterSqlNoAlias(f);
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT record_id, content, type, priority, scene_name, conversation_id, "
                                + "source_message_ids, timestamps, created_at, updated_at "
                                + "FROM l1_records WHERE (" + tokenWhere + ")" + likeFilterSql
                                + " ORDER BY priority DESC, updated_at DESC LIMIT ?")) {
                    int idx = 1;
                    for (String token : tokens) {
                        ps.setString(idx++, "%" + token + "%");
                        ps.setString(idx++, "%" + token + "%");
                    }
                    idx = bindL1Filter(ps, idx, f);
                    ps.setInt(idx, topN);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next() && result.size() < topN) {
                            MemoryRecordEntry record = mapRecord(rs);
                            if (seen.add(record.recordId())) {
                                result.add(record);
                            }
                        }
                    }
                } catch (SQLException e) {
                    log.warn("[MemoryCore][SqliteStore] searchL1 LIKE 兜底失败 workspaceId={}: {}", workspaceId, e.getMessage());
                }
            }
        }
        return result;
    }

    private String buildL1FilterSql(MemorySearchFilter filter) {
        StringBuilder sb = new StringBuilder();
        if (filter.hasType()) {
            sb.append(" AND r.type = ?");
        }
        if (filter.hasSceneName()) {
            sb.append(" AND r.scene_name = ?");
        }
        return sb.toString();
    }

    private String buildL1FilterSqlNoAlias(MemorySearchFilter filter) {
        StringBuilder sb = new StringBuilder();
        if (filter.hasType()) {
            sb.append(" AND type = ?");
        }
        if (filter.hasSceneName()) {
            sb.append(" AND scene_name = ?");
        }
        return sb.toString();
    }

    private int bindL1Filter(PreparedStatement ps, int idx, MemorySearchFilter filter) throws SQLException {
        if (filter.hasType()) {
            ps.setString(idx++, filter.type());
        }
        if (filter.hasSceneName()) {
            ps.setString(idx++, filter.sceneName());
        }
        return idx;
    }

    /**
     * 按 type 过滤全量记忆（persona 注入用）。
     */
    public synchronized List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, content, type, priority, scene_name, conversation_id,
                       source_message_ids, timestamps, created_at, updated_at
                FROM l1_records WHERE type = ? ORDER BY priority DESC, updated_at DESC LIMIT ?
                """)) {
            ps.setString(1, type);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRecord(rs));
                }
            }
            return result;
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] listByType 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return result;
        }
    }

    /**
     * L1 总行数。
     */
    public synchronized int countL1(String workspaceId) {
        Connection conn = getConnection(workspaceId);
        return countOf(conn, "l1_records");
    }

    /**
     * 按 record_id 读取一条 L1（JSONL 镜像同步 / 去重回查用）。
     */
    public synchronized MemoryRecordEntry findL1ById(String workspaceId, String recordId) {
        Connection conn = getConnection(workspaceId);
        if (conn == null || recordId == null) {
            return null;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, content, type, priority, scene_name, conversation_id,
                       source_message_ids, timestamps, created_at, updated_at
                FROM l1_records WHERE record_id = ?
                """)) {
            ps.setString(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRecord(rs) : null;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] findL1ById 失败 workspaceId={} recordId={}: {}",
                    workspaceId, recordId, e.getMessage());
            return null;
        }
    }

    // ─────────────────────────── MemoryVectorStore 接口实现 ───────────────────────────

    @Override
    public String provider() {
        return "sqlite";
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
        String sceneName = meta != null ? strOrNull(meta.get("sceneName")) : null;
        String conversationId = meta != null ? strOrNull(meta.get("conversationId")) : null;
        List<String> sourceMessageIds = meta != null ? listOrNull(meta.get("sourceMessageIds")) : List.of();
        List<String> timestamps = meta != null ? listOrNull(meta.get("timestamps")) : List.of();
        long now = System.currentTimeMillis();
        long createdAt = meta != null && meta.get("createdAt") != null
                ? ((Number) meta.get("createdAt")).longValue() : now;
        long updatedAt = meta != null && meta.get("updatedAt") != null
                ? ((Number) meta.get("updatedAt")).longValue() : now;
        return insertL1(workspaceId, new MemoryRecordEntry(
                recordId, content, memoryType, priority, sceneName, conversationId,
                sourceMessageIds, timestamps, createdAt, updatedAt));
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit) {
        return toHits(searchL1(workspaceId, query, limit));
    }

    @Override
    public List<MemoryHit> search(String workspaceId, String query, int limit, MemorySearchFilter filter) {
        return toHits(searchL1(workspaceId, query, limit, filter));
    }

    @Override
    public List<MemoryHit> searchKeyword(String workspaceId, String query, int limit) {
        // 本地实现关键词单路与语义/混合一致（FTS5 BM25 + LIKE 兜底）
        return search(workspaceId, query, limit);
    }

    @Override
    public void deleteByWorkspace(String workspaceId, String memoryType) {
        // 本地实现：按类型清理全部 L1。SQLite 下按记录逐条删除相对低频，接受。
        List<MemoryRecordEntry> records = (memoryType == null)
                ? listByTypeAll(workspaceId)
                : listByType(workspaceId, memoryType, Integer.MAX_VALUE);
        for (MemoryRecordEntry r : records) {
            deleteL1(workspaceId, r.recordId());
        }
    }

    private List<MemoryRecordEntry> listByTypeAll(String workspaceId) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        Connection conn = getConnection(workspaceId);
        if (conn == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, content, type, priority, scene_name, conversation_id,
                       source_message_ids, timestamps, created_at, updated_at
                FROM l1_records ORDER BY updated_at DESC
                """)) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRecord(rs));
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] listByTypeAll 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        return result;
    }

    private List<MemoryHit> toHits(List<MemoryRecordEntry> records) {
        List<MemoryHit> hits = new ArrayList<>();
        for (MemoryRecordEntry r : records) {
            hits.add(new MemoryHit(r.recordId(), r.content(), r.type(), r.priority(),
                    r.sceneName(), r.sourceMessageIds(), 0d));
        }
        return hits;
    }

    private String strOrNull(Object v) {
        return v instanceof String s && !s.isBlank() ? s : null;
    }

    @SuppressWarnings("unchecked")
    private List<String> listOrNull(Object v) {
        if (v instanceof List<?> l) {
            return (List<String>) l;
        }
        return List.of();
    }

    // ─────────────────────────── 内部工具 ───────────────────────────

    private MemoryRecordEntry mapRecord(ResultSet rs) throws SQLException {
        return new MemoryRecordEntry(
                rs.getString("record_id"),
                rs.getString("content"),
                rs.getString("type"),
                rs.getInt("priority"),
                rs.getString("scene_name"),
                rs.getString("conversation_id"),
                parseList(rs.getString("source_message_ids")),
                parseList(rs.getString("timestamps")),
                rs.getLong("created_at"),
                rs.getLong("updated_at"));
    }

    private List<String> parseList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return JSON.parseArray(json, String.class);
        } catch (Exception e) {
            return List.of();
        }
    }

    private long lastInsertRowId(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT last_insert_rowid() AS rid")) {
            return rs.next() ? rs.getLong("rid") : 0L;
        }
    }

    private Long rowIdOf(Connection conn, String table, String recordId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT rowid FROM " + table + " WHERE record_id = ?")) {
            ps.setString(1, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong("rowid") : null;
            }
        }
    }

    private void rebuildFtsFor(Connection conn, String recordId) throws SQLException {
        try (PreparedStatement q = conn.prepareStatement("""
                SELECT rowid, content, type, scene_name FROM l1_records WHERE record_id = ?
                """);
             PreparedStatement del = conn.prepareStatement(
                     "INSERT INTO l1_fts(l1_fts, rowid) VALUES('delete', ?)");
             PreparedStatement ins = conn.prepareStatement(
                     "INSERT INTO l1_fts (rowid, content, type, scene_name) VALUES (?, ?, ?, ?)")) {
            q.setString(1, recordId);
            try (ResultSet rs = q.executeQuery()) {
                if (rs.next()) {
                    long rowid = rs.getLong("rowid");
                    del.setLong(1, rowid);
                    del.executeUpdate();
                    ins.setLong(1, rowid);
                    ins.setString(2, rs.getString("content"));
                    ins.setString(3, rs.getString("type"));
                    ins.setString(4, rs.getString("scene_name"));
                    ins.executeUpdate();
                }
            }
        }
    }

    private int countOf(Connection conn, String table) {
        if (conn == null) {
            return 0;
        }
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) AS cnt FROM " + table)) {
            return rs.next() ? rs.getInt("cnt") : 0;
        } catch (SQLException e) {
            log.warn("[MemoryCore][SqliteStore] count {} 失败: {}", table, e.getMessage());
            return 0;
        }
    }

    /**
     * 把用户 query 转成 FTS5 MATCH 表达式（trigram tokenizer：短语即子串包含）。
     */
    private String buildMatchQuery(String query) {
        List<String> tokens = splitTokens(query);
        if (tokens.isEmpty()) {
            return "\"\"";
        }
        return tokens.stream()
                .map(t -> "\"" + t.replace("\"", "") + "\"")
                .collect(java.util.stream.Collectors.joining(" OR "));
    }

    /**
     * 按空白/标点切分 query 为检索 token。
     */
    private List<String> splitTokens(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String[] raw = query.trim().split("[\\s\\p{Punct}]+");
        java.util.ArrayList<String> tokens = new java.util.ArrayList<>();
        for (String token : raw) {
            if (!token.isBlank()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    }
