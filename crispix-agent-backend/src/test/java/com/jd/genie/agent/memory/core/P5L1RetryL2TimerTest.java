package com.jd.genie.agent.memory.core;

import com.jd.genie.agent.memory.core.checkpoint.CheckpointManager;
import com.jd.genie.agent.memory.core.persona.CoreL3PersonaGenerator;
import com.jd.genie.agent.memory.core.persona.PersonaFileStore;
import com.jd.genie.agent.memory.core.recall.AutoRecall;
import com.jd.genie.agent.memory.core.record.CoreL1Extractor;
import com.jd.genie.agent.memory.core.record.L0Recorder;
import com.jd.genie.agent.memory.core.scene.CoreL2SceneGenerator;
import com.jd.genie.agent.memory.core.scene.SceneBlockStore;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * P5.3 / P5.4 验证：L1 失败重试（30s×5）+ L2 downward-only timer（min/max 间隔）。
 */
@ExtendWith(MockitoExtension.class)
class P5L1RetryL2TimerTest {

    @Mock
    private MemoryRecordStore recordStore;
    @Mock
    private MemoryVectorStore memoryVectorStore;
    @Mock
    private L0Recorder l0Recorder;
    @Mock
    private CoreL1Extractor coreL1Extractor;
    @Mock
    private CoreL2SceneGenerator coreL2SceneGenerator;
    @Mock
    private CoreL3PersonaGenerator coreL3PersonaGenerator;
    @Mock
    private SceneBlockStore sceneBlockStore;
    @Mock
    private PersonaFileStore personaFileStore;
    @Mock
    private AutoRecall autoRecall;
    @Mock
    private GenieConfig genieConfig;
    @Mock
    private CheckpointManager checkpointManager;
    @Mock
    private PipelineManager pipelineManager;
    @Mock
    private MemoryLlmClient memoryLlmClient;

    private CoreMemoryPipeline pipeline;

    @BeforeEach
    void setUp() {
        pipeline = new CoreMemoryPipeline(
                recordStore, memoryVectorStore, l0Recorder, coreL1Extractor, coreL2SceneGenerator,
                coreL3PersonaGenerator, sceneBlockStore, personaFileStore, autoRecall,
                genieConfig, checkpointManager, pipelineManager, memoryLlmClient);
        pipeline.init();
    }

    @AfterEach
    void tearDown() {
        pipeline.destroy();
    }

    @Test
    void computeL2FireAt_downwardOnly_withMinFloor() {
        // 无上次/无当前计划：now+delay
        assertEquals(10500, CoreMemoryPipeline.computeL2FireAt(10000, null, null, 500, 1000));

        // 有上次 L2：minFloor = lastL2 + minInterval
        // lastL2=5000, minInterval=1000 → floor=6000；now+delay=10500 → 取较大 10500
        assertEquals(10500, CoreMemoryPipeline.computeL2FireAt(10000, 5000L, null, 500, 1000));
        // lastL2=20000（最近刚跑过），floor=21000 > now+delay=10500 → 取 21000
        assertEquals(21000, CoreMemoryPipeline.computeL2FireAt(10000, 20000L, null, 500, 1000));

        // downward-only：当前计划更早 → 保留当前（不后移）
        assertEquals(9000, CoreMemoryPipeline.computeL2FireAt(10000, null, 9000L, 500, 1000));
        // 当前计划更晚 → 提前到 now+delay
        assertEquals(10500, CoreMemoryPipeline.computeL2FireAt(10000, null, 11000L, 500, 1000));
        // 当前计划早于 minFloor → 取当前（downward 优先于 floor 下限）
        assertEquals(9000, CoreMemoryPipeline.computeL2FireAt(10000, 20000L, 9000L, 500, 1000));
        System.out.println("L2 downward-only timer 纯函数 OK");
    }

    @Test
    void l1Retry_countsUpToMaxThenStops() {
        when(genieConfig.getMemoryCoreL1MaxRetries()).thenReturn(2);
        when(genieConfig.getMemoryCoreL1RetryDelayMs()).thenReturn(60000L);

        pipeline.scheduleL1Retry("ws-r", "sess-1", "conv-1");
        assertEquals(1, pipeline.l1RetryCount("ws-r"), "首次失败 retry=1");

        pipeline.scheduleL1Retry("ws-r", "sess-1", "conv-1");
        assertEquals(2, pipeline.l1RetryCount("ws-r"), "二次失败 retry=2");

        // 达到上限：不再增加且移除计数（等待下一条消息重新触发）
        pipeline.scheduleL1Retry("ws-r", "sess-1", "conv-1");
        assertEquals(0, pipeline.l1RetryCount("ws-r"), "超上限后计数清零，暂停重试");
        System.out.println("L1 失败重试（30s×5 → 可配置）上限逻辑 OK");
    }

    @Test
    void l1Retry_independentPerWorkspace() {
        when(genieConfig.getMemoryCoreL1MaxRetries()).thenReturn(5);
        when(genieConfig.getMemoryCoreL1RetryDelayMs()).thenReturn(60000L);

        pipeline.scheduleL1Retry("ws-a", "s1", "c1");
        pipeline.scheduleL1Retry("ws-b", "s2", "c2");
        pipeline.scheduleL1Retry("ws-a", "s1", "c1");

        assertEquals(2, pipeline.l1RetryCount("ws-a"));
        assertEquals(1, pipeline.l1RetryCount("ws-b"));
        System.out.println("L1 重试 per-workspace 隔离 OK");
    }
}
