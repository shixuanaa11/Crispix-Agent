package com.jd.genie.agent.memory.offload;

import com.jd.genie.agent.memory.dto.ToolPair;
import com.jd.genie.agent.memory.llm.MemoryLlmClient;
import com.jd.genie.agent.memory.llm.MemoryLlmTask;
import com.jd.genie.agent.memory.llm.executor.OffloadSummarizationLlmExecutor;
import com.jd.genie.agent.memory.llm.executor.SummaryResult;
import com.jd.genie.agent.llm.LLM;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 工具结果 offload 批量摘要器。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component("offloadSummarizer")
@RequiredArgsConstructor
public class OffloadSummarizer {

    private final MemoryLlmClient memoryLlmClient;
    private final OffloadSummarizationLlmExecutor offloadSummarizationLlmExecutor;

    /**
     * 异步批量摘要工具结果，并回写 summary/score 到 manager。
     *
     * @param sessionId 会话隔离键
     * @param pairs     待摘要的工具结果对
     * @param manager   offload 管理器（用于回写摘要）
     */
    @Async
    public void summarizeBatch(String sessionId, List<ToolPair> pairs, OffloadManager manager) {
        if (pairs == null || pairs.isEmpty()) {
            return;
        }

        log.info("[MemoryV2][OffloadSummarizer] 批量摘要开始 sessionId={} batchSize={}", sessionId, pairs.size());
        LLM llm = memoryLlmClient.createFor(MemoryLlmTask.OFFLOAD);

        for (ToolPair pair : pairs) {
            try {
                String result = pair.getResult();
                if (result == null || result.isEmpty()) {
                    continue;
                }

                SummaryResult summaryResult = offloadSummarizationLlmExecutor.execute(
                        llm, pair.getToolName(), result);
                if (summaryResult == null) {
                    continue;
                }

                String summary = summaryResult.getSummary();
                if (summary != null && !summary.isEmpty()) {
                    manager.updateSummary(pair.getNodeId(), pair.getToolCallId(), summary, summaryResult.getScore());
                }
            } catch (Exception e) {
                log.warn("[OffloadSummarizer] summarize failed nodeId={}: {}", pair.getNodeId(), e.getMessage());
            }
        }
    }
}