package com.jd.genie.agent.memory.core.store;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3 验证：MemoryFileStore 的 conversations/records JSONL 读写 + 简单查库。
 */
class MemoryFileStoreTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private MemoryFileStore fileStore;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-file");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-file");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        fileStore = new MemoryFileStore(storage);
    }

    @AfterEach
    void tearDown() throws Exception {
        Path root = Path.of("target/smoke-ws-file");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void appendListL0_roundTrip() {
        String ws = "ws-l0";
        assertTrue(fileStore.appendL0(ws, l0("m1", "sess-1", "user", "你好，帮我设计手机壳", "c1", 1000)));
        assertTrue(fileStore.appendL0(ws, l0("m2", "sess-1", "assistant", "好的", "c1", 2000)));

        List<MemoryL0Conversation> all = fileStore.listL0(ws);
        assertEquals(2, all.size());
        assertEquals("m1", all.get(0).recordId());
        assertEquals("你好，帮我设计手机壳", all.get(0).messageText());
        assertEquals(2, fileStore.countL0(ws));
        assertEquals(1, fileStore.countL0BySessionAndRole(ws, "sess-1", "user"));
        System.out.println("MemoryFileStore L0 读写 OK");
    }

    @Test
    void listL0After_cursor_incremental() {
        String ws = "ws-cursor";
        fileStore.appendL0(ws, l0("m1", "s", "user", "a", "c", 100));
        fileStore.appendL0(ws, l0("m2", "s", "user", "b", "c", 200));
        fileStore.appendL0(ws, l0("m3", "s", "assistant", "c", "c", 300));

        List<MemoryL0Conversation> after200 = fileStore.listL0After(ws, 200, 0);
        assertEquals(1, after200.size());
        assertEquals("m3", after200.get(0).recordId());

        List<MemoryL0Conversation> limited = fileStore.listL0After(ws, 0, 2);
        assertEquals(2, limited.size());
        System.out.println("MemoryFileStore L0 游标增量 OK");
    }

    @Test
    void listRecentL0_lastN() {
        String ws = "ws-recent";
        fileStore.appendL0(ws, l0("m1", "s", "user", "a", "c", 100));
        fileStore.appendL0(ws, l0("m2", "s", "user", "b", "c", 200));
        fileStore.appendL0(ws, l0("m3", "s", "user", "c", "c", 300));

        List<MemoryL0Conversation> recent2 = fileStore.listRecentL0(ws, 2);
        assertEquals(2, recent2.size());
        assertEquals("m2", recent2.get(0).recordId());
        assertEquals("m3", recent2.get(1).recordId());
        System.out.println("MemoryFileStore L0 最近 N 条 OK");
    }

    @Test
    void appendListL1_byTypeAndFindById() {
        String ws = "ws-l1";
        long now = System.currentTimeMillis();
        assertTrue(fileStore.appendL1(ws, rec("r1", "用户偏好暖色", "persona", 85, "sc1", "c1", now)));
        assertTrue(fileStore.appendL1(ws, rec("r2", "用户是手机壳卖家", "persona", 80, "sc1", "c1", now)));
        assertTrue(fileStore.appendL1(ws, rec("r3", "完成了主图方案", "episodic", 90, "sc1", "c1", now)));

        assertEquals(3, fileStore.countL1(ws));
        List<MemoryRecordEntry> personas = fileStore.listByType(ws, "persona", 0);
        assertEquals(2, personas.size());
        MemoryRecordEntry found = fileStore.findL1ById(ws, "r3");
        assertNotNull(found);
        assertEquals("完成了主图方案", found.content());
        assertNull(fileStore.findL1ById(ws, "nonexist"));
        System.out.println("MemoryFileStore L1 读写/过滤/反查 OK");
    }

    @Test
    void rewriteL1_updateAndDelete() {
        String ws = "ws-rewrite";
        long now = System.currentTimeMillis();
        fileStore.appendL1(ws, rec("r1", "旧内容", "persona", 60, "sc1", "c1", now));
        fileStore.appendL1(ws, rec("r2", "另一条", "episodic", 70, "sc1", "c1", now));

        // update：替换 r1
        MemoryRecordEntry updated = new MemoryRecordEntry(
                "r1", "新内容", "persona", 90, "sc1", "c1", List.of(), List.of(), now, now + 1);
        assertTrue(fileStore.rewriteL1(ws, "r1", updated));
        MemoryRecordEntry afterUpdate = fileStore.findL1ById(ws, "r1");
        assertEquals("新内容", afterUpdate.content());
        assertEquals(90, afterUpdate.priority());
        assertEquals(2, fileStore.countL1(ws));

        // delete：移除 r2
        assertTrue(fileStore.rewriteL1(ws, "r2", null));
        assertNull(fileStore.findL1ById(ws, "r2"));
        assertEquals(1, fileStore.countL1(ws));
        System.out.println("MemoryFileStore L1 重写/删除 OK");
    }

    private MemoryL0Conversation l0(String recordId, String sessionKey, String role,
                                                String text, String conversationId, long ts) {
        return new MemoryL0Conversation(recordId, sessionKey, role, text, conversationId, ts);
    }

    private MemoryRecordEntry rec(String recordId, String content, String type, int priority,
                                               String sceneName, String conversationId, long now) {
        return new MemoryRecordEntry(
                recordId, content, type, priority, sceneName, conversationId,
                List.of("l0_1"), List.of("2026-08-01T10:00:00Z"), now, now);
    }
}