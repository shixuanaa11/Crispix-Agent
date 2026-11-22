package com.jd.genie.agent.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.agent.compression.ContextCompressionService;
import com.jd.genie.agent.compression.ObservationMaskingService;
import com.jd.genie.agent.dto.Memory;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.enums.AgentState;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.printer.Printer;
import com.jd.genie.agent.tool.ToolCollection;
import com.jd.genie.agent.util.RelayErrorUtil;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.agent.util.ThreadUtil;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.agent.memory.pipeline.MemoryPipeline;
import com.jd.genie.model.dto.FileInformation;
import com.jd.genie.service.ContextWindowMeter;
import lombok.Data;
import lombok.experimental.Accessors;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

/**
 * 代理基类 - 管理代理状态和执行的基础类
 */
@Slf4j
@Data
@Accessors(chain = true)
public abstract class BaseAgent {

    // 核心属性
    private String name;
    private String description;
    private String systemPrompt;
    private String nextStepPrompt;
    public ToolCollection availableTools = new ToolCollection();
    private Memory memory = new Memory();
    protected LLM llm;
    protected AgentContext context;

    // 执行控制
    private AgentState state = AgentState.IDLE;
    private int maxSteps = 10;
    private int currentStep = 0;
    private int duplicateThreshold = 2;

    // emitter
    Printer printer;

    // digital employee prompt
    private String digitalEmployeePrompt;

    // 是否支持多模态（只在 Planning 和 React 思考阶段开启）
    private boolean isMultimodal = false;

    protected MemoryPipeline memoryPipeline() {
        return context != null ? context.getMemoryPipeline() : null;
    }

    /**
     * 当前 Agent 的运行时上下文（可能为 null，调用方需判空）。
     */
    public AgentContext getContext() {
        return context;
    }

    /**
     * v7 P2：每轮用户消息开始时触发 L1.5 任务边界判定。
     *
     * 仅在记忆开启时生效；否则为 no-op，保证旧 MySQL 注入链路不受影响。PlanSolve 内部 planning/executor 复用同一 turnIndex，
     * 由 TaskBoundaryJudge 做轮次去重。
     */
    protected void triggerTaskBoundary() {
        try {
            MemoryPipeline pipeline = memoryPipeline();
            if (pipeline == null || pipeline.taskBoundary() == null) {
                return;
            }
            GenieConfig config = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            if (!config.isMemoryEnabled()) {
                return;
            }
            String workspaceId = context != null ? context.getSessionId() : null;
            if (workspaceId == null || workspaceId.isEmpty()) {
                return;
            }
            int turnIndex = context != null ? context.getTurnIndex() : -1;
            pipeline.taskBoundary().judgeAndTransition(workspaceId,
                    config.getMemoryOffloadAgentName(), memory.getMessages(), turnIndex);
            // L1.5 判定完成后顺带检查 L2 触发
            pipeline.canvas().maybeTrigger(workspaceId, config.getMemoryOffloadAgentName());
        } catch (Exception e) {
            log.debug("[TaskBoundary] triggerTaskBoundary skipped: {}", e.getMessage());
        }
    }

    /**
     * 本 Agent 最近一次 think() 后的上下文窗口快照。
     */
    private com.jd.genie.model.dto.ContextBreakdown lastContextBreakdown;

    /**
     * 计量当前上下文窗口分层用量并上报（SSE 实时推送 + 带节流落库）。
     */
    protected void reportContextWindow(String filesText, String skillsText) {
        try {
            ContextWindowMeter meter = SpringContextHolder.getApplicationContext()
                    .getBean(ContextWindowMeter.class);
            com.jd.genie.model.dto.ContextBreakdown bd =
                    meter.measureAndReport(this, filesText, skillsText);
            if (bd != null) {
                this.lastContextBreakdown = bd;
            }
        } catch (Exception e) {
            log.debug("[ContextWindowMeter] report skipped: {}", e.getMessage());
        }
    }

    /**
     * 执行单个步骤
     */
    public abstract String step();

