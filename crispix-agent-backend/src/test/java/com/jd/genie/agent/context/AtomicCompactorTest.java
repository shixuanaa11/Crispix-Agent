package com.jd.genie.agent.context;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.TokenCounter;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AtomicCompactorTest {

    private final AtomicCompactor compactor = new AtomicCompactor();

    private ToolCall mockToolCall(String id, String name) {
        return ToolCall.builder()
                .id(id)
                .type("function")
                .function(ToolCall.Function.builder().name(name).arguments("{}").build())
                .build();
    }

    @Test
    void compact_neverOrphansToolResponsesAcrossSplitBoundary() {
        List<Message> history = new ArrayList<>();
        // Turn 1 (anchor)
        history.add(Message.userMessage("做一套电商主图", null));
        history.add(Message.assistantMessage("好的，开始规划", null));
        // Turn 2 (middle)
        history.add(Message.userMessage("第一步先精修", null));
        history.add(Message.fromToolCalls("调用精修工具", List.of(mockToolCall("tc_1", "refine"))));
        history.add(Message.toolMessage("精修成功 fileId=f1", "tc_1", null));
        history.add(Message.assistantMessage("精修完成", null));
        // Turn 3 (middle)
        history.add(Message.userMessage("第二步做场景图", null));
        history.add(Message.fromToolCalls("调用场景工具", List.of(mockToolCall("tc_2", "scene"))));
        history.add(Message.toolMessage("场景图成功 fileId=f2", "tc_2", null));
        history.add(Message.assistantMessage("场景图完成", null));
        // Turn 4 (recent - kept atomically with tool call + result)
        history.add(Message.userMessage("第三步超分放大", null));
        history.add(Message.fromToolCalls("调用超分", List.of(mockToolCall("tc_3", "upscale"), mockToolCall("tc_4", "check"))));
        history.add(Message.toolMessage("超分完成 fileId=f3", "tc_3", null));
        history.add(Message.toolMessage("质检通过", "tc_4", null));

        List<Message> compacted = compactor.compact(history, null, null, 1, null);

        assertTrue(compacted.size() < history.size());
        // Verify anchor preserved
        assertEquals("做一套电商主图", compacted.get(0).getContent());
        // Verify summary exists
        assertTrue(AtomicCompactor.isSummaryMessage(compacted.get(1)));
        // Verify Turn 4 tool_calls and both tool results are intact and paired
        long toolCount = compacted.stream().filter(m -> m.getRole() == RoleType.TOOL).count();
        assertEquals(2, toolCount);
        for (int i = 0; i < compacted.size(); i++) {
            if (compacted.get(i).getRole() == RoleType.TOOL) {
                assertTrue(i > 0);
                // Preceding messages before consecutive TOOLs must include an ASSISTANT with toolCalls
                int j = i - 1;
                while (j >= 0 && compacted.get(j).getRole() == RoleType.TOOL) {
                    j--;
                }
                assertTrue(j >= 0 && compacted.get(j).getRole() == RoleType.ASSISTANT);
                assertNotNull(compacted.get(j).getToolCalls());
            }
        }
    }

    @Test
    void compact_preservesLongPreviousSummaryWithout500CharTruncation() {
        String longPrevSummary = "【已有关键事实】" + "fileId=f_keep_me ".repeat(50) + "TAIL_MARKER_999";
        assertTrue(longPrevSummary.length() > 600);

        List<Message> history = List.of(
                Message.userMessage("原始任务", null),
                Message.assistantMessage(AtomicCompactor.SUMMARY_MARKER + longPrevSummary, null),
                Message.userMessage("中间轮次1", null),
                Message.assistantMessage("中间回答1", null),
                Message.userMessage("中间轮次2", null),
                Message.assistantMessage("中间回答2", null),
                Message.userMessage("最近轮次", null),
                Message.assistantMessage("最近回答", null)
        );

        List<Message> compacted = compactor.compact(history, null, null, 1, null);
        Message summaryMsg = compacted.stream()
                .filter(AtomicCompactor::isSummaryMessage)
                .findFirst()
                .orElseThrow();

        assertTrue(summaryMsg.getContent().contains("TAIL_MARKER_999"),
                "Incremental compaction must preserve full previous summary without truncating at 500 chars");
    }

    @Test
    void sanitizeToolSequence_dropsOrphanToolMessages() {
        List<Message> broken = List.of(
                Message.userMessage("hi", null),
                Message.toolMessage("orphan result", "missing_call_id", null),
                Message.assistantMessage("ok", null)
        );

        List<Message> sanitized = compactor.sanitizeToolSequence(broken);
        assertEquals(2, sanitized.size());
        assertTrue(sanitized.stream().noneMatch(m -> m.getRole() == RoleType.TOOL));
    }

    @Test
    void shouldCompact_includesSystemPromptInBudget() {
        TokenCounter counter = new TokenCounter();
        String largeSystem = "system rule ".repeat(500);
        List<Message> tinyHistory = List.of(Message.userMessage("hi", null));

        int total = compactor.estimateTotalTokens(counter, largeSystem, null, tinyHistory, null);
        int historyOnly = counter.countMessages(tinyHistory);
        assertTrue(total > historyOnly * 10);
        assertTrue(compactor.shouldCompact(counter, largeSystem, null, tinyHistory, null, total, 0.75));
    }
}
