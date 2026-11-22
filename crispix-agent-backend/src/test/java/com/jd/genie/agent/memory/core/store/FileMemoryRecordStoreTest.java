package com.jd.genie.agent.memory.core.store;

import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.FileMemoryRecordStore;
import com.jd.genie.agent.memory.vector.sparse.SparseBM25Encoder;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3 验证：FileMemoryRecordStore（线上模式数据本体）的 L0/L1 增删改查 + L0 关键词回退。
 */
class FileMemoryRecordStoreTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private MemoryFileStore fileStore;
    private FileMemoryRecordStore recordStore;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-filerepo");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-filerepo");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        fileStore = new MemoryFileStore(storage);
        GenieConfig genieConfig = new GenieConfig();
        org.springframework.test.util.ReflectionTestUtils.setField(genieConfig, "memoryVectorProvider", "vikingdb");
        SparseBM25Encoder sparseBM25 = new SparseBM25Encoder(genieConfig);
        recordStore = new FileMemoryRecordStore(fileStore, sparseBM25, genieConfig);
    }

    @AfterEach
    void tearDown() throws Exception {
        Path root = Path.of("target/smoke-ws-filerepo");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    void provider_isVikingdb() {
        assertEquals("vikingdb", recordStore.provider());
        System.out.println("FileMemoryRecordStore provider OK");
    }

    @Test
    void l0UpsertAndQuery() {
        String ws = "ws-q";
        recordStore.upsertL0(ws, new MemoryL0Conversation(
                "m1", "sess-1", "user", "用户希望手机壳用暖色简约风", "c1", 1000));
        recordStore.upsertL0(ws, new MemoryL0Conversation(
                "m2", "sess-1", "assistant", "好的", "c1", 2000));

        assertEquals(2, recordStore.countL0(ws));
        assertEquals(1, recordStore.countL0BySessionAndRole(ws, "sess-1", "user"));
        assertEquals(1, recordStore.listL0After(ws, 1000, 0).size());

        // L0 关键词回退（大小写不敏感子串）
        List<MemoryL0Conversation> hits = recordStore.searchL0(ws, "暖色", 5);
        assertEquals(1, hits.size());
        assertEquals("m1", hits.get(0).recordId());
        System.out.println("FileMemoryRecordStore L0 查询/回退 OK");
    }

    @Test
    void l0Search_bm25RanksByRelevance() {
        String ws = "ws-bm25";
        // 与查询词"暖色手机壳"相关度不同的若干条：命中词更多/更关键的应排前，完全不命中的被过滤
        recordStore.upsertL0(ws, new MemoryL0Conversation(
                "low", "sess-1", "user", "用户今天心情不错，聊了天气", "c1", 100));
        recordStore.upsertL0(ws, new MemoryL0Conversation(
                "mid", "sess-1", "user", "用户想买一个手机壳", "c1", 200));
        recordStore.upsertL0(ws, new MemoryL0Conversation(
                "high", "sess-1", "user", "用户希望手机壳主图用暖色简约风", "c1", 300));

        List<MemoryL0Conversation> hits = recordStore.searchL0(ws, "暖色手机壳", 3);
        // 命中词更多/更相关的排前；与查询词完全无关的 low 被 BM25 过滤
        assertEquals(2, hits.size(), "应命中含查询词的 2 条: " + hits);
        assertEquals("high", hits.get(0).recordId(), "同时含暖色+手机壳的 high 应排第一");
        assertEquals("mid", hits.get(1).recordId(), "仅含手机壳的 mid 应排第二");
        System.out.println("FileMemoryRecordStore L0 BM25 排序 OK");
    }

    @Test
    void l1InsertUpdateDeleteMerge() {
        String ws = "ws-l1";
        long now = System.currentTimeMillis();
        // insert
        String id = recordStore.insertL1(ws, new MemoryRecordEntry(
                "l1_a", "用户偏好暖色", "persona", 60, "sc1", "c1", List.of(), List.of(), now, now));
        assertEquals("l1_a", id);
        assertEquals(1, recordStore.countL1(ws));

        // update
        assertTrue(recordStore.updateL1(ws, "l1_a", "用户偏好暖色极简风", "persona", 90, List.of("l0_2")));
        MemoryRecordEntry afterUpdate = fileStore.findL1ById(ws, "l1_a");
        assertEquals("用户偏好暖色极简风", afterUpdate.content());
        assertEquals(90, afterUpdate.priority());

        // insert 第二条 + merge
        recordStore.insertL1(ws, new MemoryRecordEntry(
                "l1_b", "用户喜欢暖色调设计", "persona", 70, "sc1", "c1", List.of(), List.of(), now, now));
        assertTrue(recordStore.mergeL1(ws, "l1_a", List.of("l1_b"),
                "用户偏好暖色极简风设计", "persona", 95, List.of("2026-08-01T10:00:00Z")));
        assertEquals(1, recordStore.countL1(ws), "merge 后应只剩主记忆");
        MemoryRecordEntry merged = fileStore.findL1ById(ws, "l1_a");
        assertEquals("用户偏好暖色极简风设计", merged.content());
        assertNull(fileStore.findL1ById(ws, "l1_b"));

        // delete
        assertTrue(recordStore.deleteL1(ws, "l1_a"));
        assertEquals(0, recordStore.countL1(ws));
        System.out.println("FileMemoryRecordStore L1 增删改合并 OK");
    }

    @Test
    void listByType_filters() {
        String ws = "ws-type";
        long now = System.currentTimeMillis();
        recordStore.insertL1(ws, new MemoryRecordEntry(
                "p1", "画像A", "persona", 85, "sc1", "c1", List.of(), List.of(), now, now));
        recordStore.insertL1(ws, new MemoryRecordEntry(
                "e1", "事件A", "episodic", 80, "sc1", "c1", List.of(), List.of(), now, now));

        List<MemoryRecordEntry> personas = recordStore.listByType(ws, "persona", 0);
        assertEquals(1, personas.size());
        assertEquals("p1", personas.get(0).recordId());
        System.out.println("FileMemoryRecordStore listByType OK");
    }
}