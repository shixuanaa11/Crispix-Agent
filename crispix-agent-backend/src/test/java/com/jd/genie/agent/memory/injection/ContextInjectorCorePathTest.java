package com.jd.genie.agent.memory.injection;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.core.CoreMemoryPipeline;
import com.jd.genie.agent.memory.dto.OffloadEntry;
import com.jd.genie.agent.memory.offload.MmdInjector;
import com.jd.genie.agent.memory.offload.OffloadStorage;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import com.jd.genie.agent.memory.injection.ContextInjector;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 旧链清理验证：ContextInjector 注入路径无条件走 core 链路（persona.md / scene 导航 / AutoRecall），
 * 不再读 MySQL fact_card / scene / user_persona；{@code session_context} 读 offload jsonl tail（MySQL 零读）。
 */
@ExtendWith(MockitoExtension.class)
class ContextInjectorCorePathTest {

    @Mock
    private GenieConfig genieConfig;

    @Mock
    private CoreMemoryPipeline coreMemoryPipeline;

    @Mock
    private MmdInjector mmdInjector;

    @Mock
    private OffloadStorage offloadStorage;

    @InjectMocks
    private ContextInjector contextInjector;

    @Test
    void build_readsPersonaSceneRecallFromCore() {
        when(genieConfig.isMemoryEnabled()).thenReturn(true);
        when(genieConfig.getMemoryToolSummaryMaxCount()).thenReturn(30);
        when(genieConfig.getMemoryOffloadAgentName()).thenReturn("default");
        when(offloadStorage.readOffloadEntries("ws-1", "default", "ws-1")).thenReturn(List.of(
                OffloadEntry.builder().toolName("read_file").summary("读取了手机壳主图文件").build(),
                OffloadEntry.builder().toolName("generate_image").summary("生成了主图 v3").build()));
        when(coreMemoryPipeline.buildStableBlock("u-1")).thenReturn(
                "<user-persona>\n# User Narrative Profile\n> **Archetype**: 电商卖家\n</user-persona>\n\n"
                        + "<scene-navigation>\n## 可用场景\n- 手机壳设计: xxx\n</scene-navigation>");
        when(coreMemoryPipeline.buildDynamicBlock("u-1", "手机壳尺寸")).thenReturn(
                "- [episodic] 用户（李老板）确认了主图尺寸 800x800");

        AgentContext ctx = AgentContext.builder()
                .sessionId("ws-1")
                .conversationId("conv-1")
                .userId("u-1")
                .query("手机壳尺寸")
                .dateInfo("2026-08-05")
                .build();

        InjectionResult result = contextInjector.build(ctx, "u-1");

        assertTrue(result.userPersona().contains("电商卖家"), result.userPersona());
        assertFalse(result.userPersona().contains("可用场景"), "persona 应剔除 scene-navigation");
        assertTrue(result.scene().contains("手机壳设计"), result.scene());
        assertTrue(result.recalledMemory().contains("800x800"), result.recalledMemory());
        // session_context：tool_summaries 来自 offload jsonl tail
        assertTrue(result.sessionContext().contains("read_file"), result.sessionContext());
        assertTrue(result.sessionContext().contains("主图 v3"), result.sessionContext());
        // memory-core 隔离键 = userId：buildStableBlock / buildDynamicBlock 均以 userId 读取
        verify(coreMemoryPipeline, times(2)).buildStableBlock("u-1");
        verify(coreMemoryPipeline, times(1)).buildDynamicBlock("u-1", "手机壳尺寸");
        System.out.println("[Clean] ContextInjector core 路径（workspaceId=userId）+ session_context offload tail OK");
    }

    @Test
    void build_emptyCoreReturnsEmptyBlocks() {
        when(genieConfig.isMemoryEnabled()).thenReturn(true);
        when(genieConfig.getMemoryToolSummaryMaxCount()).thenReturn(30);
        when(genieConfig.getMemoryOffloadAgentName()).thenReturn("default");
        when(offloadStorage.readOffloadEntries(anyString(), anyString(), anyString()))
                .thenReturn(java.util.Collections.emptyList());
        when(coreMemoryPipeline.buildStableBlock("u-2")).thenReturn("");
        when(coreMemoryPipeline.buildDynamicBlock("u-2", "q")).thenReturn("");

        AgentContext ctx = AgentContext.builder()
                .sessionId("ws-2")
                .conversationId("conv-2")
                .userId("u-2")
                .query("q")
                .build();

        InjectionResult result = contextInjector.build(ctx, "u-2");
        assertEquals("", result.userPersona());
        assertTrue(result.scene().contains("暂无主题场景"), result.scene());
        assertEquals("", result.recalledMemory());
        System.out.println("[Clean] ContextInjector 空 core 兜底 OK");
    }

    @Test
    void sceneAndPersona_stripTagsFromStableBlock() {
        String stable = "<user-persona>\n# 画像正文\n</user-persona>\n\n"
                + "<scene-navigation>\n- A场景\n</scene-navigation>";
        when(genieConfig.getMemoryToolSummaryMaxCount()).thenReturn(30);
        when(genieConfig.getMemoryOffloadAgentName()).thenReturn("default");
        when(offloadStorage.readOffloadEntries(anyString(), anyString(), anyString()))
                .thenReturn(java.util.Collections.emptyList());
        when(coreMemoryPipeline.buildStableBlock("u-3")).thenReturn(stable);
        AgentContext ctx = AgentContext.builder()
                .sessionId("ws-3").conversationId("conv-3").userId("u-3").query("x").build();
        InjectionResult result = contextInjector.build(ctx, "u-3");
        assertFalse(result.userPersona().contains("<user-persona>"), "不应残留标签");
        assertFalse(result.scene().contains("<scene-navigation>"), "不应残留标签");
        assertTrue(result.userPersona().contains("画像正文"));
        assertTrue(result.scene().contains("A场景"));
        System.out.println("[Clean] stable 块标签剥离 OK");
    }
}
