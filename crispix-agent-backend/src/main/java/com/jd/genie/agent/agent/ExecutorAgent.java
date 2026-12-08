package com.jd.genie.agent.agent;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.dto.tool.ToolChoice;
import com.jd.genie.agent.dto.tool.ToolOutput;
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
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.agent.util.FileManifestRenderer;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolParamSummarizer;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.model.response.AgentResponse;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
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
                .replace("{{date}}", context.getDateInfo())
                .replace("{{sopPrompt}}", context.getSopPrompt())
                .replace("{{executorSopPrompt}}", genieConfig.getExecutorSopPromptMap().getOrDefault(sopPromptKey, "")));
        setNextStepPrompt(genieConfig.getExecutorNextStepPromptMap().getOrDefault(nextPromptKey, ToolCallPrompt.NEXT_STEP_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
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
            // 按当前子任务边界收窄工具集，防止“视觉理解/提示词优化”子任务越权直接生图
            ToolCollection scopedTools = filterToolsForSubTask(availableTools, currentTask);
            // 获取带工具选项的响应
            log.info("{} executor ask tool {}", context.getRequestId(), JSON.toJSONString(scopedTools));
            CompletableFuture<LLM.ToolCallResponse> future = getLlm().askTool(
                    context,
                    llmMessages,
                    Message.systemMessage(getSystemPrompt(), null),
                    scopedTools,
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

        Map<String, Object> toolResults = executeToolsRaw(toolCalls);
        List<String> results = new ArrayList<>();
        for (ToolCall command : toolCalls) {
            Object raw = toolResults.get(command.getId());
            String toolName = command.getFunction().getName();

            Map<String, Object> toolParam = JSON.parseObject(command.getFunction().getArguments(), Map.class);

            // ② 推送终态状态（关闭 loading 动画），再推送产物
            boolean failed = evaluateFailed(raw);
            String errorMessage = failed ? extractErrorMessage(raw) : null;
            sendToolStatus(command, failed ? ToolStatus.FAILED : ToolStatus.SUCCESS, errorMessage);

            if (failed) {
                dispatchFailedToolResult(command, toolName, toolParam, errorMessage);
            }

            // ③ 成功时按 ToolOutput 协议推送产物 SSE（包括 image / image_ocr / prompt_opt_tool / skill 等）
            String llmResult;
            if (raw instanceof ToolOutput out) {
                llmResult = out.getLlmResult();
                if (!failed) {
                    String eventType = out.getSseEventType() != null
                            ? out.getSseEventType().getValue() : "tool_result";
                    Map<String, Object> payload = out.getSsePayload() != null
                            ? JSON.parseObject(JSON.toJSONString(out.getSsePayload()), Map.class) : null;
                    printer.send(eventType, baseToolResult(command, toolName, toolParam)
                            .toolResult(llmResult)
                            .subType(out.getSseEventType())
                            .payload(payload)
                            .build(), out.getDigitalEmployee());
                }
            } else {
                llmResult = raw != null ? raw.toString() : "";
                if (!failed) {
                    printer.send("tool_result", baseToolResult(command, toolName, toolParam)
                            .toolResult(llmResult)
                            .build(), null);
                }
            }

            String observed = llmResult != null ? llmResult : "";
            if (maxObserve != null) {
                observed = observed.substring(0, Math.min(observed.length(), maxObserve));
            }

            if ("struct_parse".equals(llm.getFunctionCallType())) {
                String content = getMemory().getLastMessage().getContent();
                getMemory().getLastMessage().setContent(content + "\n 工具执行结果为:\n" + observed);
            } else {
                getMemory().addMessage(Message.toolMessage(observed, command.getId(), null));
            }
            results.add(llmResult != null ? llmResult : "");
        }
        if (context != null && context.isWaitingForUserInput()) {
            setState(AgentState.FINISHED);
        }
        return String.join("\n\n", results);
    }

    /**
     * 按当前子任务类型收窄可用工具，从物理上防止“纯分析/纯提示词优化”子任务越权调用生图工具。
     */
    private ToolCollection filterToolsForSubTask(ToolCollection baseTools, String currentTask) {
        if (baseTools == null || baseTools.getToolMap() == null || StringUtils.isBlank(currentTask)) {
            return baseTools;
        }
        String t = currentTask.toLowerCase(Locale.ROOT);
        boolean isAnalysisOrPromptOnly = (t.contains("视觉理解") || t.contains("提示词") || t.contains("prompt")
                || t.contains("拆解") || t.contains("分析") || t.contains("反推") || t.contains("调优"))
                && !(t.contains("文生图") || t.contains("图生图") || t.contains("图像生成") || t.contains("图像编辑")
                || t.contains("图像合成") || t.contains("图像修复") || t.contains("去水印") || t.contains("替换并渲染")
                || t.contains("最终渲染") || t.contains("生成图像") || t.contains("生成图片") || t.contains("生成主图")
                || t.contains("生成一张") || t.contains("生成海报") || t.contains("生成场景") || t.contains("出图"));

        if (!isAnalysisOrPromptOnly) {
            return baseTools;
        }

        Set<String> imageGenTools = new HashSet<>(Arrays.asList(
                "seedDream_image_editing_tool",
                "gptimage2_image_generation_tool",
                "nanobanana2_image_generation_tool"
        ));
        ToolCollection scoped = new ToolCollection();
        scoped.setAgentContext(baseTools.getAgentContext());
        for (Map.Entry<String, BaseTool> entry : baseTools.getToolMap().entrySet()) {
            if (!imageGenTools.contains(entry.getKey())) {
                scoped.addTool(entry.getValue());
            }
        }
        log.info("{} [SubTaskGuard] 当前为纯分析/提示词子任务，已屏蔽生图工具: task={}",
                context != null ? context.getRequestId() : "", currentTask);
        return scoped;
    }

    /**
     * 判断工具执行结果是否失败。
     * 优先读取 ToolOutput 结构化 failed 标志，兜底做字符串格式匹配。
     */
    private boolean evaluateFailed(Object raw) {
        if (raw == null) return true;
        if (raw instanceof ToolOutput out) {
            if (out.isFailed()) return true;
            if (out.getSseEventType() != null && out.getSsePayload() == null) return true;
            return false;
        }
        String text = raw.toString();
        return (text.startsWith("Tool ") && text.endsWith(" Error.")) || text.startsWith("Error:");
    }

    /**
     * 从工具执行结果中提取错误信息。
     */
    private String extractErrorMessage(Object raw) {
        if (raw == null) return "工具返回 null";
        if (raw instanceof ToolOutput out) {
            if (StringUtils.isNotBlank(out.getFailReason())) return out.getFailReason();
            if (StringUtils.isNotBlank(out.getLlmResult())) return out.getLlmResult();
            return "工具执行失败";
        }
        return raw.toString();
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