    /**
     * 运行代理主循环
     */
    public String run(String query) {
        setState(AgentState.IDLE);

        if (!query.isEmpty()) {
            // 构建带附件描述的查询
            String queryWithAttachments = buildQueryWithAttachments(query);

            // 如果开启多模态且有上传图片，传递多图
            if (isMultimodal && hasUploadedImages()) {
                List<String> imageUrls = getUploadedImageUrls();
                log.info("{} {} 传递多图到模型, 图片数量: {}", context.getRequestId(), getName(), imageUrls.size());
                updateMemoryWithImages(RoleType.USER, queryWithAttachments, imageUrls);
            } else {
                updateMemory(RoleType.USER, queryWithAttachments, null);
            }

            // v7 P2：每轮 run(query) 开始触发 L1.5 门禁
            triggerTaskBoundary();
        }

        List<String> results = new ArrayList<>();
        try {
            while (currentStep < maxSteps && state != AgentState.FINISHED) {
                currentStep++;
                log.info("{} {} Executing step {}/{}", context.getRequestId(), getName(), currentStep, maxSteps);
                // 先做 observation masking（低风险去 bulk），仍超阈值时再 compaction（摘要）
                maskObservationsIfNeeded();
                compressMemoryIfNeeded();
                String stepResult = step();
                results.add(stepResult);
            }

            if (currentStep >= maxSteps) {
                currentStep = 0;
                state = AgentState.IDLE;
                results.add("Terminated: Reached max steps (" + maxSteps + ")");
            }
        } catch (Exception e) {
            state = AgentState.ERROR;
            throw e;
        }

        return results.isEmpty() ? "No steps executed" : results.get(results.size() - 1);
    }

    /**
     * 更新代理记忆
     */
    public void updateMemory(RoleType role, String content, String imageUrl, Object... args) {
        Message message;
        switch (role) {
            case USER:
                message = Message.userMessage(content, imageUrl);
                break;
            case SYSTEM:
                message = Message.systemMessage(content, imageUrl);
                break;
            case ASSISTANT:
                message = Message.assistantMessage(content, imageUrl);
                break;
            case TOOL:
                message = Message.toolMessage(content, (String) args[0], imageUrl);
                break;
            default:
                throw new IllegalArgumentException("Unsupported role type: " + role);
        }
        memory.addMessage(message);
    }

    public String executeTool(ToolCall command) {
        Object raw = executeToolRaw(command);
        if (raw == null) return "Tool " + (command != null && command.getFunction() != null ? command.getFunction().getName() : "unknown") + " Error.";
        // 兼容旧路径：ToolOutput 只取 llmResult，其余直接 toString
        if (raw instanceof com.jd.genie.agent.dto.tool.ToolOutput out) {
            return out.getLlmResult() != null ? out.getLlmResult() : "";
        }
        return raw.toString();
    }

    /**
     * 执行单个工具，保留原始返回对象（可能是 {@link com.jd.genie.agent.dto.tool.ToolOutput} 或 String）。
     */
    public Object executeToolRaw(ToolCall command) {
        if (command == null || command.getFunction() == null || command.getFunction().getName() == null) {
            return "Error: Invalid function call format";
        }
        String name = command.getFunction().getName();
        try {
            ObjectMapper mapper = new ObjectMapper();
            Object args = mapper.readValue(command.getFunction().getArguments(), Object.class);
            Object result = availableTools.execute(name, args);
            log.info("{} execute tool: {} result type={}", context.getRequestId(), name,
                    result == null ? "null" : result.getClass().getSimpleName());
            return Objects.requireNonNullElse(result, "Tool " + name + " returned null.");
        } catch (Exception e) {
            log.error("{} execute tool {} failed ", context.getRequestId(), name, e);
            return "Error: " + RelayErrorUtil.fromException(e);
        }
    }

