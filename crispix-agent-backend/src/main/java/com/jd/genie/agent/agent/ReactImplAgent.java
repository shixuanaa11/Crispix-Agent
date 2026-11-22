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
import com.jd.genie.agent.memory.injection.MemoryInjectionContext;
import com.jd.genie.agent.memory.injection.MemoryPromptPlaceholders;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import com.jd.genie.agent.memory.dto.ToolPair;
import com.jd.genie.agent.memory.write.ArtifactCapture;
import com.jd.genie.agent.prompt.ToolCallPrompt;
import com.jd.genie.agent.skill.SkillSnapshot;
import com.jd.genie.agent.skill.SkillSnapshotService;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.util.FileManifestRenderer;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ToolParamSummarizer;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.model.response.AgentResponse;
import com.jd.genie.model.dto.FileInformation;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationContext;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/**
 * 工具调用代理 - 处理工具/函数调用的基础代理类
 */
@Data
@Slf4j
@EqualsAndHashCode(callSuper = true)
public class ReactImplAgent extends ReActAgent {

    private List<ToolCall> toolCalls;
    private Integer maxObserve;
    private String systemPromptSnapshot;
    private String nextStepPromptSnapshot;
    private final SkillSnapshotService skillSnapshotService =
            SpringContextHolder.getApplicationContext().getBean(SkillSnapshotService.class);

    // ──────────────── Memory v5: 读写门面 ────────────────
    private MemoryPipeline memoryPipeline;

    // React 模式下需要排除的工具（视觉模型自带图片分析能力，无需 OCR 工具）
    private static final Set<String> EXCLUDED_TOOLS_FOR_REACT = Set.of("image_ocr_tool");

