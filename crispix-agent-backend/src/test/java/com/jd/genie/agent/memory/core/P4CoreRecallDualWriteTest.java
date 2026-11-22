package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.recall.AutoRecall;
import com.jd.genie.agent.memory.core.record.L0Recorder;
import com.jd.genie.agent.memory.core.store.MemoryFileStore;
import com.jd.genie.agent.memory.core.store.model.MemoryRecordEntry;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.record.SqliteMemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.SqliteMemoryStore;
import com.jd.genie.agent.storage.LocalStorageTemplate;
import com.jd.genie.config.AgentWorkspaceProperties;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P4 验收补充：AutoRecall 召回（②）与 L0 双写计数一致（⑤）。
 */
class P4CoreRecallDualWriteTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;
    private AutoRecall recall;
    private L0Recorder recorder;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-recall");
        storage = new LocalStorageTemplate(props);
        // 清理上次运行的残留（memory.db / jsonl 持久化文件）
        Path root = java.nio.file.Paths.get("target/smoke-ws-recall");
        if (java.nio.file.Files.exists(root)) {
            try (var paths = java.nio.file.Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
        MemoryRecordStore recordStore = new SqliteMemoryRecordStore(store, new MemoryFileStore(storage));
        recall = new AutoRecall(store, recordStore, new GenieConfig());
        recorder = new L0Recorder(recordStore);
    }

    @Test
    void autoRecall_containsPersonaAndEpisodicAndInstruction() {
        String ws = "recall-conv";
        store.init(ws);
        long now = System.currentTimeMillis();
        store.insertL1(ws, new MemoryRecordEntry(
                "r1", "用户（李老板）是天猫手机壳卖家，偏好暖色简约风", "persona", 85,
                "sc1", "conv1", List.of(), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "r2", "用户要求 AI 出主图时必须带尺寸标注", "instruction", 95,
                "sc1", "conv1", List.of(), List.of(), now, now));
        store.insertL1(ws, new MemoryRecordEntry(
                "r3", "用户（李老板）在 2026-07-30 确认了主图方案 v3 定稿", "episodic", 90,
                "sc1", "conv1", List.of(), List.of(), now, now));

        String recalled = recall.recall(ws, "手机壳 主图 尺寸");
        assertNotNull(recalled);
        assertFalse(recalled.isBlank(), "召回不应为空");
        assertTrue(recalled.contains("[persona]"), "应含 persona 类型记忆: " + recalled);
        assertTrue(recalled.contains("[instruction]"), "应含 instruction 类型记忆: " + recalled);
        assertTrue(recalled.contains("[episodic]"), "应含 episodic 类型记忆: " + recalled);
        System.out.println("AutoRecall OK:\n" + recalled);
    }

    @Test
    void l0DualWrite_jsonlLineCountEqualsSqliteCount() throws Exception {
        String ws = "dualwrite-conv";
        recorder.record(ws, "sess-1", "conv1", "user", "用户问：帮我设计手机壳主图");
        recorder.record(ws, "sess-1", "conv1", "assistant", "好的，请确认主图尺寸");

        int sqliteCount = store.countL0(ws);
        Path jsonl = storage.resolve(ws,
                ".memory/memory-core/conversations/" + LocalDate.now() + ".jsonl");
        long jsonlLines = Files.exists(jsonl) ? Files.lines(jsonl).count() : 0;

        assertEquals(2, sqliteCount, "SQLite 应有 2 条 L0");
        assertEquals(sqliteCount, jsonlLines,
                "验收⑤: JSONL 行数 = SQLite 新增 l0 行数");
        System.out.println("L0 双写 OK: sqlite=" + sqliteCount + " jsonlLines=" + jsonlLines);
    }
}
