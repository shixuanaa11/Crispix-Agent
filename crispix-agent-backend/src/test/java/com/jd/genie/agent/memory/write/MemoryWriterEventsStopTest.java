package com.jd.genie.agent.memory.write;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.core.CoreMemoryPipeline;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.agent.memory.offload.OffloadManager;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 写链验证：events.jsonl 与 L4 History 写入已随 P6 退役，
 * 写路径仅保留 core-L0 双写（JSONL + SQLite）。
 */
@ExtendWith(MockitoExtension.class)
class MemoryWriterEventsStopTest {

    @Mock
    private OffloadManager offloadManager;
    @Mock
    private CoreMemoryPipeline coreMemoryPipeline;
    @Mock
    private ConversationCheckpointService checkpointService;
    @Mock
    private GenieConfig genieConfig;

    private MemoryWriterImpl newWriter() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(false);
        return new MemoryWriterImpl(
                offloadManager, "app-1", "sess-1", "conv-1", true,
                coreMemoryPipeline, checkpointService, genieConfig);
    }

    @Test
    void finishTurn_recordsCoreL0Messages() {
        AgentContext ctx = AgentContext.builder()
                .sessionId("sess-1")
                .conversationId("conv-1")
                .userId("u-1")
                .build();
        TurnFinishCommand cmd = TurnFinishCommand.builder()
                .conversationId("conv-1")
                .userQuery("帮我做手机壳主图")
                .assistantText("好的")
                .toolNames(List.of("generate_image"))
                .turnIndex(1)
                .agentContext(ctx)
                .build();

        newWriter().finishTurn(cmd);

        // core-L0 双写（user + assistant），workspaceId 取 userId
        verify(coreMemoryPipeline, times(1)).recordMessage("u-1", "sess-1", "conv-1", "user", "帮我做手机壳主图");
        verify(coreMemoryPipeline, times(1)).recordMessage("u-1", "sess-1", "conv-1", "assistant", "好的");
        System.out.println("[MemoryWriter] core-L0 双写 OK，events/L4 写入已移除");
    }

    @Test
    void finishTurn_withoutUserId_fallsBackToSessionId() {
        AgentContext ctx = AgentContext.builder()
                .sessionId("sess-1")
                .conversationId("conv-1")
                .build();
        TurnFinishCommand cmd = TurnFinishCommand.builder()
                .conversationId("conv-1")
                .userQuery("q")
                .assistantText("a")
                .toolNames(List.of())
                .turnIndex(1)
                .agentContext(ctx)
                .build();

        newWriter().finishTurn(cmd);

        // 匿名用户：core workspaceId 回退 sessionId，保证读写一致
        verify(coreMemoryPipeline, times(1)).recordMessage("sess-1", "sess-1", "conv-1", "user", "q");
        verify(coreMemoryPipeline, times(1)).recordMessage("sess-1", "sess-1", "conv-1", "assistant", "a");
        System.out.println("[MemoryWriter] 匿名用户 workspaceId 回退 sessionId OK");
    }

    @Test
    void finishTurn_savesCheckpointWhenEnabled() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        MemoryWriterImpl writer = new MemoryWriterImpl(
                offloadManager, "app-1", "sess-1", "conv-1", true,
                coreMemoryPipeline, checkpointService, genieConfig);
        AgentContext ctx = AgentContext.builder()
                .sessionId("sess-1")
                .conversationId("conv-1")
                .userId("u-1")
                .build();
        List<Message> runtime = List.of(
                Message.userMessage("你好", null),
                Message.assistantMessage("你好！", null));
        TurnFinishCommand cmd = TurnFinishCommand.builder()
                .conversationId("conv-1")
                .userQuery("你好")
                .assistantText("你好！")
                .turnIndex(1)
                .agentContext(ctx)
                .runtimeMessages(runtime)
                .build();

        writer.finishTurn(cmd);

        verify(checkpointService, times(1)).save("conv-1", "sess-1", 1, runtime);
    }

    @Test
    void finishTurn_nullCommand_noop() {
        newWriter().finishTurn((TurnFinishCommand) null);
        verify(coreMemoryPipeline, never()).recordMessage(anyString(), anyString(), anyString(), anyString(), anyString());
        System.out.println("[MemoryWriter] null command 静默跳过 OK");
    }
}