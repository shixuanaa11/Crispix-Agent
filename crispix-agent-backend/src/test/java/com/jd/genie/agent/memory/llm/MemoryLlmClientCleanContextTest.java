package com.jd.genie.agent.memory.llm;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.llm.CleanContextRunner;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * P5-P1 #3 验证：内务 LLM 调用（CleanContextRunner + MemoryLlmClient）使用非 null 隔离 context，
 * 修复 {@code LLM.ask} 内部对 context.getRequestId() 解引用导致的 NPE（此前所有记忆 LLM 调用静默失败返回 null）。
 */
@ExtendWith(MockitoExtension.class)
class MemoryLlmClientCleanContextTest {

    @Mock
    private GenieConfig genieConfig;

    @Mock
    private LLM llm;

    private final CleanContextRunner cleanContextRunner = new CleanContextRunner();

    @Test
    void ask_passesNonNullIsolatedContext() throws Exception {
        when(genieConfig.getMemoryPipelineLlmTemperature()).thenReturn(0.1);
        when(genieConfig.getMemoryPipelineLlmTimeoutSeconds()).thenReturn(30);
        when(llm.ask(any(), anyList(), anyList(), eq(false), anyDouble()))
                .thenReturn(CompletableFuture.completedFuture(
                        LLM.OpenAIResponse.builder().content("抽取结果").build()));

        MemoryLlmClient client = new MemoryLlmClient(genieConfig, cleanContextRunner);
        String result = client.ask(llm, "prompt");

        assertEquals("抽取结果", result);
        ArgumentCaptor<AgentContext> captor = ArgumentCaptor.forClass(AgentContext.class);
        verify(llm).ask(captor.capture(), anyList(), anyList(), eq(false), anyDouble());
        AgentContext ctx = captor.getValue();
        assertNotNull(ctx, "context 必须非 null，否则 LLM.ask 内 getRequestId() 会 NPE");
        assertTrue(ctx.getRequestId().startsWith("memory-"), ctx.getRequestId());
        System.out.println("[P5-P1 #3] 非 null 隔离 context OK: " + ctx.getRequestId());
    }

    @Test
    void askWithTask_usesIsolatedContext() throws Exception {
        when(genieConfig.getMemoryPipelineLlmTemperature()).thenReturn(0.1);
        when(genieConfig.getMemoryPipelineLlmTimeoutSeconds()).thenReturn(30);
        when(llm.ask(any(), anyList(), anyList(), eq(false), anyDouble()))
                .thenReturn(CompletableFuture.completedFuture(
                        LLM.OpenAIResponse.builder().content("ok").build()));

        MemoryLlmClient client = spy(new MemoryLlmClient(genieConfig, cleanContextRunner));
        doReturn(llm).when(client).createFor(MemoryLlmTask.L1);
        String result = client.ask(MemoryLlmTask.L1, "抽取用户偏好");

        assertEquals("ok", result);
        ArgumentCaptor<AgentContext> captor = ArgumentCaptor.forClass(AgentContext.class);
        verify(llm).ask(captor.capture(), anyList(), anyList(), eq(false), anyDouble());
        assertTrue(captor.getValue().getRequestId().startsWith("memory-L1"), captor.getValue().getRequestId());
        System.out.println("[P5-P1 #3] 任务级隔离 context OK");
    }

    @Test
    void cleanContext_isIsolatedPerCall() {
        AgentContext a = cleanContextRunner.create(MemoryLlmTask.L2);
        AgentContext b = cleanContextRunner.create(MemoryLlmTask.L2);
        assertNotEquals(a.getRequestId(), b.getRequestId());
        assertEquals("memory-internal", a.getSessionId());
        assertNull(a.getPrinter(), "内务 context 不应挂打印机，避免污染主 Agent");
        System.out.println("[P5-P1 #3] 每次调用独立 context OK");
    }
}
