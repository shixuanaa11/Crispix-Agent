package com.jd.genie.agent.memory.core;

import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/**
 * P5-P1 #4 验证：warm-up 阈值 1→2→4→8→N 推进 + PipelineManager idle timer 兜底 flush。
 */
@ExtendWith(MockitoExtension.class)
class PipelineManagerTest {

    @Mock
    private GenieConfig genieConfig;

    @Test
    void warmupThreshold_progressesDoublingToSteady() {
        assertEquals(2, CoreMemoryPipeline.nextWarmupThreshold(1, 5));
        assertEquals(4, CoreMemoryPipeline.nextWarmupThreshold(2, 5));
        assertEquals(5, CoreMemoryPipeline.nextWarmupThreshold(4, 5));
        assertEquals(5, CoreMemoryPipeline.nextWarmupThreshold(5, 5));
        assertEquals(1, CoreMemoryPipeline.nextWarmupThreshold(1, 1), "steadyN=1 时立即稳态");
        System.out.println("[P5-P1 #4] warm-up 1→2→4→5 推进 OK");
    }

    @Test
    void idleScan_flushesIdleWorkspaceAndRemoves() throws Exception {
        when(genieConfig.getMemoryCoreIdleFlushMs()).thenReturn(60_000L);
        PipelineManager pm = new PipelineManager(genieConfig);
        AtomicReference<String> flushed = new AtomicReference<>();
        pm.setL1FlushHandler((workspaceId, sessionKey, conversationId) -> flushed.set(workspaceId));

        pm.touch("ws-1", "sk-1", "cv-1");
        pm.scanIdle();
        assertNull(flushed.get(), "刚活跃的会话不应触发");

        ageActivity(pm, "ws-1");
        pm.scanIdle();
        assertEquals("ws-1", flushed.get(), "空闲会话应触发 idle flush");

        Field f = PipelineManager.class.getDeclaredField("active");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) f.get(pm);
        assertFalse(map.containsKey("ws-1"), "flush 后应从活跃表移除");
        System.out.println("[P5-P1 #4] idle flush 触发 + 移除 OK");
    }

    @Test
    void idleScan_skipsWhenNoHandler() throws Exception {
        when(genieConfig.getMemoryCoreIdleFlushMs()).thenReturn(60_000L);
        PipelineManager pm = new PipelineManager(genieConfig);
        pm.touch("ws-2", "sk-2", "cv-2");
        ageActivity(pm, "ws-2");
        pm.scanIdle();
        Field f = PipelineManager.class.getDeclaredField("active");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) f.get(pm);
        assertFalse(map.containsKey("ws-2"), "无 handler 也应清理过期会话");
        System.out.println("[P5-P1 #4] 无 handler 兜底清理 OK");
    }

    /** 把会话活动时间戳拨老，模拟空闲超时。 */
    private void ageActivity(PipelineManager pm, String workspaceId) throws Exception {
        Field f = PipelineManager.class.getDeclaredField("active");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) f.get(pm);
        Constructor<?> ctor = Class
                .forName("com.jd.genie.agent.memory.core.PipelineManager$SessionActivity")
                .getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        map.put(workspaceId, ctor.newInstance("sk", "cv", System.currentTimeMillis() - 2 * 60_000L));
    }
}
