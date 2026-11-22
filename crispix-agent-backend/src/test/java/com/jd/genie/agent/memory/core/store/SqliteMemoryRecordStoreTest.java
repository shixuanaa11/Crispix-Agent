package com.jd.genie.agent.memory.core.store;

import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.SqliteMemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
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
 * 验证 sqlite 模式下 L1 JSONL 双写（对齐腾讯 memory.db + records JSONL）。
 */
class SqliteMemoryRecordStoreTest {

    private MemoryFileStore fileStore;
    private SqliteMemoryStore sqliteMemoryStore;
    private SqliteMemoryRecordStore recordStore;

    @BeforeEach
    void setUp() throws Exception {
        AgentWorkspaceProperties props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-sqlite-repo");
        LocalStorageTemplate storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-sqlite-repo");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        fileStore = new MemoryFileStore(storage);
        sqliteMemoryStore = new SqliteMemoryStore(storage);
        recordStore = new SqliteMemoryRecordStore(sqliteMemoryStore, fileStore);
    }

    @AfterEach
    void tearDown() throws Exception {
        Path root = Path.of("target/smoke-ws-sqlite-repo");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void l1DualWrite_insertUpdateDeleteMerge() {
        String ws = "ws-l1-dual";
        long now = System.currentTimeMillis();

        String id = recordStore.insertL1(ws, new MemoryRecordEntry(
                "l1_a", "用户偏好暖色", "persona", 60, "sc1", "c1", List.of(), List.of(), now, now));
        assertEquals("l1_a", id);
        assertEquals(1, recordStore.countL1(ws));
        assertEquals(1, fileStore.countL1(ws));

        assertTrue(recordStore.updateL1(ws, "l1_a", "用户偏好暖色极简风", "persona", 90, List.of("l0_2")));
        MemoryRecordEntry jsonl = fileStore.findL1ById(ws, "l1_a");
        assertEquals("用户偏好暖色极简风", jsonl.content());
        assertEquals(90, jsonl.priority());

        recordStore.insertL1(ws, new MemoryRecordEntry(
                "l1_b", "用户喜欢暖色调设计", "persona", 70, "sc1", "c1", List.of(), List.of(), now, now));
        assertTrue(recordStore.mergeL1(ws, "l1_a", List.of("l1_b"),
                "用户偏好暖色极简风设计", "persona", 95, List.of("2026-08-01T10:00:00Z")));
        assertEquals(1, fileStore.countL1(ws));
        assertNull(fileStore.findL1ById(ws, "l1_b"));

        assertTrue(recordStore.deleteL1(ws, "l1_a"));
        assertEquals(0, recordStore.countL1(ws));
        assertEquals(0, fileStore.countL1(ws));
        System.out.println("SqliteMemoryRecordStore L1 JSONL 双写 OK");
    }
}