    /**
     * 并发执行多个工具调用命令并返回执行结果（旧接口，返回 String，供非 React Agent 使用）。
     */
    public Map<String, String> executeTools(List<ToolCall> commands) {
        Map<String, String> result = new ConcurrentHashMap<>();
        CountDownLatch taskCount = ThreadUtil.getCountDownLatch(commands.size());
        for (ToolCall tooCall : commands) {
            ThreadUtil.execute(() -> {
                result.put(tooCall.getId(), executeTool(tooCall));
                taskCount.countDown();
            });
        }
        ThreadUtil.await(taskCount);
        return result;
    }

    /**
     * 并发执行多个工具调用命令，保留原始返回对象（供 ReactImplAgent 使用）。
     */
    public Map<String, Object> executeToolsRaw(List<ToolCall> commands) {
        Map<String, Object> result = new ConcurrentHashMap<>();
        CountDownLatch taskCount = ThreadUtil.getCountDownLatch(commands.size());
        for (ToolCall tooCall : commands) {
            ThreadUtil.execute(() -> {
                result.put(tooCall.getId(), executeToolRaw(tooCall));
                taskCount.countDown();
            });
        }
        ThreadUtil.await(taskCount);
        return result;
    }

    /**
     * 更新代理记忆（支持多图）
     */
    public void updateMemoryWithImages(RoleType role, String content, List<String> imageUrls) {
        Message message = Message.userMessageWithImages(content, imageUrls);
        memory.addMessage(message);
    }

    /**
     * 判断是否有上传的图片
     */
    protected boolean hasUploadedImages() {
        if (context == null || context.getUploadFiles() == null) {
            return false;
        }
        return context.getUploadFiles().stream()
                .anyMatch(file -> isImageFile(file));
    }

    /**
     * 获取上传的图片 URL 列表
     */
    protected List<String> getUploadedImageUrls() {
        if (context == null || context.getUploadFiles() == null) {
            return new ArrayList<>();
        }
        return context.getUploadFiles().stream()
                .filter(file -> isImageFile(file))
                .map(FileInformation::getOssUrl)
                .filter(url -> url != null && !url.isEmpty())
                .collect(Collectors.toList());
    }

    /**
     * 判断文件是否为图片
     */
    private boolean isImageFile(FileInformation file) {
        if (file == null) return false;

        // 优先通过 fileType 判断
        String fileType = file.getFileType();
        if (fileType != null && !fileType.isEmpty()) {
            String lowerType = fileType.toLowerCase();
            return lowerType.startsWith("image/") ||
                    lowerType.equals("image") ||
                    lowerType.matches("jpg|jpeg|png|gif|webp|bmp");
        }

        // 通过文件后缀判断
        String fileName = file.getFileName();
        if (fileName != null && !fileName.isEmpty()) {
            String lowerName = fileName.toLowerCase();
            return lowerName.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp)$");
        }

