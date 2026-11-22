package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.checkpoint.CheckpointManager;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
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
 * P4-A1/A4 验证：CheckpointManager Split-State + L0 断点续跑（重启后 cursor 恢复，不重复处理）。
 */
class P4CheckpointResumeTest {

    private AgentWorkspaceProperties props;
    private LocalStorageTemplate storage;
    private SqliteMemoryStore store;
    private CheckpointManager checkpoint;

    @BeforeEach
    void setUp() throws Exception {
        props = new AgentWorkspaceProperties();
        props.setLocalRoot("target/smoke-ws-ckpt");
        storage = new LocalStorageTemplate(props);
        Path root = Path.of("target/smoke-ws-ckpt");
        if (Files.exists(root)) {
            try (var paths = Files.walk(root)) {
                paths.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        store = new SqliteMemoryStore(storage);
        checkpoint = new CheckpointManager(storage);
    }

    @Test
    void checkpoint_runnerStateAtomicReadWrite() {
        String ws = "ckpt-ws";
        assertNull(checkpoint.getRunnerState(ws, "sess-1"), "初始无状态");

        checkpoint.updateRunnerState(ws, "sess-1", 100L, 50L, "手机壳设计");
        CheckpointManager.RunnerState rs = checkpoint.getRunnerState(ws, "sess-1");
        assertNotNull(rs);
        assertEquals(100L, rs.l0MessageCursor());
        assertEquals(50L, rs.l1ExtractionCursor());
        assertEquals("手机壳设计", rs.lastSceneName());

        // 只更新部分字段，其余保留
        checkpoint.updateRunnerState(ws, "sess-1", 200L, null, null);
        CheckpointManager.RunnerState rs2 = checkpoint.getRunnerState(ws, "sess-1");
        assertEquals(200L, rs2.l0MessageCursor());
        assertEquals(50L, rs2.l1ExtractionCursor(), "未更新字段应保留");
        assertEquals("手机壳设计", rs2.lastSceneName(), "未更新字段应保留");

        // pipeline 状态
        checkpoint.setPipelineState(ws, CheckpointManager.KEY_CONVERSATION_COUNT, 3);
        assertEquals(3, checkpoint.getPipelineStateLong(ws, CheckpointManager.KEY_CONVERSATION_COUNT));
        assertEquals(4, checkpoint.incrementPipelineState(ws, CheckpointManager.KEY_CONVERSATION_COUNT, 1));

        // 冷启动时间戳恒定
        long ts1 = checkpoint.pluginStartTimestamp(ws);
        long ts2 = checkpoint.pluginStartTimestamp(ws);
        assertEquals(ts1, ts2, "plugin_start_timestamp 应恒定");
        assertTrue(ts1 > 0);

        // checkpoint.json 落盘可读
        String content = storage.readFile(ws, ".memory/memory-core/.metadata/checkpoint.json");
        assertNotNull(content);
        assertTrue(content.contains("runner_states"));
        assertTrue(content.contains("pipeline_states"));
        System.out.println("Checkpoint 文件:\n" + content);
    }

    @Test
    void l0Resume_incrementalAfterRestart() throws Exception {
        String ws = "resume-ws";
        store.init(ws);
        // 模拟插件启动：先初始化冷启动时间戳（真实场景启动早于消息产生）
        checkpoint.pluginStartTimestamp(ws);
        long base = System.currentTimeMillis();

        // 第一段会话：4 条消息
        for (int i = 1; i <= 4; i++) {
            store.upsertL0(ws, new MemoryL0Conversation(
                    "r_" + i, "sess-1", i % 2 == 1 ? "user" : "assistant",
                    "第 " + i + " 条消息：讨论手机壳主图", "conv1", base + i));
        }
        // 模拟第一次 L1 处理到第 4 条
        checkpoint.updateRunnerState(ws, "sess-1", null, base + 4, null);
        assertEquals(4, store.countL0(ws));

        // ── 模拟重启：全新 store + checkpoint（同一 workspace 目录）──
        SqliteMemoryStore store2 = new SqliteMemoryStore(storage);
        store2.init(ws);
        CheckpointManager checkpoint2 = new CheckpointManager(storage);

        CheckpointManager.RunnerState rs = checkpoint2.getRunnerState(ws, "sess-1");
        assertNotNull(rs, "重启后 checkpoint 应恢复");
        assertEquals(base + 4, rs.l1ExtractionCursor());

        // 重启后第 5 条消息
        store2.upsertL0(ws, new MemoryL0Conversation(
                "r_5", "sess-1", "user", "第 5 条消息：确认暖色配色", "conv1", base + 5));

        // 断点续跑：增量读取应只返回第 5 条（cursor 之后）
        List<MemoryL0Conversation> pending = store2.listL0After(ws, rs.l1ExtractionCursor(), 200);
        assertEquals(1, pending.size(), "重启后应只处理 cursor 之后的新消息");
        assertEquals("r_5", pending.get(0).recordId());

        // 推进 cursor 到第 5 条后，再无可处理消息
        checkpoint2.updateRunnerState(ws, "sess-1", null, base + 5, null);
        CheckpointManager.RunnerState rs3 = checkpoint2.getRunnerState(ws, "sess-1");
        assertTrue(store2.listL0After(ws, rs3.l1ExtractionCursor(), 200).isEmpty());

        // 冷启动时间戳兜底：cursor 被 clamp 到 pluginStartTimestamp 之后
        long startTs = checkpoint2.pluginStartTimestamp(ws);
        assertTrue(startTs <= base + 1, "插件启动时间戳应早于首条消息");
        System.out.println("L0 断点续跑 OK: cursor 恢复 + 增量处理");
    }
}
