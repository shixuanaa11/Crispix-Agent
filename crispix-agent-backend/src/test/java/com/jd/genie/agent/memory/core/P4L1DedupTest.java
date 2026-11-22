package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.record.L1Deduper;
import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.record.SqliteMemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4-A3 验证：L1 去重落地能力（store fallback / update / merge / delete + FTS 同步）。
 * （LLM 四分类决策本身依赖真实模型；这里覆盖无候选时的 store 路径与所有落地原语。）
 */
class P4L1DedupTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;
    private MemoryRecordStore recordStore;
    private L1Deduper deduper;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-dedup");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-dedup");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
        recordStore = new SqliteMemoryRecordStore(store, new MemoryFileStore(storage));
        // memoryLlmClient 传 null：无候选路径不触发 LLM
        deduper = new L1Deduper(null, recordStore, store);
    }

    @Test
    void store_whenNoCandidate() {
        String ws = "dedup-store";
        long now = System.currentTimeMillis();
        L1Deduper.ActionResult r = deduper.process(
                ws, "l1_x", "用户（李老板）是天猫手机壳卖家，偏好暖色简约风", "persona", 85,
                "sc1", "conv1", List.of("l0_1"), List.of());
        assertEquals("store", r.action());
        assertEquals(1, r.affectedRecords());
        assertEquals(1, store.countL1(ws));
        // 可被 FTS 检索到
        assertFalse(store.searchL1(ws, "手机壳", 5).isEmpty());
        System.out.println("dedup store OK");
    }

    @Test
    void updateL1_rebuildsFts() {
        String ws = "dedup-update";
        store.init(ws);
        long now = System.currentTimeMillis();
        String insertedId = store.insertL1(ws, new MemoryRecordEntry(
                "l1_a", "旧记忆：用户喜欢蓝色", "persona", 60,
                "sc1", "conv1", List.of(), List.of(), now, now));
        assertNotNull(insertedId, "insertL1 应返回 record_id");
        boolean ok = store.updateL1(ws, "l1_a", "新记忆：用户喜欢绿色配色", "persona", 90, List.of("l0_2"));
        assertTrue(ok, "updateL1 失败, insertId=" + insertedId + ", countL1=" + store.countL1(ws));
        List<MemoryRecordEntry> green = store.searchL1(ws, "绿色", 5);
        List<MemoryRecordEntry> blue = store.searchL1(ws, "蓝色", 5);
        // FTS 已重建：旧词不再命中，新词命中
        assertTrue(green.stream().anyMatch(r -> r.recordId().equals("l1_a")),
                "绿色应命中 l1_a, 实际=" + green);
        assertTrue(blue.stream().noneMatch(r -> r.recordId().equals("l1_a")),
                "update 后 FTS 应重建，旧内容不再命中, 蓝色检索=" + blue);
        System.out.println("dedup update OK");
    }

    @Test
    void mergeL1_combinesAndDeletesOthers() {
        String ws = "dedup-merge";
        store.init(ws);
        long now = System.currentTimeMillis();
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_a", "用户偏好暖色简约风", "persona", 80,
                "sc1", "conv1", List.of(), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_b", "用户喜欢暖色调设计", "persona", 75,
                "sc1", "conv1", List.of(), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_c", "用户是手机壳卖家", "persona", 85,
                "sc1", "conv1", List.of(), List.of(), now, now));

        boolean ok = store.mergeL1(ws, "l1_a", List.of("l1_b", "l1_c"),
                "用户是手机壳卖家，偏好暖色简约风设计", "persona", 88,
                List.of("2026-07-01T10:00:00Z"));
        assertTrue(ok);
        assertEquals(1, store.countL1(ws), "merge 后应只剩 1 条");
        // 合并后的内容可检索
        List<MemoryRecordEntry> hit = store.searchL1(ws, "暖色简约", 5);
        assertFalse(hit.isEmpty());
        assertEquals("l1_a", hit.get(0).recordId());
        assertTrue(hit.get(0).content().contains("手机壳卖家"));
        System.out.println("dedup merge OK: " + hit.get(0).content());
    }

    @Test
    void deleteL1_removesFts() {
        String ws = "dedup-delete";
        store.init(ws);
        long now = System.currentTimeMillis();
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_d", "临时记忆将被删除", "episodic", 70,
                "sc1", "conv1", List.of(), List.of(), now, now));
        assertFalse(store.searchL1(ws, "临时记忆", 5).isEmpty());
        assertTrue(store.deleteL1(ws, "l1_d"));
        assertEquals(0, store.countL1(ws));
        assertTrue(store.searchL1(ws, "临时记忆", 5).isEmpty(), "删除后 FTS 不应命中");
        System.out.println("dedup delete OK");
    }
}