        return false;
    }

    /**
     * 每轮 step 前检查 token 预算；超阈值时执行滑动窗口压缩。
     *
     * 压缩条件同时满足：
     * - 配置中 context.compression_enabled=true（默认 true）
     * - llm 已初始化且 maxInputTokens > 0
     * - Memory token 占用 ≥ maxInputTokens × compressionThreshold（默认 75%）
     */
    /**
     * 对 message history 中较早的冗长工具输出做选择性折叠（observation masking）。
     * 在 compressMemoryIfNeeded 之前调用：先用低风险方式去掉低价值 bulk，再考虑摘要压缩。
     */
    protected void maskObservationsIfNeeded() {
        try {
            ObservationMaskingService svc = SpringContextHolder.getApplicationContext()
                    .getBean(ObservationMaskingService.class);
            svc.maskObservations(memory.getMessages());
        } catch (Exception e) {
            log.debug("[ObservationMasking] skipped: {}", e.getMessage());
        }
    }

    protected void compressMemoryIfNeeded() {
        if (llm == null || llm.getMaxInputTokens() == null || llm.getMaxInputTokens() <= 0) {
            return;
        }
        GenieConfig config = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);

        // v7 P3：offload-L3 开启时走新三级压缩，skip 旧 ContextCompressionService
        if (config.isMemoryOffloadL3Active()) {
            compressWithOffloadL3(config);
            return;
        }

        if (!config.isContextCompressionEnabled()) {
            return;
        }
        boolean exceeded = llm.getTokenCounter().exceedsThreshold(
                memory.getMessages(),
                llm.getMaxInputTokens(),
                config.getContextCompressionThreshold()
        );
        if (!exceeded) {
            return;
        }
        log.info("[ContextCompression] token budget exceeded, compressing memory for agent={} requestId={}",
                getName(), context != null ? context.getRequestId() : "?");
        ContextCompressionService svc = SpringContextHolder.getApplicationContext()
                .getBean(ContextCompressionService.class);
        List<Message> compressed = svc.compress(
                memory.getMessages(),
                llm,
                context,
                config.getContextKeepRecentRounds(),
                config.getContextCompressionPrompt()
        );
        memory.getMessages().clear();
        memory.addMessages(compressed);
    }

    /**
     * v7 P3：offload-L3 三级压缩链路（对齐后端 llm-input-l3.ts）。
     *
     * 触发时机与旧链路一致（每轮循环入口），但决策改为：
     * fast-path heuristic 跳过 → 精确计数 → mild（score 级联替换 tool_result）→
     * aggressive（头删 + history mmd 补偿）→ emergency（头删 + 尾删 + 截断）。
     */
    private void compressWithOffloadL3(GenieConfig config) {
        try {
            com.jd.genie.agent.memory.offload.OffloadL3Compressor l3 = SpringContextHolder
                    .getApplicationContext().getBean(com.jd.genie.agent.memory.offload.OffloadL3Compressor.class);
            String workspaceId = context != null ? context.getSessionId() : null;
            if (workspaceId == null || workspaceId.isEmpty()) {
                return;
            }
            l3.checkAndCompress(memory.getMessages(), llm.getMaxInputTokens(),
                    workspaceId, config.getMemoryOffloadAgentName());
        } catch (Exception e) {
            log.debug("[OffloadL3] compress skipped: {}", e.getMessage());
        }
    }

    protected void addNextStepToMemory(String nextStepContent) {
        memory.getMessages().removeIf(Message::isEphemeral);
        memory.addMessage(Message.ephemeralUserMessage(nextStepContent));
    }

    /**
     * 构建带附件描述的查询内容
     * 将用户上传的附件信息明确添加到提示词中
     */
    protected String buildQueryWithAttachments(String query) {
        if (context == null || context.getUploadFiles() == null || context.getUploadFiles().isEmpty()) {
            return query;
        }

        StringBuilder attachmentDesc = new StringBuilder();
        attachmentDesc.append("\n\n【本轮上传的附件】\n");

        int index = 1;
        for (FileInformation file : context.getUploadFiles()) {
            attachmentDesc.append(index++).append(". ");
            if (file.getFileName() != null && !file.getFileName().isEmpty()) {
                attachmentDesc.append("文件名: ").append(file.getFileName());
            }
            if (file.getFileType() != null && !file.getFileType().isEmpty()) {
                attachmentDesc.append(", 类型: ").append(file.getFileType());
            }
            // 文本通道：优先输出 fileId，fileId 为空时降级到 URL（兼容旧数据）
            if (file.getFileId() != null && !file.getFileId().isEmpty()) {
                attachmentDesc.append(", fileId: ").append(file.getFileId());
            } else if (file.getOssUrl() != null && !file.getOssUrl().isEmpty()) {
                attachmentDesc.append(", URL: ").append(file.getOssUrl());
            }
            if (file.getFileDesc() != null && !file.getFileDesc().isEmpty()) {
                attachmentDesc.append(", 描述: ").append(file.getFileDesc());
            }
            attachmentDesc.append("\n");
        }
        attachmentDesc.append("（详细信息见 System Prompt 中的 <session_files>）\n");

        return query + attachmentDesc;
    }

}