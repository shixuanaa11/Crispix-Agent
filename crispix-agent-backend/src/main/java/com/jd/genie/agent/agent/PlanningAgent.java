package com.jd.genie.agent.agent;

import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.dto.tool.ToolCall;
import com.jd.genie.agent.dto.tool.ToolChoice;
import com.jd.genie.agent.enums.AgentState;
import com.jd.genie.agent.enums.RoleType;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.injection.MemoryInjectionContext;
import com.jd.genie.agent.memory.injection.MemoryPromptPlaceholders;
import com.jd.genie.agent.memory.injection.dto.InjectionResult;
import com.jd.genie.agent.prompt.PlanningPrompt;
import com.jd.genie.agent.skill.SkillSnapshot;
import com.jd.genie.agent.skill.SkillSnapshotService;
import com.jd.genie.agent.tool.BaseTool;
import com.jd.genie.agent.tool.common.PlanningTool;
import com.jd.genie.agent.util.FileManifestRenderer;
import com.jd.genie.agent.util.SpringContextHolder;
import com.jd.genie.config.GenieConfig;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * 规划代理 - 创建和管理任务计划的代理
 */
@Slf4j
@Data
@EqualsAndHashCode(callSuper = true)
public class PlanningAgent extends ReActAgent {

    private List<ToolCall> toolCalls;
    private Integer maxObserve;
    private PlanningTool planningTool = new PlanningTool();
    private Boolean isColseUpdate;
    private String systemPromptSnapshot;
    private String nextStepPromptSnapshot;
    private String planId;
    private final SkillSnapshotService skillSnapshotService =
            SpringContextHolder.getApplicationContext().getBean(SkillSnapshotService.class);

