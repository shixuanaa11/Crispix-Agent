package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 SqliteMemoryStore 链路验证（FTS trigram + LIKE 兜底 + L0 双写）。
 */
class SqliteMemoryStoreManualTest {

    @Test
    void fullChain() {
        // 清理上次运行残留（memory.db 持久化文件）
        java.nio.file.Path root = java.nio.file.Paths.get("target/smoke-ws-test");
        if (java.nio.file.Files.exists(root)) {
            try (var paths = java.nio.file.Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (Exception ignored) {
            }
        }

        AgentWorkspaceProperties props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-test");
        LocalStorageTemplate storage = new LocalStorageTemplate(props);
        SqliteMemoryStore store = new SqliteMemoryStore(storage);

        String ws = "smoke-conv-2";
        store.init(ws);

        store.upsertL0(ws, new MemoryL0Conversation(
                "l0_1", ws, "user", "用户（李老板）是天猫手机壳卖家，偏好暖色简约风", "conv1", 1));
        store.upsertL0(ws, new MemoryL0Conversation(
                "l0_2", ws, "assistant", "已经确认主图尺寸 800x800 JPG", "conv1", 2));
        assertEquals(2, store.countL0(ws));

        long now = System.currentTimeMillis();
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_a", "用户（李老板）是天猫手机壳卖家，偏好暖色简约风", "persona", 85,
                "sc1", "conv1", List.of("l0_1"), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_b", "用户要求 AI 以后出主图时必须带尺寸标注", "instruction", 95,
                "sc1", "conv1", List.of("l0_2"), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "l1_c", "用户（李老板）在 2026-07-30 确认了主图方案 v3 定稿", "episodic", 90,
                "sc1", "conv1", List.of("l0_2"), List.of(), now, now));
        assertEquals(3, store.countL1(ws));

        // FTS trigram：3 字词命中
        List<MemoryRecordEntry> byPhone = store.searchL1(ws, "手机壳", 5);
        assertFalse(byPhone.isEmpty(), "FTS trigram 应命中 手机壳");
        assertTrue(byPhone.stream().anyMatch(r -> r.recordId().equals("l1_a")));

        // LIKE 兜底：2 字词命中
        List<MemoryRecordEntry> byMain = store.searchL1(ws, "主图", 5);
        assertFalse(byMain.isEmpty(), "LIKE 兜底应命中 主图");
        assertTrue(byMain.stream().anyMatch(r -> r.recordId().equals("l1_b"))
                && byMain.stream().anyMatch(r -> r.recordId().equals("l1_c")));

        // L0 检索
        List<MemoryL0Conversation> l0 = store.searchL0(ws, "尺寸", 5);
        assertFalse(l0.isEmpty(), "L0 检索应命中 尺寸");

        System.out.println("P4 SqliteMemoryStore chain OK: l0=" + store.countL0(ws) + " l1=" + store.countL1(ws));
    }
}
