package com.jd.genie.agent.agent;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.dto.tool.ToolChoice;
import com.jd.genie.agent.dto.tool.ToolStatusEvent;
import com.jd.genie.agent.enums.AgentState;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.enums.ToolStatus;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.pipeline.MemoryPipeline;
import com.jd.genie.agent.prompt.ToolCallPrompt;
import com.jd.genie.agent.skill.SkillSnapshot;
import com.jd.genie.agent.skill.SkillSnapshotService;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.FileManifestRenderer;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolParamSummarizer;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.model.response.AgentResponse;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;

import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 工具调用代理 - 处理工具/函数调用的基础代理类
 */
@Data
@Slf4j
@EqualsAndHashCode(callSuper = true)
public class ExecutorAgent extends ReActAgent {

    private List<ToolCall> toolCalls;
    private Integer maxObserve;
    private String systemPromptSnapshot;
    private String nextStepPromptSnapshot;

    private Integer taskId;

    private final SkillSnapshotService skillSnapshotService;

    // ──────────────── Memory v5: 读写门面 ────────────────
    private MemoryPipeline memoryPipeline;

    public ExecutorAgent(AgentContext context) {
        setName("executor");
        setDescription("an agent that can execute tool calls.");
        setContext(context);
        setTaskId(0);
        ApplicationContext applicationContext = SpringContextHolder.getApplicationContext();
        if (applicationContext == null) {
            this.skillSnapshotService = null;
            return;
        }
        this.skillSnapshotService = applicationContext.getBean(SkillSnapshotService.class);
        GenieConfig genieConfig = applicationContext.getBean(GenieConfig.class);

        StringBuilder toolPrompt = new StringBuilder();
        if (context != null && context.getToolCollection() != null && context.getToolCollection().getToolMap() != null) {
            for (BaseTool tool : context.getToolCollection().getToolMap().values()) {
                toolPrompt.append(String.format("工具名：%s 工具描述：%s\n", tool.getName(), tool.getDescription()));
            }
        }

        String promptKey = "default";
        String sopPromptKey = "default";
        String nextPromptKey = "default";
        setSystemPrompt(genieConfig.getExecutorSystemPromptMap().getOrDefault(promptKey, ToolCallPrompt.SYSTEM_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{task}}", context.getTask() != null ? context.getTask() : context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{sopPrompt}}", context.getSopPrompt())
                .replace("{{executorSopPrompt}}", genieConfig.getExecutorSopPromptMap().getOrDefault(sopPromptKey, "")));
        setNextStepPrompt(genieConfig.getExecutorNextStepPromptMap().getOrDefault(nextPromptKey, ToolCallPrompt.NEXT_STEP_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{task}}", context.getTask() != null ? context.getTask() : context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{sopPrompt}}", context.getSopPrompt())
                .replace("{{executorSopPrompt}}", genieConfig.getExecutorSopPromptMap().getOrDefault(sopPromptKey, "")));

        setSystemPromptSnapshot(getSystemPrompt());
        setNextStepPromptSnapshot(getNextStepPrompt());

        setPrinter(context.printer);
        setMaxSteps(genieConfig.getPlannerMaxSteps());
        setLlm(new LLM(genieConfig.getExecutorModelName(), ""));

        setContext(context);
        setMaxObserve(Integer.parseInt(genieConfig.getMaxObserve()));

        // 初始化工具集合
        availableTools = context.getToolCollection();
        setDigitalEmployeePrompt(genieConfig.getDigitalEmployeePrompt());

        setTaskId(0);

        // MemoryPipeline：Handler 在 context_memory 或 memory 任一开启时注入
        this.memoryPipeline = context.getMemoryPipeline();
        if (memoryPipeline != null) {
            log.info("[Memory][ExecutorAgent] MemoryPipeline 已绑定 sessionId={} conversationId={} memoryEnabled={}",
                    context.getSessionId(), context.getConversationId(), genieConfig.isMemoryEnabled());
        }
    }

    @Override
    public boolean think() {
        String filesStr = FileManifestRenderer.render(context);
        String currentTask = context.getTask() != null ? context.getTask() : context.getQuery();

        SkillSnapshot snapshot = skillSnapshotService != null
                ? skillSnapshotService.getOrBuild(context, getName()) : null;
        String skillsPrompt = snapshot != null ? snapshot.getSkillsPrompt() : null;
        com.jd.genie.agent.context.ContextAssembler assembler = contextAssembler();
        setSystemPrompt(assembler.buildStaticSystemPrompt(
                getSystemPromptSnapshot().replace("{{task}}", currentTask), skillsPrompt));

        boolean needNextStep = getMemory().getLastMessage() == null
                || !RoleType.USER.equals(getMemory().getLastMessage().getRole());
        String ephemeralTail = assembler.buildEphemeralTail(
                getNextStepPromptSnapshot().replace("{{task}}", currentTask), filesStr, needNextStep);
        setNextStepPrompt(ephemeralTail);

        // system prompt 完全重建后计量上下文窗口分层用量（SSE 推送 + 落库）
        reportContextWindow(filesStr, skillsPrompt);

        List<Message> llmMessages = assembler.assembleMessagesForLlm(getMemory().getMessages(), ephemeralTail);

        try {
            // 获取带工具选项的响应
            log.info("{} executor ask tool {}", context.getRequestId(), JSON.toJSONString(availableTools));
            CompletableFuture<LLM.ToolCallResponse> future = getLlm().askTool(
                    context,
                    llmMessages,
                    Message.systemMessage(getSystemPrompt(), null),
                    availableTools,
                    ToolChoice.AUTO, null, false, 300
            );

            LLM.ToolCallResponse response = future.get();
            setToolCalls(response.getToolCalls());

            // 记录响应信息
            if (response.getContent() != null && !response.getContent().trim().isEmpty()) {
                String thinkResult = response.getContent();
                String subType = "taskThought";
                if (toolCalls.isEmpty()) {
                    Map<String, Object> taskSummary = new HashMap<>();
                    taskSummary.put("taskSummary", response.getContent());
                    taskSummary.put("fileList", context.getTaskProductFiles());
                    thinkResult = JSON.toJSONString(taskSummary);
                    subType = "taskSummary";
                    printer.send(null, "task_summary", taskSummary, null, true, response.getUsage());
                } else {
                    printer.send(null, "tool_thought", response.getContent(), null, true, response.getUsage());
                }
            }

            // 创建并添加助手消息
            Message assistantMsg = response.getToolCalls() != null && !response.getToolCalls().isEmpty() && !"struct_parse".equals(llm.getFunctionCallType()) ?
                    Message.fromToolCalls(response.getContent(), response.getToolCalls()) :
                    Message.assistantMessage(response.getContent(), null);
            getMemory().addMessage(assistantMsg);

        } catch (Exception e) {
            log.error("Oops! The " + getName() + "'s thinking process hit a snag: " + e.getMessage());
            getMemory().addMessage(Message.assistantMessage(
                    "Error encountered while processing: " + e.getMessage(), null));
            setState(AgentState.FINISHED);
            return false;
        }
        return true;
    }

    @Override
    public String act() {
        if (toolCalls.isEmpty()) {
            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            setState(AgentState.FINISHED);
            if ("1".equals(genieConfig.getClearToolMessage())) {
                getMemory().clearToolContext();
            }
            if (!genieConfig.getTaskCompleteDesc().isEmpty()) {
                return genieConfig.getTaskCompleteDesc();
            }
            return getMemory().getLastMessage().getContent();
        }

        // ① 执行前：推送 running 状态
        for (ToolCall command : toolCalls) {
            sendToolStatus(command, ToolStatus.RUNNING, null);
        }

        Map<String, String> toolResults = executeTools(toolCalls);
        List<String> results = new ArrayList<>();
        for (ToolCall command : toolCalls) {
            String result = toolResults.get(command.getId());
            String toolName = command.getFunction().getName();

            Map<String, Object> toolParam = JSON.parseObject(command.getFunction().getArguments(), Map.class);

            // ② 推送终态状态
            boolean failed = result == null
                    || (result.startsWith("Tool ") && result.endsWith(" Error."))
                    || result.startsWith("Error:");
            String errorMessage = failed ? (result != null ? result : "工具执行失败") : null;
            sendToolStatus(command, failed ? ToolStatus.FAILED : ToolStatus.SUCCESS, errorMessage);

            if (failed) {
                dispatchFailedToolResult(command, toolName, toolParam, errorMessage);
            }

            // ③ 非图像类工具推送 tool_result（保持现有逻辑）
            if (!failed && !Arrays.asList(
                    "gptimage2_image_generation_tool",
                    "nanobanana2_image_generation_tool",
                    "seedDream_image_editing_tool",
                    "image_ocr_tool",
                    "prompt_opt_tool",
                    "image_generation_tool").contains(toolName)) {
                printer.send("tool_result", baseToolResult(command, toolName, toolParam)
                        .toolResult(result)
                        .build(), null);
            }

            String observed = result != null ? result : "";
            observed = offloadToolOutputIfNeeded(toolName, command.getId(), observed);
            if (maxObserve != null) {
                observed = observed.substring(0, Math.min(observed.length(), maxObserve));
            }

            if ("struct_parse".equals(llm.getFunctionCallType())) {
                String content = getMemory().getLastMessage().getContent();
                getMemory().getLastMessage().setContent(content + "\n 工具执行结果为:\n" + observed);
            } else {
                getMemory().addMessage(Message.toolMessage(observed, command.getId(), null));
            }
            results.add(result != null ? result : "");
        }
        return String.join("\n\n", results);
    }

    /**
     * 发送 tool_status SSE 事件（isFinal=false，不入库）。
     */
    private void sendToolStatus(ToolCall command, ToolStatus status, String errorMessage) {
        String toolName = command.getFunction().getName();
        BaseTool tool = availableTools.getTool(toolName);
        String toolType = tool != null ? tool.getToolType() : "tool_result";
        String displayName = tool != null ? tool.getDisplayName() : toolName;

        ToolStatusEvent.ToolStatusEventBuilder builder = ToolStatusEvent.builder()
                .callId(command.getId())
                .toolName(toolName)
                .toolType(toolType)
                .displayName(displayName)
                .status(status)
                .timestamp(System.currentTimeMillis());

        if (status == ToolStatus.RUNNING) {
            builder.message(displayName + " 执行中...")
                    .paramSummary(ToolParamSummarizer.summarize(command.getFunction().getArguments()));
        } else if (status == ToolStatus.SUCCESS) {
            builder.message(displayName + " 完成");
        } else {
            builder.message(displayName + " 失败")
                    .errorMessage(errorMessage);
        }

        printer.send(null, "tool_status", builder.build(), null, false);
    }

    private void dispatchFailedToolResult(ToolCall command, String toolName,
            Map<String, Object> toolParam, String errorMessage) {
        BaseTool tool = availableTools.getTool(toolName);
        String toolType = tool != null ? tool.getToolType() : "tool_result";
        String displayName = tool != null ? tool.getDisplayName() : toolName;

        Map<String, Object> failPayload = new LinkedHashMap<>();
        failPayload.put("status", "failed");
        failPayload.put("errorMessage", errorMessage);
        failPayload.put("toolType", toolType);
        failPayload.put("displayName", displayName);
        failPayload.put("callId", command.getId());

        printer.send(toolType, baseToolResult(command, toolName, toolParam)
                .toolResult(errorMessage)
                .payload(failPayload)
                .build(), null);
    }

    private AgentResponse.ToolResult.ToolResultBuilder baseToolResult(
            ToolCall command, String toolName, Map<String, Object> toolParam) {
        BaseTool tool = availableTools.getTool(toolName);
        return AgentResponse.ToolResult.builder()
                .callId(command.getId())
                .toolName(toolName)
                .toolParam(toolParam)
                .toolType(tool != null ? tool.getToolType() : "tool_result")
                .displayName(tool != null ? tool.getDisplayName() : toolName);
    }

    @Override
    public String run(String request) {
        generateDigitalEmployee(request);
        GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
        request = genieConfig.getTaskPrePrompt() + request;
        // 更新当前task
        context.setTask(request);
        return super.run(request);
    }

}