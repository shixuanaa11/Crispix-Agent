package com.jd.genie.agent.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.BaseAgent;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.memory.history.checkpoint.ConversationCheckpointService;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.entity.ConversationCheckpoint;
import com.jd.genie.data.mapper.ConversationContextMetricMapper;
import com.jd.genie.data.mapper.ConversationMapper;
import com.jd.genie.model.dto.ContextBreakdown;
import com.jd.genie.service.impl.ContextWindowMeterImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 针对 sse_context_test_report.md 中 P0/P1/P2 缺陷的回归验证测试。
 */
class SseContextReportFixesTest {

    private static class StubAgent extends BaseAgent {
        @Override
        public String step() {
            return "";
        }
    }

    @Test
    void p0_checkpointSaveUsesAtomicUpsertInsteadOfInsert() {
        var mapper = mock(com.jd.genie.data.mapper.ConversationCheckpointMapper.class);
        var config = mock(GenieConfig.class);
        when(config.getShortTermCheckpointMaxMessages()).thenReturn(60);

        ConversationCheckpointService service = new ConversationCheckpointService(mapper, config);
        List<Message> msgs = List.of(
                Message.userMessage("第一轮", null),
                Message.assistantMessage("收到", null)
        );

        service.save("conv-1", "sess-1", 1, msgs);
        service.save("conv-1", "sess-2", 2, msgs);

        verify(mapper, times(2)).upsert(any(ConversationCheckpoint.class));
        verify(mapper, never()).insert(any(ConversationCheckpoint.class));
    }

    @Test
    void p1AndP2_contextUsageComponentsSumTo100PercentAndUpdateConversationTable() {
        var metricMapper = mock(ConversationContextMetricMapper.class);
        var conversationMapper = mock(ConversationMapper.class);
        ContextWindowMeterImpl meter = new ContextWindowMeterImpl(new ObjectMapper(), metricMapper);
        ReflectionTestUtils.setField(meter, "conversationMapper", conversationMapper);

        AgentContext ctx = AgentContext.builder()
                .conversationId("conv-test-1")
                .sessionId("conv-test-1")
                .requestId("req-1")
                .memoryInjectionSystemText("用户偏好极简风格与深蓝色主视觉")
                .memoryInjectionUserText("召回记忆：品牌名星屿咖啡，主色调 #0F2C59，3:4 竖图")
                .build();

        StubAgent agent = new StubAgent();
        agent.setName("react");
        agent.setContext(ctx);
        agent.setSystemPrompt("你是 Crispix 图像设计智能体。用户偏好极简风格与深蓝色主视觉。\n<skills>baoyu-xhs-images</skills>");
        agent.getMemory().addMessage(Message.userMessage("帮我做一张星屿咖啡主图", null));

        ContextBreakdown bd = meter.measureAndReport(agent, "brand_guide.png (200KB)", "<skills>baoyu-xhs-images</skills>");
        assertNotNull(bd);

        int sumTokens = bd.getComponents().stream().mapToInt(ContextBreakdown.Component::getTokens).sum();
        double sumPercent = bd.getComponents().stream().mapToDouble(ContextBreakdown.Component::getPercent).sum();

        assertEquals(bd.getPromptTokens(), sumTokens, "6 components token sum must strictly equal promptTokens");
        assertTrue(Math.abs(sumPercent - 100.0) <= 0.1,
                "6 components percent sum must be ~100%, actual=" + sumPercent);

        verify(metricMapper, times(1)).insert(any());
        verify(conversationMapper, times(1))
                .updateContextUsagePercent(eq("conv-test-1"), any(BigDecimal.class), any(LocalDateTime.class));
    }
}
