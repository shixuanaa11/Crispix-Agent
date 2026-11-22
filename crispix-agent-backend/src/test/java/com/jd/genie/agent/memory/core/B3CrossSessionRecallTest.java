package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.record.L0Recorder;
import com.jd.genie.agent.memory.core.recall.AutoRecall;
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
 * B3 验证（验收②）：第二 session 跨会话召回。
 *
 * <p>模拟两个不同 session 共用同一 userId（memory-core workspaceId=userId，v7 §1.2）：
 * <ol>
 *   <li><b>Session1</b>：L0 消息 → 直接写入 L1 记忆（模拟 L1 抽取结果，persona/episodic/instruction 三类）；</li>
 *   <li><b>Session2</b>：以同 userId 召回，AutoRecall 应命中 Session1 产出的记忆（不读 fact_card）。</li>
 * </ol>
 *
 * <p>真实场景中 L1 由 LLM 抽取、L2/L3 由 LLM 整合，本测试聚焦<b>存储层跨会话隔离键语义</b>，
 * 用「写 L1 记忆 + 召回」验证 core 层无需 LLM 即可完成的跨会话共享链路。
 */
class B3CrossSessionRecallTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;
    private MemoryRecordStore recordStore;
    private L0Recorder recorder;
    private AutoRecall recall;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-b3");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-b3");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
        recordStore = new SqliteMemoryRecordStore(store, new MemoryFileStore(storage));
        recorder = new L0Recorder(recordStore);
        recall = new AutoRecall(store, recordStore, new GenieConfig());
    }

    @Test
    void session2_recallsMemoriesProducedBySession1() throws Exception {
        // memory-core 隔离键 = userId（跨会话共享）
        String userId = "u-b3-001";

        // ── Session 1：同一 userId 下的 sessionA 写入 L0 + L1 记忆 ──
        store.init(userId);
        recorder.record(userId, "sessionA", "conv-1", "user",
                "用户（李老板）要求手机壳主图用暖色简约风，且必须带尺寸标注");
        recorder.record(userId, "sessionA", "conv-1", "assistant",
                "好的，我会按暖色简约风设计并标注尺寸");

        long now = System.currentTimeMillis();
        // 模拟 Session1 L1 抽取产出（真实场景由 LLM 完成）
        store.insertL1(userId, new MemoryRecordEntry(
                "s1-persona", "用户（李老板）是天猫手机壳卖家，偏好暖色简约风", "persona", 85,
                "手机壳设计", "conv-1", List.of(), List.of(), now, now));
        store.insertL1(userId, new MemoryRecordEntry(
                "s1-instruction", "用户要求 AI 出主图时必须带尺寸标注", "instruction", 95,
                "手机壳设计", "conv-1", List.of(), List.of(), now, now));
        store.insertL1(userId, new MemoryRecordEntry(
                "s1-episodic", "用户（李老板）在 2026-07-30 确认了主图方案 v3 定稿", "episodic", 90,
                "手机壳设计", "conv-1", List.of(), List.of(), now, now));

        // ── Session 2：同一 userId 下的 sessionB 发起新对话 ──
        // 检索 query 为关键词短语（trigram FTS 语义），分别命中三类记忆
        String recalled1 = recall.recall(userId, "手机壳 尺寸标注");
        assertNotNull(recalled1);
        assertFalse(recalled1.isBlank(), "第二 session 应召回 Session1 的记忆");
        assertTrue(recalled1.contains("[persona]"), "应召回 persona 类记忆: " + recalled1);
        assertTrue(recalled1.contains("[instruction]"), "应召回 instruction 类记忆: " + recalled1);
        assertTrue(recalled1.contains("尺寸标注"), "指令类记忆应含尺寸标注要求: " + recalled1);

        String recalled2 = recall.recall(userId, "主图方案");
        assertFalse(recalled2.isBlank(), "episodic 记忆应可被独立召回");
        assertTrue(recalled2.contains("[episodic]"), "应召回 episodic 类记忆: " + recalled2);

        // L0 双写一致（验收⑤仍成立）
        int sqliteCount = store.countL0(userId);
        Path jsonl = storage.resolve(userId,
                ".memory/memory-core/conversations/" + LocalDate.now() + ".jsonl");
        long jsonlLines = Files.exists(jsonl) ? Files.lines(jsonl).count() : 0;
        assertEquals(sqliteCount, jsonlLines, "验收⑤: JSONL 行数 = SQLite 新增 l0 行数");

        System.out.println("B3 跨会话召回 OK: sessionB 召回 sessionA 三类记忆（workspaceId=userId）");
        System.out.println(recalled1);
        System.out.println(recalled2);
    }
}
