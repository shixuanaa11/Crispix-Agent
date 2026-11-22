package com.jd.genie.agent.tool.memory;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.memory.core.recall.RetrievalBudgetGuard;
import com.jd.genie.agent.memory.core.store.model.MemoryHit;
import com.jd.genie.agent.memory.core.store.model.MemoryL0Conversation;
import com.jd.genie.agent.memory.core.store.model.MemorySearchFilter;
import com.jd.genie.agent.memory.core.store.record.MemoryRecordStore;
import com.jd.genie.agent.memory.core.store.retrieve.MemoryVectorStore;
import com.jd.genie.agent.util.SpringContextHolder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 记忆检索工具测试：{@link MemorySearchTool}（L1）与 {@link ConversationSearchTool}（L0）。
 */
class MemorySearchToolTest {

    private ApplicationContext appCtx;
    private MemoryVectorStore vectorStore;
    private MemoryRecordStore recordStore;
    private RetrievalBudgetGuard budgetGuard;
    private AgentContext agentContext;

    @BeforeEach
    void setUp() {
        appCtx = mock(ApplicationContext.class);
        vectorStore = mock(MemoryVectorStore.class);
        recordStore = mock(MemoryRecordStore.class);
        budgetGuard = mock(RetrievalBudgetGuard.class);
        when(appCtx.getBean(MemoryVectorStore.class)).thenReturn(vectorStore);
        when(appCtx.getBean(MemoryRecordStore.class)).thenReturn(recordStore);
        when(appCtx.getBean(RetrievalBudgetGuard.class)).thenReturn(budgetGuard);
        when(budgetGuard.tryConsume(any())).thenReturn(java.util.Optional.empty());

        SpringContextHolder holder = new SpringContextHolder();
        holder.setApplicationContext(appCtx);

        agentContext = AgentContext.builder()
                .requestId("test-req")
                .sessionId("ws-1")
                .conversationId("ws-1")
                .build();
    }

    @Test
    void memorySearch_returnsHitsWithSource() {
        MemoryHit hit = new MemoryHit("r1", "用户偏好每天健身 3 次", "persona", 5,
                "fitness", List.of("msg_001", "msg_002"), 0.9);
        when(vectorStore.search(eq("ws-1"), eq("健身计划"), eq(5), eq(MemorySearchFilter.empty())))
                .thenReturn(List.of(hit));

        MemorySearchTool tool = new MemorySearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of("query", "健身计划"));

        assertNotNull(result);
        assertTrue(result.contains("用户偏好每天健身 3 次"));
        assertTrue(result.contains("[persona]"));
        assertTrue(result.contains("msg_001"));
    }

    @Test
    void memorySearch_passesTypeAndSceneFilterToStore() {
        MemoryHit hit = new MemoryHit("r1", "偏好", "persona", 5, "Web看板", List.of(), 0.9);
        when(vectorStore.search(eq("ws-1"), eq("x"), eq(5),
                eq(MemorySearchFilter.of("persona", "Web看板")))).thenReturn(List.of(hit));

        MemorySearchTool tool = new MemorySearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of(
                "query", "x", "type", "persona", "scene_name", "Web看板"));

        assertTrue(result.contains("偏好"));
        verify(vectorStore).search(eq("ws-1"), eq("x"), eq(5),
                eq(MemorySearchFilter.of("persona", "Web看板")));
    }

    @Test
    void memorySearch_emptyReturnsMessage() {
        when(vectorStore.search(anyString(), anyString(), anyInt(), any())).thenReturn(List.of());

        MemorySearchTool tool = new MemorySearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of("query", "不存在"));

        assertTrue(result.contains("未找到"));
    }

    @Test
    void memorySearch_budgetExceededSkipsSearch() {
        when(budgetGuard.tryConsume(agentContext))
                .thenReturn(java.util.Optional.of("检索预算已用完"));

        MemorySearchTool tool = new MemorySearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of("query", "x"));

        assertTrue(result.contains("检索预算已用完"));
        verify(vectorStore, never()).search(anyString(), anyString(), anyInt(), any());
    }

    @Test
    void memorySearch_missingQueryReturnsError() {
        MemorySearchTool tool = new MemorySearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of());
        assertTrue(result.contains("Error"));
    }

    @Test
    void conversationSearch_returnsL0WithRoleAndTime() {
        MemoryL0Conversation conv = new MemoryL0Conversation(
                "c1", "sess-1", "user", "这个 API 用 bcrypt 加密", "conv1", 1700000000000L);
        when(recordStore.searchL0("ws-1", "bcrypt", 5)).thenReturn(List.of(conv));

        ConversationSearchTool tool = new ConversationSearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of("query", "bcrypt"));

        assertNotNull(result);
        assertTrue(result.contains("这个 API 用 bcrypt 加密"));
        assertTrue(result.contains("[user]"));
        assertTrue(result.contains("时间"));
        assertTrue(result.contains("session: sess-1"));
    }

    @Test
    void conversationSearch_budgetExceededSkipsSearch() {
        when(budgetGuard.tryConsume(agentContext))
                .thenReturn(java.util.Optional.of("检索预算已用完"));

        ConversationSearchTool tool = new ConversationSearchTool();
        tool.setAgentContext(agentContext);
        String result = (String) tool.execute(Map.of("query", "x"));

        assertTrue(result.contains("检索预算已用完"));
        verify(recordStore, never()).searchL0(anyString(), anyString(), anyInt());
    }
}
