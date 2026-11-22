package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 抽象层契约测试：{@link SqliteMemoryStore} 作为 {@link MemoryVectorStore} 实现，
 * 验证检索层门面（provider / upsert / search / searchKeyword / deleteByWorkspace / closeWorkspace）
 * 行为正确，为后续 {@code VikingDbMemoryStore} 提供行为基准（双实现契约一致）。
 */
class MemoryVectorStoreContractTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-vector-contract");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-vector-contract");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
    }

    @Test
    void provider_returnsSqlite() {
        assertEquals("sqlite", ((MemoryVectorStore) store).provider());
    }

    @Test
    void upsertAndSearch_roundTrip() {
        String ws = "ws-contract";
        String id = ((MemoryVectorStore) store).upsert(ws, "persona",
                "用户偏好暖色简约风手机壳", Map.of(
                        "recordId", "l1_p1", "priority", 85, "sceneName", "手机壳主图",
                        "sourceMessageIds", List.of("msg_001"), "timestamps", List.of("t1")));
        assertEquals("l1_p1", id);

        List<MemoryHit> hits = ((MemoryVectorStore) store).search(ws, "暖色 手机壳", 5);
        assertFalse(hits.isEmpty(), "混合检索应命中已写入记忆");
        MemoryHit hit = hits.get(0);
        assertEquals("persona", hit.type());
        assertEquals(85, hit.priority());
        assertEquals(List.of("msg_001"), hit.sourceMessageIds());

        // FTS trigram 需 ≥3 字符，安全断言用 LIKE 兜底路径
        assertTrue(store.searchL1(ws, "简约", 5).stream().anyMatch(r -> r.recordId().equals("l1_p1")));
    }

    @Test
    void searchKeyword_sameAsSearch_forSqlite() {
        String ws = "ws-kw";
        ((MemoryVectorStore) store).upsert(ws, "episodic", "笔记本需要 i7 处理器 16G 内存", Map.of("recordId", "l1_e1"));
        List<MemoryHit> a = ((MemoryVectorStore) store).search(ws, "i7 16G", 5);
        List<MemoryHit> b = ((MemoryVectorStore) store).searchKeyword(ws, "i7 16G", 5);
        assertEquals(a.size(), b.size(), "本地实现关键词单路与混合一致");
        assertTrue(a.stream().anyMatch(h -> h.recordId().equals("l1_e1")));
    }

    @Test
    void deleteByWorkspace_removesRecords() {
        String ws = "ws-del";
        ((MemoryVectorStore) store).upsert(ws, "persona", "记忆A", Map.of("recordId", "l1_a"));
        ((MemoryVectorStore) store).upsert(ws, "episodic", "记忆B", Map.of("recordId", "l1_b"));

        ((MemoryVectorStore) store).deleteByWorkspace(ws, "persona");
        assertTrue(store.searchL1(ws, "记忆A", 5).isEmpty());
        assertFalse(store.searchL1(ws, "记忆B", 5).isEmpty());

        ((MemoryVectorStore) store).deleteByWorkspace(ws, null);
        assertTrue(store.searchL1(ws, "记忆B", 5).isEmpty());
    }

    @Test
    void closeWorkspace_idempotent() {
        String ws = "ws-close";
        ((MemoryVectorStore) store).upsert(ws, "persona", "记忆", Map.of("recordId", "l1_c"));
        ((MemoryVectorStore) store).closeWorkspace(ws);
        // 关闭后重新 init 再写入仍可用（懒加载重建连接）
        store.init(ws);
        assertEquals(1, store.countL1(ws), "关闭后可重建连接");
    }
}