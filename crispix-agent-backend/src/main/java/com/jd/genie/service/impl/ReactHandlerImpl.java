package com.jd.genie.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.ReActAgent;
import com.jd.genie.agent.agent.ReactImplAgent;
import com.jd.genie.agent.agent.SummaryAgent;
import com.jd.genie.agent.dto.File;
import com.jd.genie.agent.dto.TaskSummaryResult;
import com.jd.genie.agent.enums.AgentType;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.model.dto.ContextBreakdown;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.agent.memory.pipeline.MemoryPipeline;
import com.jd.genie.agent.memory.pipeline.MemoryPipelineFactory;
import com.jd.genie.agent.memory.history.dto.HistoryHydrationResult;
import com.jd.genie.agent.memory.support.MemoryTurnSupport;
import com.jd.genie.agent.memory.write.TurnFinishCommand;
import com.jd.genie.agent.stream.AgentStreamEventAppender;
import com.jd.genie.agent.stream.MessageSessionRunCoordinator;
import com.jd.genie.service.AgentHandlerService;
import com.jd.genie.util.ProductFileHelper;
import com.jd.genie.config.GenieConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.*;

@Slf4j
@Component
public class ReactHandlerImpl implements AgentHandlerService {

    @Autowired
    private MessageSessionService messageSessionService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private GenieConfig genieConfig;

    @Autowired
    private MemoryPipelineFactory memoryPipelineFactory;

    @Autowired
    private MessageSessionRunCoordinator messageSessionRunCoordinator;

    @Autowired
    private AgentStreamEventAppender agentStreamEventAppender;

    @Override
    public String handle(AgentContext agentContext, AgentRequest request) {

        MemoryPipeline memoryPipeline = openMemoryPipeline(agentContext, request);

        ReActAgent executor = new ReactImplAgent(agentContext);
        SummaryAgent summary = new SummaryAgent(agentContext);
        summary.setSystemPrompt(summary.getSystemPrompt().replace("{{query}}", request.getQuery()));

        HistoryHydrationResult hydration = HistoryHydrationResult.skipped();
        if (memoryPipeline != null) {
            hydration = memoryPipeline.history().hydrate(executor, agentContext);
            agentContext.setTurnIndex(memoryPipeline.resolveTurnIndex(executor));
        }

        log.info("[Memory][ReactHandler] 轮次开始 conversationId={} sessionId={} turnIndex={} "
                        + "hydrateStrategy={} hydrateMessages={} memoryEnabled={}",
                request.getAppId(), request.getSessionId(), agentContext.getTurnIndex(),
                hydration.strategy(), hydration.turnsInjected(), genieConfig.isMemoryEnabled());

        TaskSummaryResult result = null;
        try {
            executor.run(request.getQuery());
            result = summary.summaryTaskResult(executor.getMemory().getMessages(), request.getQuery());

            Map<String, Object> taskResult = new HashMap<>();
            taskResult.put("taskSummary", result.getTaskSummary());

            if (CollectionUtils.isEmpty(result.getFiles())) {
                if (!CollectionUtils.isEmpty(agentContext.getProductFiles())) {
                    List<File> fileResponses = agentContext.getProductFiles();
                    fileResponses.removeIf(file -> Objects.nonNull(file) && file.getIsInternalFile());
                    Collections.reverse(fileResponses);
                    taskResult.put("fileList", fileResponses);
                }
            } else {
                taskResult.put("fileList", result.getFiles());
            }

            agentContext.getPrinter().send(null, "result", taskResult, null, true,
                    result.getUsage());
        } finally {
            List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
            String assistantText = result != null ? result.getTaskSummary() : "";
            finishMemoryTurn(memoryPipeline, request.getAppId(), request.getQuery(), assistantText,
                    productFiles, executor.getLlm(), agentContext, executor);
            saveRoundContextSnapshot(request.getSessionId(), executor.getLastContextBreakdown());
            messageSessionRunCoordinator.markCompleted(request.getSessionId());
            agentStreamEventAppender.resetSessionSeq(request.getSessionId());
        }
        return "";
    }

    private MemoryPipeline openMemoryPipeline(AgentContext agentContext, AgentRequest request) {
        if (!memoryPipelineFactory.isAvailable()) {
            log.info("[Memory][ReactHandler] 记忆能力均未开启 conversationId={}", request.getAppId());
            return null;
        }
        MemoryPipeline memoryPipeline = memoryPipelineFactory.open(
                request.getAppId(),
                request.getAppId(),
                request.getSessionId());
        agentContext.setMemoryPipeline(memoryPipeline);
        log.info("[Memory][ReactHandler] MemoryPipeline 已打开 conversationId={} sandboxSessionId={} memoryEnabled={}",
                request.getAppId(), request.getAppId(), genieConfig.isMemoryEnabled());
        return memoryPipeline;
    }

    @Override
    public Boolean support(AgentContext agentContext, AgentRequest request) {
        return AgentType.REACT.getValue().equals(request.getAgentType());
    }

    private void saveRoundContextSnapshot(String sessionId, ContextBreakdown bd) {
        if (sessionId == null || bd == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(bd);
            messageSessionService.saveContextBreakdown(sessionId, json);
            log.debug("[ReactHandler] 轮次上下文快照已写入 sessionId={} modelWindow={} promptTokens={}",
                    sessionId, bd.getModelWindow(), bd.getPromptTokens());
        } catch (Exception e) {
            log.warn("[ReactHandler] 轮次上下文快照写入失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    private void finishMemoryTurn(MemoryPipeline memoryPipeline, String conversationId, String userQuery,
                                  String assistantText, List<File> productFiles,
                                  com.jd.genie.agent.llm.LLM llm, AgentContext agentContext,
                                  ReActAgent executor) {
        if (memoryPipeline == null) {
            return;
        }
        try {
            memoryPipeline.writer().finishTurn(TurnFinishCommand.builder()
                    .conversationId(conversationId)
                    .userQuery(userQuery)
                    .assistantText(assistantText)
                    .toolNames(MemoryTurnSupport.collectToolNames(executor))
                    .productFiles(productFiles)
                    .turnIndex(agentContext != null ? agentContext.getTurnIndex() : 1)
                    .llm(llm)
                    .agentContext(agentContext)
                    .runtimeMessages(MemoryTurnSupport.snapshotForCheckpoint(
                            executor.getMemory(), assistantText))
                    .build());
            memoryPipeline.close();
            log.info("[Memory][ReactHandler] MemoryPipeline 回合收尾完成 conversationId={}", conversationId);
        } catch (Exception e) {
            log.warn("[Memory][ReactHandler] MemoryPipeline 回合收尾失败 conversationId={}: {}",
                    conversationId, e.getMessage());
        }
    }
}
