package com.jd.genie.agent.memory.core.store.retrieve;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.agent.embedding.EmbeddingClient;
import com.jd.genie.agent.memory.vector.sparse.SparseBM25Encoder;
import com.jd.genie.agent.memory.vector.sparse.SparseVector;
import com.jd.genie.config.GenieConfig;
import com.pgvector.PGvector;
import com.pgvector.PGsparsevec;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 自托管长期记忆 core 存储（pg + pgvector，单库免双写）。
 *
 * <p>与 {@link SqliteMemoryStore} 同构：单库一张 {@code l1_records} 表同时承载数据体
 * 标量列（content/type/priority）+ 向量列（dense {@code vector} + sparse
 * {@code sparsevec}），数据体 {root de-dupe} 与检索索引同写同删，无需双写。
 *
 * <p>隔离（对齐 sqlite）：按 {@code workspace_id} 行级过滤，单库多租户（不按 workspace
 * 拆库）。连接经 {@link DriverManager} 打开，注册 pgvector 类型后复用。
 *
 * <p>表结构：见 {@code docs/pgvector-integration.md} §四。向量流通路：
 * <ul>
 *   <li><b>dense</b>：{@link EmbeddingClient#embed} → {@code vector(1024)}；</li>
 *   <li><b>sparse</b>：{@link SparseBM25Encoder#encode} → {@code sparsevec}
 *       （词项 hash → 下标）；</li>
 *   <li><b>检索</b>：dense 走余弦距离 {@code <->} + HNSW，sparse 走 {@code <#>}。</li>
 * </ul>
 *
 * <p>仅 {@code memory.vector.provider=pgvector} 时装配。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "autobots.autoagent.agent.memory.vector.provider",
        havingValue = "pgvector", matchIfMissing = false)
public class PgVectorMemoryStore implements MemoryVectorStore {

    private static final int DEFAULT_LIMIT = 8;

    /**
     * sparsevec 固定维度：词项 hash 后取模落到 [0, SPARSE_DIM)，保证不出界。
     * 维度取足够大以减少碰撞；写入行与查询侧必须用同一维度。
     */
    private static final int SPARSE_DIM = 1_000_000;

    private final GenieConfig genieConfig;
    private final EmbeddingClient embeddingClient;
    private final SparseBM25Encoder sparseBM25Encoder;

    /** 懒加载的单例连接（pg pgvector 单库，无需 per-workspace 连接）。 */
    private volatile Connection connection;

    public PgVectorMemoryStore(GenieConfig genieConfig,
                               EmbeddingClient embeddingClient,
                               SparseBM25Encoder sparseBM25Encoder) {
        this.genieConfig = genieConfig;
        this.embeddingClient = embeddingClient;
        this.sparseBM25Encoder = sparseBM25Encoder;
    }

    @Override
    public String provider() {
        return genieConfig.getMemoryVectorProvider();
    }

    // ─────────────────────────── 连接管理 ───────────────────────────

    /**
     * 确保连接就绪（幂等）；连接不可用时返回 {@code null}，由调用方防御性判空。
     */
    public synchronized Connection getConnection() {
        if (connection != null && !isClosed(connection)) {
            return connection;
        }
        String url = genieConfig.getMemoryVectorPgvectorUrl();
        if (StringUtils.isBlank(url)) {
            log.warn("[MemoryCore][PgVector] 未配置 pgvector url，跳过 pgvector 存储");
            return null;
        }
        try {
            Class.forName("org.postgresql.Driver");
            Connection conn = DriverManager.getConnection(
                    url,
                    genieConfig.getMemoryVectorPgvectorUsername(),
                    genieConfig.getMemoryVectorPgvectorPassword());
            PGvector.registerTypes(conn);
            try (Statement st = conn.createStatement()) {
                createTables(st);
            }
            connection = conn;
            log.info("[MemoryCore][PgVector] 已连接 url={}", blur(url));
            return conn;
        } catch (Exception e) {
            log.warn("[MemoryCore][PgVector] 连接失败: {}", e.getMessage());
            return null;
        }
    }

    private boolean isClosed(Connection conn) {
        try {
            return conn.isClosed();
        } catch (SQLException e) {
            return true;
        }
    }

    private String blur(String url) {
        if (url == null) {
            return null;
        }
        int at = url.indexOf("://");
        if (at < 0) {
            return url;
        }
        int slash = url.indexOf('/', at + 3);
        if (slash < 0) {
            return url.substring(0, at + 3) + "***";
        }
        return url.substring(0, at + 3) + "***" + url.substring(slash);
    }

    private void createTables(Statement st) throws SQLException {
        int dim = Math.max(1, genieConfig.getMemoryVectorEmbeddingDimension());
        st.executeUpdate("""
                CREATE TABLE IF NOT EXISTS l0_conversations (
                    record_id       TEXT PRIMARY KEY,
                    workspace_id    TEXT NOT NULL,
                    session_key     TEXT NOT NULL,
                    role            TEXT NOT NULL,
                    message_text    TEXT NOT NULL,
                    conversation_id TEXT,
                    recorded_at     BIGINT NOT NULL
                );
                """);
        st.executeUpdate(String.format("""
                CREATE TABLE IF NOT EXISTS l1_records (
                    record_id         TEXT PRIMARY KEY,
                    workspace_id      TEXT NOT NULL,
                    content           TEXT NOT NULL,
                    type              TEXT NOT NULL,
                    priority          INTEGER DEFAULT 0,
                    scene_name        TEXT,
                    conversation_id   TEXT,
                    source_message_ids TEXT,
                    timestamps        TEXT,
                    created_at        BIGINT NOT NULL,
                    updated_at        BIGINT NOT NULL,
                    embedding         vector(%d),
                    sparse            sparsevec
                );
                """, dim));
        st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_l1_workspace ON l1_records (workspace_id)");
        st.executeUpdate("""
                CREATE INDEX IF NOT EXISTS idx_l1_hnsw
                ON l1_records USING hnsw (embedding vector_cosine_ops)
                """);
        ensurePgTrgm(st);
        st.executeUpdate("CREATE INDEX IF NOT EXISTS idx_l0_workspace ON l0_conversations (workspace_id)");
        ensureL0TrigramIndex(st);
    }

    /** 启用 pg_trgm（L0 trigram 检索；失败则降级 ILIKE 全表扫）。 */
    private void ensurePgTrgm(Statement st) {
        try {
            st.executeUpdate("CREATE EXTENSION IF NOT EXISTS pg_trgm");
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] pg_trgm 扩展不可用，L0 检索降级为 ILIKE: {}", e.getMessage());
        }
    }

    private void ensureL0TrigramIndex(Statement st) {
        try {
            st.executeUpdate("""
                    CREATE INDEX IF NOT EXISTS idx_l0_message_trgm
                    ON l0_conversations USING gin (message_text gin_trgm_ops)
                    """);
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] L0 trigram 索引创建失败，L0 检索降级为 ILIKE: {}", e.getMessage());
        }
    }

    // ─────────────────────────── L0（原始对话） ───────────────────────────

    public synchronized boolean upsertL0(String workspaceId, MemoryL0Conversation l0) {
        Connection conn = getConnection();
        if (conn == null) {
            return false;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO l0_conversations (record_id, workspace_id, session_key, role, message_text, conversation_id, recorded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(record_id) DO UPDATE SET
                    workspace_id    = excluded.workspace_id,
                    session_key     = excluded.session_key,
                    role            = excluded.role,
                    message_text    = excluded.message_text,
                    conversation_id = excluded.conversation_id,
                    recorded_at     = excluded.recorded_at
                """)) {
            ps.setString(1, l0.recordId());
            ps.setString(2, workspaceId);
            ps.setString(3, l0.sessionKey());
            ps.setString(4, l0.role());
            ps.setString(5, l0.messageText());
            ps.setString(6, l0.conversationId());
            ps.setLong(7, l0.recordedAt());
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] upsertL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    /**
     * L0 关键词检索（pg_trgm GIN 主路 + 短词 ILIKE 兜底，对齐 sqlite FTS5 trigram + LIKE）。
     */
    public synchronized List<MemoryL0Conversation> searchL0(String workspaceId, String query, int topN) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection();
        if (conn == null || query == null || query.trim().isEmpty() || workspaceId == null) {
            return result;
        }
        int limit = topN > 0 ? topN : DEFAULT_LIMIT;
        List<String> tokens = splitTokens(query);
        if (tokens.isEmpty()) {
            return result;
        }
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        String trimmedQuery = query.trim();

        // ① 长词（≥3 字符）trigram 主路：ILIKE + similarity 排序（gin_trgm_ops 索引加速）
        List<String> longTokens = tokens.stream().filter(t -> t.length() >= 3).toList();
        if (!longTokens.isEmpty()) {
            searchL0ByTokens(conn, workspaceId, longTokens, trimmedQuery, limit, result, seen, true);
        }

        // ② 短词 ILIKE 兜底（主路未凑满 topN）
        if (result.size() < limit) {
            List<String> shortTokens = tokens.stream().filter(t -> t.length() < 3).toList();
            if (!shortTokens.isEmpty()) {
                searchL0ByTokens(conn, workspaceId, shortTokens, null, limit - result.size(), result, seen, false);
            }
        }

        return result;
    }

    /**
     * 按 token 列表 ILIKE 匹配 L0；{@code useSimilarity} 为 true 时按 similarity 降序（需 pg_trgm）。
     */
    private void searchL0ByTokens(Connection conn, String workspaceId, List<String> tokens, String similarityQuery,
                                  int limit, List<MemoryL0Conversation> result,
                                  java.util.LinkedHashSet<String> seen, boolean useSimilarity) {
        if (tokens.isEmpty() || limit <= 0) {
            return;
        }
        String where = tokens.stream()
                .map(t -> "message_text ILIKE ?")
                .collect(java.util.stream.Collectors.joining(" OR "));
        String orderBy = useSimilarity && similarityQuery != null
                ? " ORDER BY similarity(message_text, ?) DESC, recorded_at DESC LIMIT ?"
                : " ORDER BY recorded_at DESC LIMIT ?";
        String sql = "SELECT record_id, session_key, role, message_text, conversation_id, recorded_at "
                + "FROM l0_conversations WHERE workspace_id = ? AND (" + where + ")" + orderBy;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            int idx = 1;
            ps.setString(idx++, workspaceId);
            for (String token : tokens) {
                ps.setString(idx++, "%" + token + "%");
            }
            if (useSimilarity && similarityQuery != null) {
                ps.setString(idx++, similarityQuery);
            }
            ps.setInt(idx, limit);
            try (ResultSet rs = ps.executeQuery()) {
                int added = 0;
                while (rs.next() && added < limit) {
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
                    added++;
                }
            }
        } catch (SQLException e) {
            if (useSimilarity) {
                searchL0ByTokens(conn, workspaceId, tokens, null, limit, result, seen, false);
            } else {
                log.warn("[MemoryCore][PgVector] searchL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            }
        }
    }

    public synchronized int countL0(String workspaceId) {
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) AS cnt FROM l0_conversations WHERE workspace_id = ?")) {
            ps.setString(1, workspaceId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("cnt") : 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] countL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return 0;
        }
    }

    public synchronized int countL0BySessionAndRole(String workspaceId, String sessionKey, String role) {
        Connection conn = getConnection();
        if (conn == null || workspaceId == null || sessionKey == null || role == null) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) AS cnt FROM l0_conversations WHERE workspace_id = ? AND session_key = ? AND role = ?")) {
            ps.setString(1, workspaceId);
            ps.setString(2, sessionKey);
            ps.setString(3, role);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("cnt") : 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] countL0BySessionAndRole 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return 0;
        }
    }

    public synchronized List<MemoryL0Conversation> listL0After(String workspaceId, long cursor, int limit) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, session_key, role, message_text, conversation_id, recorded_at
                FROM l0_conversations
                WHERE workspace_id = ? AND recorded_at > ?
                ORDER BY recorded_at ASC LIMIT ?
                """)) {
            ps.setString(1, workspaceId);
            ps.setLong(2, cursor);
            ps.setInt(3, limit);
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
            log.warn("[MemoryCore][PgVector] listL0After 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        return result;
    }

    public synchronized List<MemoryL0Conversation> listRecentL0(String workspaceId, int limit) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, session_key, role, message_text, conversation_id, recorded_at
                FROM l0_conversations
                WHERE workspace_id = ?
                ORDER BY recorded_at DESC LIMIT ?
                """)) {
            ps.setString(1, workspaceId);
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
            log.warn("[MemoryCore][PgVector] listRecentL0 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        java.util.Collections.reverse(result);
        return result;
    }

    public synchronized List<MemoryL0Conversation> findL0BySourceIds(String workspaceId, List<String> sourceMessageIds) {
        List<MemoryL0Conversation> result = new ArrayList<>();
        if (workspaceId == null || sourceMessageIds == null || sourceMessageIds.isEmpty()) {
            return result;
        }
        Connection conn = getConnection();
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
                    FROM l0_conversations WHERE workspace_id = ? AND record_id = ?
                    """)) {
                ps.setString(1, workspaceId);
                ps.setString(2, id);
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
                log.warn("[MemoryCore][PgVector] findL0BySourceIds 失败 workspaceId={} id={}: {}",
                        workspaceId, id, e.getMessage());
            }
        }
        return result;
    }

    // ─────────────────────────── L1（核心记忆 + 向量） ───────────────────────────

    public synchronized String insertL1(String workspaceId, MemoryRecordEntry record) {
        Connection conn = getConnection();
        if (conn == null) {
            return null;
        }
        try {
            PGvector dense = toPGvector(embeddingClient.embed(record.content()));
            PGsparsevec sparse = toPGsparse(sparseBM25Encoder.encode(record.content()));
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO l1_records (record_id, workspace_id, content, type, priority, scene_name,
                                            conversation_id, source_message_ids, timestamps, created_at, updated_at,
                                            embedding, sparse)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """)) {
                ps.setString(1, record.recordId());
                ps.setString(2, workspaceId);
                ps.setString(3, record.content());
                ps.setString(4, record.type());
                ps.setInt(5, record.priority());
                ps.setString(6, record.sceneName());
                ps.setString(7, record.conversationId());
                ps.setString(8, JSON.toJSONString(record.sourceMessageIds()));
                ps.setString(9, JSON.toJSONString(record.timestamps()));
                ps.setLong(10, record.createdAt());
                ps.setLong(11, record.updatedAt());
                ps.setObject(12, dense);
                ps.setObject(13, sparse);
                ps.executeUpdate();
            }
            return record.recordId();
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] insertL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return null;
        }
    }

    public synchronized boolean updateL1(String workspaceId, String recordId, String content, String type, int priority,
                                         List<String> sourceMessageIds) {
        Connection conn = getConnection();
        if (conn == null) {
            return false;
        }
        try {
            PGvector dense = toPGvector(embeddingClient.embed(content));
            PGsparsevec sparse = toPGsparse(sparseBM25Encoder.encode(content));
            try (PreparedStatement ps = conn.prepareStatement("""
                    UPDATE l1_records SET content = ?, type = ?, priority = ?, updated_at = ?,
                                           embedding = ?, sparse = ?
                    WHERE workspace_id = ? AND record_id = ?
                    """)) {
                ps.setString(1, content);
                ps.setString(2, type);
                ps.setInt(3, priority);
                ps.setLong(4, System.currentTimeMillis());
                ps.setObject(5, dense);
                ps.setObject(6, sparse);
                ps.setString(7, workspaceId);
                ps.setString(8, recordId);
                return ps.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] updateL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    public synchronized boolean deleteL1(String workspaceId, String recordId) {
        Connection conn = getConnection();
        if (conn == null || recordId == null) {
            return false;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM l1_records WHERE workspace_id = ? AND record_id = ?")) {
            ps.setString(1, workspaceId);
            ps.setString(2, recordId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] deleteL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return false;
        }
    }

    public synchronized boolean mergeL1(String workspaceId, String primaryId, List<String> mergedIds, String content,
                                        String type, int priority, List<String> timestamps) {
        if (workspaceId == null || primaryId == null) {
            return false;
        }
        boolean updated = updateL1(workspaceId, primaryId, content, type, priority, List.of());
        if (!updated) {
            return false;
        }
        Connection conn = getConnection();
        if (timestamps != null && !timestamps.isEmpty() && conn != null) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE l1_records SET timestamps = ? WHERE workspace_id = ? AND record_id = ?")) {
                ps.setString(1, JSON.toJSONString(timestamps));
                ps.setString(2, workspaceId);
                ps.setString(3, primaryId);
                ps.executeUpdate();
            } catch (SQLException e) {
                log.warn("[MemoryCore][PgVector] mergeL1 时间戳更新失败 workspaceId={}: {}", workspaceId, e.getMessage());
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

    public synchronized List<MemoryRecordEntry> listByType(String workspaceId, String type, int limit) {
        List<MemoryRecordEntry> result = new ArrayList<>();
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return result;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, content, type, priority, scene_name, conversation_id,
                       source_message_ids, timestamps, created_at, updated_at
                FROM l1_records WHERE workspace_id = ? AND type = ?
                ORDER BY priority DESC, updated_at DESC LIMIT ?
                """)) {
            ps.setString(1, workspaceId);
            ps.setString(2, type);
            ps.setInt(3, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRecord(rs));
                }
            }
            return result;
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] listByType 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return result;
        }
    }

    public synchronized int countL1(String workspaceId) {
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return 0;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) AS cnt FROM l1_records WHERE workspace_id = ?")) {
            ps.setString(1, workspaceId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt("cnt") : 0;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] countL1 失败 workspaceId={}: {}", workspaceId, e.getMessage());
            return 0;
        }
    }

    /**
     * 按 record_id 读取一条 L1（JSONL 镜像同步 / 去重回查用）。
     */
    public synchronized MemoryRecordEntry findL1ById(String workspaceId, String recordId) {
        Connection conn = getConnection();
        if (conn == null || workspaceId == null || recordId == null) {
            return null;
        }
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT record_id, content, type, priority, scene_name, conversation_id,
                       source_message_ids, timestamps, created_at, updated_at
                FROM l1_records WHERE workspace_id = ? AND record_id = ?
                """)) {
            ps.setString(1, workspaceId);
            ps.setString(2, recordId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRecord(rs) : null;
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] findL1ById 失败 workspaceId={} recordId={}: {}",
                    workspaceId, recordId, e.getMessage());
            return null;
        }
    }

    // ─────────────────────────── MemoryVectorStore 接口实现 ───────────────────────────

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
        Connection conn = getConnection();
        if (conn == null) {
            return List.of();
        }
        int n = limit > 0 ? limit : DEFAULT_LIMIT;
        // RRF 融合的累计分：recordId -> 融合分
        Map<String, Double> rrf = new HashMap<>();
        // 记录已见过的 recordId（去重），保序
        java.util.LinkedHashMap<String, MemoryHit> byId = new java.util.LinkedHashMap<>();
        try {
            if (withDense) {
                float[] dense = embeddingClient.embed(query);
                if (dense.length > 0) {
                    PGvector qv = new PGvector(dense);
                    String filterSql = buildFilterSql(filter);
                    try (PreparedStatement ps = conn.prepareStatement("""
                            SELECT record_id, content, type, priority, scene_name,
                                   source_message_ids, embedding <-> ? AS dist
                            FROM l1_records
                            WHERE workspace_id = ? AND embedding IS NOT NULL""" + filterSql + """
                            ORDER BY embedding <-> ? LIMIT ?
                            """)) {
                        int idx = 1;
                        ps.setObject(idx++, qv);
                        ps.setString(idx++, workspaceId);
                        idx = bindFilter(ps, idx, filter);
                        ps.setObject(idx++, qv);
                        ps.setInt(idx, n);
                        try (ResultSet rs = ps.executeQuery()) {
                            int rank = 1;
                            while (rs.next()) {
                                MemoryHit hit = toHit(rs);
                                addRrf(rrf, byId, hit, rank++);
                            }
                        }
                    }
                }
            }
            // sparse 关键词路：与 dense 各自独立取 top-N，随后 RRF 融合（不再「dense 兜底丢弃 sparse」）
            PGsparsevec qs = toPGsparse(sparseBM25Encoder.encode(query));
            if (qs != null) {
                String filterSql = buildFilterSql(filter);
                try (PreparedStatement ps = conn.prepareStatement("""
                        SELECT record_id, content, type, priority, scene_name,
                               source_message_ids, sparse <#> ? AS dist
                        FROM l1_records
                        WHERE workspace_id = ? AND sparse IS NOT NULL""" + filterSql + """
                        ORDER BY sparse <#> ? LIMIT ?
                        """)) {
                    int idx = 1;
                    ps.setObject(idx++, qs);
                    ps.setString(idx++, workspaceId);
                    idx = bindFilter(ps, idx, filter);
                    ps.setObject(idx++, qs);
                    ps.setInt(idx, n);
                    try (ResultSet rs = ps.executeQuery()) {
                        int rank = 1;
                        while (rs.next()) {
                            MemoryHit hit = toHit(rs);
                            addRrf(rrf, byId, hit, rank++);
                        }
                    }
                }
            }
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] search 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
        // 按 RRF 融合分降序，取前 n（byId: recordId -> MemoryHit）
        List<MemoryHit> result = byId.keySet().stream()
                .sorted((a, b) -> Double.compare(rrf.getOrDefault(b, 0d), rrf.getOrDefault(a, 0d)))
                .map(byId::get)
                .collect(java.util.stream.Collectors.toList());
        if (result.size() > n) {
            result = new ArrayList<>(result.subList(0, n));
        }
        return result;
    }

    /**
     * RRF 融合：把一条命中的排名累加到融合分（1/(60+rank)），并按 recordId 去重。
     * 首次出现时登记到 {@code byId}（保序），重复出现仅累加融合分。
     */
    private void addRrf(Map<String, Double> rrf, java.util.LinkedHashMap<String, MemoryHit> byId,
                        MemoryHit hit, int rank) {
        if (hit.recordId() == null) {
            return;
        }
        rrf.merge(hit.recordId(), 1d / (60 + rank), Double::sum);
        byId.putIfAbsent(hit.recordId(), hit);
    }

    private String buildFilterSql(MemorySearchFilter filter) {
        StringBuilder sb = new StringBuilder();
        if (filter.hasType()) {
            sb.append(" AND type = ?");
        }
        if (filter.hasSceneName()) {
            sb.append(" AND scene_name = ?");
        }
        return sb.toString();
    }

    private int bindFilter(PreparedStatement ps, int idx, MemorySearchFilter filter) throws SQLException {
        if (filter.hasType()) {
            ps.setString(idx++, filter.type());
        }
        if (filter.hasSceneName()) {
            ps.setString(idx++, filter.sceneName());
        }
        return idx;
    }

    @Override
    public void deleteByWorkspace(String workspaceId, String memoryType) {
        Connection conn = getConnection();
        if (conn == null || workspaceId == null) {
            return;
        }
        String sql = "DELETE FROM l1_records WHERE workspace_id = ?"
                + (memoryType != null ? " AND type = ?" : "");
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, workspaceId);
            if (memoryType != null) {
                ps.setString(2, memoryType);
            }
            ps.executeUpdate();
        } catch (SQLException e) {
            log.warn("[MemoryCore][PgVector] deleteByWorkspace 失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    @Override
    public void closeWorkspace(String workspaceId) {
        // 单库连接集中管理，不随 workspace 关闭；P6 Reclaimer 无 per-workspace 连接可关
    }

    // ─────────────────────────── 工具方法 ───────────────────────────

    private PGvector toPGvector(float[] dense) {
        if (dense == null || dense.length == 0) {
            return null;
        }
        return new PGvector(dense);
    }

    /**
     * Sparse 转 PGsparsevec：SparseVector{词->权重} → Map<Integer,Float>。
     * 词项 stable hash 后取模固定维度 {@link #SPARSE_DIM}，
     * 保证 index 落在 [0, SPARSE_DIM) 不越界；写入/查询两侧一致。
     */
    private PGsparsevec toPGsparse(SparseVector sparse) {
        if (sparse == null || sparse.isEmpty()) {
            return null;
        }
        Map<Integer, Float> converted = new HashMap<>();
        for (Map.Entry<String, Float> e : sparse.weights().entrySet()) {
            converted.put(hashIndex(e.getKey()), e.getValue());
        }
        return new PGsparsevec(converted, SPARSE_DIM);
    }

    /** 词项稳定 hash → 稀疏下标（非负，取模 SPARSE_DIM 保出界安全）。 */
    private int hashIndex(String token) {
        return (token.hashCode() & 0x7fffffff) % SPARSE_DIM;
    }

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

    private MemoryHit toHit(ResultSet rs) throws SQLException {
        return new MemoryHit(
                rs.getString("record_id"),
                rs.getString("content"),
                rs.getString("type"),
                rs.getInt("priority"),
                rs.getString("scene_name"),
                parseList(rs.getString("source_message_ids")),
                rs.getDouble("dist"));
    }

    private List<String> parseList(String json) {
        if (json == null || json.isBlank() || "[]".equals(json)) {
            return List.of();
        }
        try {
            return JSON.parseArray(json, String.class);
        } catch (Exception e) {
            return List.of();
        }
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

    private List<String> splitTokens(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String[] raw = query.trim().split("[\\s\\p{Punct}]+");
        List<String> tokens = new ArrayList<>();
        for (String t : raw) {
            if (!t.isBlank()) {
                tokens.add(t);
            }
        }
        return tokens;
    }
}