    public PlanningAgent(AgentContext context) {
        setName("planning");
        setDescription("An agent that creates and manages plans to solve tasks");
        ApplicationContext applicationContext = SpringContextHolder.getApplicationContext();
        GenieConfig genieConfig = applicationContext.getBean(GenieConfig.class);

        StringBuilder toolPrompt = new StringBuilder();
        for (BaseTool tool : context.getToolCollection().getToolMap().values()) {
            toolPrompt.append(String.format("工具名：%s 工具描述：%s\n", tool.getName(), tool.getDescription()));
        }

        String promptKey = "default";
        String nextPromptKey = "default";
        setSystemPrompt(genieConfig.getPlannerSystemPromptMap().getOrDefault(promptKey, PlanningPrompt.SYSTEM_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{sopPrompt}}", context.getSopPrompt()));
        setNextStepPrompt(genieConfig.getPlannerNextStepPromptMap().getOrDefault(nextPromptKey, PlanningPrompt.NEXT_STEP_PROMPT)
                .replace("{{tools}}", toolPrompt.toString())
                .replace("{{query}}", context.getQuery())
                .replace("{{date}}", context.getDateInfo())
                .replace("{{sopPrompt}}", context.getSopPrompt()));

        setSystemPromptSnapshot(getSystemPrompt());
        setNextStepPromptSnapshot(getNextStepPrompt());

        setPrinter(context.printer);
        setMaxSteps(genieConfig.getPlannerMaxSteps());
        setLlm(new LLM(genieConfig.getPlannerModelName(), ""));

        setContext(context);
        setIsColseUpdate("1".equals(genieConfig.getPlanningCloseUpdate()));
        // 开启多模态支持，规划阶段需要看到用户上传的图片
        setMultimodal(true);

        // 初始化工具集合
        availableTools.addTool(planningTool);
        planningTool.setAgentContext(context);

        if (genieConfig.isMemoryEnabled()) {
            log.info("[Memory][PlanningAgent] Memory v5 已开启 sessionId={} conversationId={}",
                    context.getSessionId(), context.getConversationId());
        }
    }

    @Override
    public boolean think() {
        long startTime = System.currentTimeMillis();
        String filesStr = FileManifestRenderer.render(context);
        InjectionResult injection = InjectionResult.EMPTY;
        if (memoryPipeline() != null) {
            injection = memoryPipeline().prompt().build(context);
            MemoryInjectionContext.apply(context, injection);
            log.info("[Memory][PlanningAgent] think 记忆注入 turnIndex={} sessionId={} userId={} "
                            + "userPersonaChars={} sceneChars={} recalledChars={}",
                    context.getTurnIndex(), context.getSessionId(), context.getUserId(),
                    injection.userPersona().length(), injection.scene().length(), injection.recalledMemory().length());
        } else {
            MemoryInjectionContext.clear(context);
        }

        setSystemPrompt(MemoryPromptPlaceholders.applySystemPlaceholders(getSystemPromptSnapshot(), filesStr, injection));
        setNextStepPrompt(MemoryPromptPlaceholders.applyNextStepPlaceholders(getNextStepPromptSnapshot(), filesStr, injection));
        log.info("{} planer fileStr {}", context.getRequestId(), filesStr);

        // Skills：规划阶段注入可用技能列表，让 planner 在制定计划时能感知到技能能力
        SkillSnapshot snapshot = skillSnapshotService.getOrBuild(context, getName());
        if (snapshot != null && snapshot.getSkillsPrompt() != null && !snapshot.getSkillsPrompt().isEmpty()) {
            setSystemPrompt(getSystemPrompt() + snapshot.getSkillsPrompt());
        }

        // system prompt 完全重建后计量上下文窗口分层用量（SSE 推送 + 落库）
        reportContextWindow(filesStr, snapshot != null ? snapshot.getSkillsPrompt() : null);

        // 关闭了动态更新Plan，直接执行下一个task
        if (isColseUpdate) {
            if (Objects.nonNull(planningTool.getPlan())) {
                planningTool.stepPlan();
                return true;
            }
        }

        try {
            if (!getMemory().getLastMessage().getRole().equals(RoleType.USER)) {
                Message userMsg = Message.userMessage(getNextStepPrompt(), null);
                getMemory().addMessage(userMsg);
            }

            context.setStreamMessageType("plan_thought");
            CompletableFuture<LLM.ToolCallResponse> future = getLlm().askTool(context,
                    getMemory().getMessages(),
                    Message.systemMessage(getSystemPrompt(), null),
                    availableTools,
                    ToolChoice.AUTO, null, context.getIsStream(), 300
            );

            LLM.ToolCallResponse response = future.get();
            // 确保 toolCalls 不为 null，如果响应中没有 toolCalls，初始化为空列表
            List<ToolCall> responseToolCalls = response.getToolCalls();
            if (responseToolCalls == null) {
                responseToolCalls = new ArrayList<>();
            }
            setToolCalls(responseToolCalls);

            // 非流式：LLM 非流式 askTool 不打 SSE，此处发含 usage 的 plan_thought。
            // 流式：由 LLM 流式收尾 send(isFinal=true, usage) 落库 token，此处不再发送，避免与末包重复持久化。
            if (!context.getIsStream()) {
                if (response.getContent() != null && !response.getContent().isEmpty()) {
                    printer.send(null, "plan_thought", response.getContent(), null, true, response.getUsage());
                } else if (response.getUsage() != null) {
                    printer.send(null, "plan_thought", "", null, true, response.getUsage());
                }
            }

            // 记录响应信息
            log.info("{} {}'s thoughts: {}", context.getRequestId(), getName(), response.getContent());
            log.info("{} {} selected {} tools to use", context.getRequestId(), getName(),
                    response.getToolCalls() != null ? response.getToolCalls().size() : 0);

            // 创建并添加助手消息
            Message assistantMsg = response.getToolCalls() != null && !response.getToolCalls().isEmpty() && !"struct_parse".equals(llm.getFunctionCallType()) ?
                    Message.fromToolCalls(response.getContent(), response.getToolCalls()) :
                    Message.assistantMessage(response.getContent(), null);

            getMemory().addMessage(assistantMsg);

        } catch (Exception e) {
            log.error("{} think error ", context.getRequestId(), e);
            // 确保 toolCalls 被初始化为空列表，避免后续 NullPointerException
            if (toolCalls == null) {
                setToolCalls(new ArrayList<>());
            }
            // 设置错误状态，避免无限循环
            setState(AgentState.ERROR);
        }

        return true;
    }

    @Override
    public String act() {
        // 关闭了动态更新Plan，直接执行下一个task
        if (isColseUpdate) {
            if (Objects.nonNull(planningTool.getPlan())) {
                return getNextTask();
            }
        }

        // 检查 toolCalls 是否为 null 或空，避免 NullPointerException
        if (toolCalls == null || toolCalls.isEmpty()) {
            log.warn("{} {} no tool calls available, setting state to FINISHED", context.getRequestId(), getName());
            setState(AgentState.FINISHED);
            // 如果已经有 plan，尝试返回下一个任务
            if (Objects.nonNull(planningTool.getPlan())) {
                return getNextTask();
            }
            // 返回最后一条消息的内容
            if (!getMemory().getMessages().isEmpty()) {
                return getMemory().getLastMessage().getContent();
            }
            return "No tool calls available and no plan created.";
        }

        List<String> results = new ArrayList<>();
        long startTime = System.currentTimeMillis();
        for (ToolCall toolCall : toolCalls) {
            String result = executeTool(toolCall);
            if (maxObserve != null) {
                result = result.substring(0, Math.min(result.length(), maxObserve));
            }
            results.add(result);

            // 添加工具响应到记忆
            if ("struct_parse".equals(llm.getFunctionCallType())) {
                String content = getMemory().getLastMessage().getContent();
                getMemory().getLastMessage().setContent(content + "\n 工具执行结果为:\n" + result);
            } else { // function_call
                Message toolMsg = Message.toolMessage(
                        result,
                        toolCall.getId(),
                        null
                );
                getMemory().addMessage(toolMsg);
            }
        }


        if (Objects.nonNull(planningTool.getPlan())) {
            if (isColseUpdate) {
                planningTool.stepPlan();
            }
            return getNextTask();
        }

        return String.join("\n\n", results);
    }


    /**
     * 从当前 Plan 取下一步任务（不触发 LLM 重新规划）。
     *
     * <p>PlanSolve Checkpoint-Resume 恢复模式调用：任务中断恢复后，直接基于
     * message_plan 表恢复的 Plan 结构取 in_progress 步骤，而不是重新规划。
     *
     * <p>返回语义：
     * <ul>
     *   <li>{@code "finish"}：所有步骤均 completed（已完成的 checkpoint 防呆，恢复后直接收尾）</li>
     *   <li>当前 in_progress 步骤文本（可能含 {@code <sep>} 多步分隔）</li>
     *   <li>{@code ""}：Plan 无 in_progress 步骤（异常态，调用方需兜底）</li>
     * </ul>
     */
    public String getNextTask() {
        boolean allComplete = true;
        for (String status : planningTool.getPlan().getStepStatus()) {
            if (!"completed".equals(status)) {
                allComplete = false;
                break;
            }
        }

        if (allComplete) {
            setState(AgentState.FINISHED);
            printer.send("plan", planningTool.getPlan());
            return "finish";
        }

        if (!planningTool.getPlan().getCurrentStep().isEmpty()) {
            setState(AgentState.FINISHED);
            String[] currentSteps = planningTool.getPlan().getCurrentStep().split("<sep>");
            printer.send("plan", planningTool.getPlan());
            Arrays.stream(currentSteps).forEach(step -> printer.send("task", step));
            return planningTool.getPlan().getCurrentStep();
        }
        return "";
    }

    @Override
    public String run(String request) {
        if (Objects.isNull(planningTool.getPlan())) {
            GenieConfig genieConfig = SpringContextHolder.getApplicationContext().getBean(GenieConfig.class);
            request = genieConfig.getPlanPrePrompt() + request;
        }
        return super.run(request);
    }
}