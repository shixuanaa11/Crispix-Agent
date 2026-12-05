package com.jd.genie.agent.memory.history;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.ExecutorAgent;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.agent.memory.history.dto.HistoryHydrationResult;
import com.jd.genie.config.GenieConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StandardHistoryHydratorCheckpointTest {

    @Mock
    private ConversationCheckpointService checkpointService;
    @Mock
    private LegacySessionHydrator legacySessionHydrator;
    @Mock
    private GenieConfig genieConfig;

    private StandardHistoryHydrator hydrator;
    private ExecutorAgent agent;

    @BeforeEach
    void setUp() {
        hydrator = new StandardHistoryHydrator(
                checkpointService,
                legacySessionHydrator,
                genieConfig,
                "conv-1",
                "session-2");
        agent = new ExecutorAgent(AgentContext.builder().build());
        agent.setMemory(new Memory());
        lenient().when(genieConfig.isShortTermLegacyFallbackEnabled()).thenReturn(true);
    }

    @Test
    void hydrate_usesCheckpointWhenEnabled() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        when(checkpointService.loadMessages("conv-1")).thenReturn(
                List.of(Message.userMessage("第一轮", null)));

        HistoryHydrationResult result = hydrator.hydrate(agent, agent.getContext());

        assertEquals("checkpoint", result.strategy());
        assertEquals(1, result.turnsInjected());
        assertEquals(1, agent.getMemory().getMessages().size());
        verify(legacySessionHydrator, never()).hydrate(agent, "conv-1", "session-2");
    }

    @Test
    void hydrate_fallsBackToLegacyWhenCheckpointMiss() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        when(checkpointService.loadMessages("conv-1")).thenReturn(List.of());
        when(legacySessionHydrator.hydrate(any(com.jd.genie.agent.agent.BaseAgent.class), anyString(), anyString())).thenAnswer(invocation -> {
            agent.getMemory().addMessage(Message.userMessage("legacy-1", null));
            agent.getMemory().addMessage(Message.assistantMessage("legacy-2", null));
            return 2;
        });

        HistoryHydrationResult result = hydrator.hydrate(agent, agent.getContext());

        assertEquals("legacy_fallback", result.strategy());
        assertEquals(2, result.turnsInjected());
        // legacy → checkpoint 迁移：命中后应立即回填，避免后续每轮都重复走 legacy
        verify(checkpointService).save(
                org.mockito.ArgumentMatchers.eq("conv-1"),
                org.mockito.ArgumentMatchers.eq("session-2"),
                anyInt(),
                any());
    }

    @Test
    void hydrate_skipsWhenCheckpointMissAndLegacyEmpty() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        when(checkpointService.loadMessages("conv-1")).thenReturn(List.of());
        when(legacySessionHydrator.hydrate(agent, "conv-1", "session-2")).thenReturn(0);

        HistoryHydrationResult result = hydrator.hydrate(agent, agent.getContext());

        assertNull(result.strategy());
        assertEquals(0, result.turnsInjected());
        assertEquals(0, agent.getMemory().getMessages().size());
    }

    @Test
    void hydrate_skipsWhenCheckpointDisabled() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(false);

        HistoryHydrationResult result = hydrator.hydrate(agent, agent.getContext());

        assertNull(result.strategy());
        assertEquals(0, result.turnsInjected());
        verify(checkpointService, never()).loadMessages(anyString());
    }

    @Test
    void hydrate_skipsLegacyWhenFallbackDisabled() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        when(genieConfig.isShortTermLegacyFallbackEnabled()).thenReturn(false);
        when(checkpointService.loadMessages("conv-1")).thenReturn(List.of());

        HistoryHydrationResult result = hydrator.hydrate(agent, agent.getContext());

        assertNull(result.strategy());
        assertEquals(0, result.turnsInjected());
        verify(legacySessionHydrator, never()).hydrate(any(com.jd.genie.agent.agent.BaseAgent.class), anyString(), anyString());
    }

    @Test
    void hydrate_clearsMemoryBeforeInject() {
        when(genieConfig.isShortTermCheckpointEnabled()).thenReturn(true);
        agent.getMemory().addMessage(Message.userMessage("stale", null));
        when(checkpointService.loadMessages("conv-1")).thenReturn(
                List.of(Message.userMessage("第一轮", null)));

        hydrator.hydrate(agent, agent.getContext());

        assertEquals(1, agent.getMemory().getMessages().size());
        assertEquals("第一轮", agent.getMemory().getMessages().get(0).getContent());
    }
}