    public ReactImplAgent(AgentContext context) {
        setName("react");
        setDescription("an agent that can execute tool calls.");
        ApplicationContext applicationContext = SpringContextHolder.getApplicationContext();
        GenieConfig genieConfig = applicationContext.getBean(GenieConfig.class);

        // 过滤掉 React 模式不需要的工具
        StringBuilder toolPrompt = new StringBuilder();
        for (BaseTool tool : context.getToolCollection().getToolMap().values()) {
            if (!EXCLUDED_TOOLS_FOR_REACT.contains(tool.getName())) {
                toolPrompt.append(String.format("工具名：%s 工具描述：%s\n", tool.getName(), tool.getDescription()));
            }
        }

        String promptKey = "default";
        String nextPromptKey = "default";

        setSystemPrompt(genieConfig.getReactSystemPromptMap().getOrDefault(promptKey, ToolCallPrompt.SYSTEM_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{basePrompt}}", context.getBasePrompt()));
        setNextStepPrompt(genieConfig.getReactNextStepPromptMap().getOrDefault(nextPromptKey, ToolCallPrompt.NEXT_STEP_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{basePrompt}}", context.getBasePrompt()));

        setSystemPromptSnapshot(getSystemPrompt());
        setNextStepPromptSnapshot(getNextStepPrompt());

        setPrinter(context.printer);
        setMaxSteps(genieConfig.getReactMaxSteps());
        setLlm(new LLM(genieConfig.getReactModelName(), ""));
        setContext(context);
        // 开启多模态支持，React 思考阶段需要看到用户上传的图片
        setMultimodal(true);

        // 初始化工具集合（过滤掉不需要的工具）
        availableTools = createFilteredToolCollection(context.getToolCollection());
        setDigitalEmployeePrompt(genieConfig.getDigitalEmployeePrompt());

        // MemoryPipeline：Handler 在 context_memory 或 memory 任一开启时注入
        this.memoryPipeline = context.getMemoryPipeline();
        if (memoryPipeline != null) {
            log.info("[Memory][ReactAgent] MemoryPipeline 已绑定 sessionId={} conversationId={} memoryEnabled={}",
                    context.getSessionId(), context.getConversationId(), genieConfig.isMemoryEnabled());
        }
    }

    /**
     * 创建过滤后的工具集合，移除 React 模式不需要的工具
     */
    private com.jd.genie.agent.tool.ToolCollection createFilteredToolCollection(
            com.jd.genie.agent.tool.ToolCollection original) {
        com.jd.genie.agent.tool.ToolCollection filtered = new com.jd.genie.agent.tool.ToolCollection();
        filtered.setAgentContext(original.getAgentContext());
        filtered.setCurrentTask(original.getCurrentTask());
        filtered.setDigitalEmployees(original.getDigitalEmployees());
        
        for (Map.Entry<String, BaseTool> entry : original.getToolMap().entrySet()) {
            if (!EXCLUDED_TOOLS_FOR_REACT.contains(entry.getKey())) {
                filtered.addTool(entry.getValue());
            }
        }
        return filtered;
    }

    @Override
    public boolean think() {
        String filesStr = FileManifestRenderer.render(context);
        InjectionResult injection = InjectionResult.EMPTY;
        if (memoryPipeline != null) {
            injection = memoryPipeline.prompt().build(context);
            MemoryInjectionContext.apply(context, injection);
            log.info("[MemoryV2][ReactAgent] think 记忆注入 turnIndex={} sessionId={} userId={} "
                            + "userPersonaChars={} sceneChars={} recalledChars={}",
                    context.getTurnIndex(), context.getSessionId(), context.getUserId(),
                    injection.userPersona().length(), injection.scene().length(), injection.recalledMemory().length());
        } else {
            MemoryInjectionContext.clear(context);
        }

        setSystemPrompt(MemoryPromptPlaceholders.applySystemPlaceholders(getSystemPromptSnapshot(), filesStr, injection));
        setNextStepPrompt(MemoryPromptPlaceholders.applyNextStepPlaceholders(getNextStepPromptSnapshot(), filesStr, injection));

        // Skills（MVP）：每轮构建/刷新快照并注入 system prompt
        SkillSnapshot snapshot = skillSnapshotService.getOrBuild(context, getName());
        if (snapshot != null && snapshot.getSkillsPrompt() != null && !snapshot.getSkillsPrompt().isEmpty()) {
            setSystemPrompt(getSystemPrompt() + snapshot.getSkillsPrompt());
        }

        reportContextWindow(filesStr, snapshot != null ? snapshot.getSkillsPrompt() : null);

        if (!getMemory().getLastMessage().getRole().equals(RoleType.USER)) {
            Message userMsg = Message.userMessage(getNextStepPrompt(), null);
            getMemory().addMessage(userMsg);
        }
        try {
            // 获取带工具选项的响应
            context.setStreamMessageType("tool_thought");

            CompletableFuture<LLM.ToolCallResponse> future = getLlm().askTool(
                    context,
                    getMemory().getMessages(),
                    Message.systemMessage(getSystemPrompt(), null),
                    availableTools,
                    ToolChoice.AUTO, null, context.getIsStream(), 300
            );

            LLM.ToolCallResponse response = future.get();

            setToolCalls(response.getToolCalls());

            // 非流式：LLM 非流式 askTool 不打 SSE，此处发含 usage 的 tool_thought。
            // 流式：由 LLM 流式收尾 send(isFinal=true, usage) 落库 token，此处不再发送，避免与末包重复持久化。
            if (!context.getIsStream()) {
                if (response.getContent() != null && !response.getContent().isEmpty()) {
                    printer.send(null, "tool_thought", response.getContent(), null, true, response.getUsage());
                } else if (response.getUsage() != null) {
                    printer.send(null, "tool_thought", "", null, true, response.getUsage());
                }
            }

            // 创建并添加助手消息
            Message assistantMsg = response.getToolCalls() != null && !response.getToolCalls().isEmpty() && !"struct_parse".equals(llm.getFunctionCallType()) ?
                    Message.fromToolCalls(response.getContent(), response.getToolCalls()) :
                    Message.assistantMessage(response.getContent(), null);
            getMemory().addMessage(assistantMsg);

        } catch (Exception e) {

            log.error("{} react think error", context.getRequestId(), e);
            if (toolCalls == null) {
                setToolCalls(new ArrayList<>());
            }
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
            setState(AgentState.FINISHED);
            return getMemory().getLastMessage().getContent();
        }

        // ① 执行前：为每个工具推送 running 状态（毫秒级，让前端立即渲染骨架卡片）
        for (ToolCall command : toolCalls) {
            sendToolStatus(command, ToolStatus.RUNNING, null);
        }

        // ② 并发执行（现有逻辑不变）
        Map<String, Object> toolResults = executeToolsRaw(toolCalls);

        // ③ 逐个处理结果
        List<String> results = new ArrayList<>();
        for (ToolCall command : toolCalls) {
            Object raw = toolResults.get(command.getId());
            String toolName = command.getFunction().getName();
            Map<String, Object> toolParam = JSON.parseObject(command.getFunction().getArguments(), Map.class);

            boolean failed = evaluateFailed(raw);
            String errorMessage = failed ? extractErrorMessage(raw) : null;

            // ③-a 先推送终态状态（关闭 loading 动画），再推送产物
            sendToolStatus(command, failed ? ToolStatus.FAILED : ToolStatus.SUCCESS, errorMessage);

            if (failed) {
                dispatchFailedToolResult(command, toolName, toolParam, errorMessage);
            }

            String llmResult;
            if (raw instanceof ToolOutput out) {
                llmResult = out.getLlmResult();
                // ③-b 成功时推送产物 SSE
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

            String observedResult = llmResult != null ? llmResult : "";
            if (maxObserve != null) {
                observedResult = observedResult.substring(0, Math.min(observedResult.length(), maxObserve));
            }

            // ③-c 写入 LLM 记忆（现有逻辑）
            if ("struct_parse".equals(llm.getFunctionCallType())) {
                String content = getMemory().getLastMessage().getContent();
                getMemory().getLastMessage().setContent(content + "\n 工具执行结果为:\n" + observedResult);
            } else {
                getMemory().addMessage(Message.toolMessage(observedResult, command.getId(), null));
            }

            // ③-d 记忆写路径：工具结果 offload
            if (memoryPipeline != null) {
                String nodeId = "n_" + command.getId().replaceAll("[^a-zA-Z0-9]", "_");
                String rawResult = llmResult != null ? llmResult : "";
                ToolPair pair = ToolPair.builder()
                        .toolName(toolName)
                        .toolCallId(command.getId())
                        .nodeId(nodeId)
                        .params(toolParam)
                        .result(rawResult)
                        .timestamp(Instant.now().toString())
                        .build();
                memoryPipeline.writer().captureToolResult(pair);
            }

            // ③-e 记忆写路径：artifact_produced 事件
            emitArtifactProduced(command, llmResult, toolName);
            results.add(llmResult != null ? llmResult : "");
        }

        if (memoryPipeline != null) {
            memoryPipeline.writer().flushOffloadPending();
        }

        return String.join("\n\n", results);
    }

    /**
     * 判断工具执行结果是否失败。
     * 优先读取 ToolOutput 结构化 failed 标志，兜底做字符串格式匹配。
     */
    private boolean evaluateFailed(Object raw) {
        if (raw == null) return true;
        if (raw instanceof ToolOutput out) {
            if (out.isFailed()) return true;
            // 防御性：有类型但无 payload 视为失败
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
     *
     * @param command      当前工具调用
     * @param status       RUNNING / SUCCESS / FAILED
     * @param errorMessage 失败时的错误信息，成功/运行中传 null
     */
    private void sendToolStatus(ToolCall command, ToolStatus status, String errorMessage) {
        String toolName = command.getFunction().getName();
        BaseTool tool = availableTools.getTool(toolName);
        String toolType    = tool != null ? tool.getToolType()    : "tool_result";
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

    /**
     * 失败时补发可入库的产物事件（isFinal=true），刷新后仍可看到失败记录。
     */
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
        return super.run(request);
    }

    /**
     * Emit artifact_produced 事件到新记忆系统。
     *
     * <p>检测工具产出的文件（图片/视频等），从 llmResult 中提取 file_id / cos_url / prompt_short，
     * 写入 artifact_produced 事件并根据 media_type 注入完整描述。
     *
     * <h3>触发条件</h3>
     * <ul>
     *   <li>工具 SSE 类型为 IMAGE / VIDEO 等媒体类型</li>
     *   <li>llmResult 中包含 file_id 或 cos_url</li>
     * </ul>
     *
     * @param command   工具调用
     * @param llmResult 工具返回给 LLM 的结果
     * @param toolName  工具名称
     */
    private void emitArtifactProduced(ToolCall command, String llmResult, String toolName) {
        if (memoryPipeline == null) return;
        if (llmResult == null || llmResult.isEmpty()) return;

        String fileId = extractField(llmResult, "file_id");
        String cosUrl = extractField(llmResult, "cos_url");
        String fileName = extractField(llmResult, "file_name");
        if (StringUtils.isBlank(fileName)) {
            fileName = extractField(llmResult, "fileName");
        }

        if (StringUtils.isBlank(fileId) && StringUtils.isBlank(cosUrl)) return;

        String mediaType = inferMediaType(toolName);
        if (mediaType == null) return;

        Map<String, Object> toolParam = JSON.parseObject(command.getFunction().getArguments(), Map.class);
        String promptShort = toolParam != null ? (String) toolParam.get("prompt") : null;
        if (StringUtils.isBlank(promptShort)) {
            promptShort = toolParam != null ? (String) toolParam.get("description") : null;
        }
        if (promptShort != null && promptShort.length() > 100) {
            promptShort = promptShort.substring(0, 100) + "...";
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("file_id", fileId);
        data.put("cos_url", cosUrl);
        data.put("file_name", fileName);
        data.put("media_type", mediaType);
        data.put("prompt_short", promptShort);
        data.put("tool_name", toolName);
        data.put("turn_index", context.getTurnIndex());

        String parentFileId = toolParam != null ? (String) toolParam.get("file_id") : null;
        if (StringUtils.isBlank(parentFileId)) {
            parentFileId = toolParam != null ? (String) toolParam.get("reference_file_id") : null;
        }
        if (StringUtils.isNotBlank(parentFileId)) {
            data.put("parent_file_id", parentFileId);
        }

        String nodeId = "n_" + command.getId().replaceAll("[^a-zA-Z0-9]", "_");
        memoryPipeline.writer().captureArtifact(ArtifactCapture.builder()
                .nodeId(nodeId)
                .toolName(toolName)
                .turnIndex(context.getTurnIndex())
                .fileId(fileId)
                .cosUrl(cosUrl)
                .fileName(fileName)
                .mediaType(mediaType)
                .promptShort(promptShort)
                .parentFileId(parentFileId)
                .eventData(data)
                .productFile(com.jd.genie.agent.dto.File.builder()
                        .fileId(fileId)
                        .ossUrl(cosUrl)
                        .fileName(fileName)
                        .fileType(mediaType)
                        .description(promptShort)
                        .build())
                .build());
    }

    /**
     * 从 llmResult 中提取指定字段值。
     * 格式：file_id=xxx 或 file_id: xxx 或 "file_id":"xxx"
     */
    private String extractField(String text, String fieldName) {
        // 尝试 key=value 格式
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                fieldName + "\\s*[=:]\\s*([^\s,\n]+)").matcher(text);
        if (m.find()) return m.group(1).replaceAll("[\"']", "");

        // 尝试 JSON 格式
        m = java.util.regex.Pattern.compile("\"" + fieldName + "\"\\s*:\\s*\"([^\"]+)\"").matcher(text);
        if (m.find()) return m.group(1);

        return null;
    }

    /**
     * 从工具名称推断媒体类型。
     */
    private String inferMediaType(String toolName) {
        if (toolName == null) return null;
        if (toolName.contains("image") || toolName.contains("gptimage") || toolName.contains("nanobanana")
                || toolName.contains("seedDream") || toolName.contains("seed_dream")) {
            return "image";
        }
        if (toolName.contains("video")) return "video";
        return null;
    }

}