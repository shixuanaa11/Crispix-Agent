package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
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
 * P0 回归防护：SqliteMemoryStore per-workspace 隔离（v7 §1.2 memory-core 按 userId 隔离）。
 *
 * <p>旧实现是全局单连接，第二个 workspace 的 init() 直接 return，所有读写落在第一个用户的
 * memory.db 上 → 多用户串库。本测试验证两个 workspace 的 L0/L1 数据互不可见，
 * 防止「Map&lt;workspaceId, Connection&gt;」重构未来回归。
 */
class SqliteMemoryStoreIsolationTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-isolation");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-isolation");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
    }

    @Test
    void twoWorkspaces_doNotLeakAcrossDatabases() {
        String userA = "u-userA";
        String userB = "u-userB";
        long now = System.currentTimeMillis();

        // 用户 A 写入 L0 + L1
        store.upsertL0(userA, new MemoryL0Conversation(
                "a_l0", "sessA", "user", "用户A 的手机壳主图偏好暖色", "convA", now));
        store.insertL1(userA, new MemoryRecordEntry(
                "a_l1", "用户A 喜欢暖色简约风", "persona", 85,
                "scA", "convA", List.of(), List.of(), now, now));

        // 用户 B 写入 L0 + L1
        store.upsertL0(userB, new MemoryL0Conversation(
                "b_l0", "sessB", "user", "用户B 的笔记本参数需求", "convB", now));
        store.insertL1(userB, new MemoryRecordEntry(
                "b_l1", "用户B 需要 i7 处理器 16G 内存", "persona", 90,
                "scB", "convB", List.of(), List.of(), now, now));

        // 计数隔离：各自的库只统计自己的数据
        assertEquals(1, store.countL0(userA), "用户A 的 L0 行数应只含自身");
        assertEquals(1, store.countL0(userB), "用户B 的 L0 行数应只含自身");
        assertEquals(1, store.countL1(userA), "用户A 的 L1 行数应只含自身");
        assertEquals(1, store.countL1(userB), "用户B 的 L1 行数应只含自身");

        // 检索隔离：A 检不到 B 的记忆，反之亦然
        List<MemoryRecordEntry> aSearchB = store.searchL1(userA, "i7 16G", 5);
        assertTrue(aSearchB.isEmpty(), "用户A 检索不应命中用户B 的记忆");
        List<MemoryRecordEntry> bSearchA = store.searchL1(userB, "手机壳 暖色", 5);
        assertTrue(bSearchA.isEmpty(), "用户B 检索不应命中用户A 的记忆");

        // 各自命中自己的记忆
        assertFalse(store.searchL1(userA, "手机壳 暖色", 5).isEmpty(), "用户A 应命中自己的记忆");
        assertFalse(store.searchL1(userB, "i7 16G", 5).isEmpty(), "用户B 应命中自己的记忆");

        System.out.println("P0 隔离 OK: 两个 workspace 的 memory.db 互不串扰");
    }

    @Test
    void sameWorkspace_connectsAcrossInvocations() {
        String ws = "same-ws";
        long now = System.currentTimeMillis();
        store.upsertL0(ws, new MemoryL0Conversation(
                "s1", "sess", "user", "第一条消息", "conv", now));
        store.upsertL0(ws, new MemoryL0Conversation(
                "s2", "sess", "user", "第二条消息", "conv", now + 1));
        assertEquals(2, store.countL0(ws), "同一 workspace 多次调用应共用连接");
        assertEquals(2, store.listL0After(ws, 0, 10).size());
    }
}
