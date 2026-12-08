package com.jd.genie.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.agent.ExecutorAgent;
import com.jd.genie.agent.agent.PlanningAgent;
import com.jd.genie.agent.agent.SummaryAgent;
import com.jd.genie.agent.dto.File;
import com.jd.genie.agent.dto.Plan;
import com.jd.genie.agent.dto.TaskSummaryResult;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.enums.AgentState;
import com.jd.genie.agent.enums.AgentType;
import com.jd.genie.agent.util.ThreadUtil;
import com.jd.genie.config.GenieConfig;
import com.jd.genie.data.Service.MessagePlanService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.entity.MessagePlan;
import com.jd.genie.model.dto.ContextBreakdown;
import com.jd.genie.model.req.AgentRequest;
import com.jd.genie.agent.stream.AgentStreamEventAppender;
import com.jd.genie.agent.stream.MessageSessionRunCoordinator;
import com.jd.genie.service.AgentHandlerService;
import com.jd.genie.agent.memory.pipeline.MemoryPipeline;
import com.jd.genie.agent.memory.pipeline.MemoryPipelineFactory;
import com.jd.genie.agent.memory.support.MemoryTurnSupport;
import com.jd.genie.util.ProductFileHelper;
import com.mybatisflex.core.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;

/**
 * PLAN_SOLVE模式智能体处理器实现类
 *
 * 该处理器采用"规划-执行-总结"三阶段架构，通过多智能体协作完成复杂任务：
 * 1. PlanningAgent：负责任务规划和分解
 * 2. ExecutorAgent：负责具体任务执行
 * 3. SummaryAgent：负责结果总结和输出
 *
 * 核心特性：
 * - 支持迭代式任务规划和执行
 * - 支持多任务并发执行，提升处理效率
 * - 智能体状态管理和记忆共享
 * - 异常处理和资源清理
 *
 */
@Slf4j
@Component
public class PlanSolveHandlerImpl implements AgentHandlerService {

    /**
     * 系统配置，用于获取规划器最大步数等配置参数
     */
    @Autowired
    private GenieConfig genieConfig;

    @Autowired
    private MemoryPipelineFactory memoryPipelineFactory;

    @Autowired
    private MessageSessionService messageSessionService;

    @Autowired
    private MessagePlanService messagePlanService;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private MessageSessionRunCoordinator messageSessionRunCoordinator;

    @Autowired
    private AgentStreamEventAppender agentStreamEventAppender;

    /**
     * 处理PLAN_SOLVE模式的智能体请求
     *
     * 执行流程：
     * 1. 初始化三个核心智能体（规划、执行、总结）
     * 2. 执行初始规划
     * 3. 进入迭代执行循环：
     *    - 任务分解：将规划结果分割成多个子任务
     *    - 任务执行：根据任务数量选择串行或并发执行
     *    - 重新规划：基于执行结果进行下一轮规划
     *    - 终止判断：检查是否完成或需要终止
     * 4. 任务总结和结果输出
     *
     * @param agentContext 智能体上下文，包含工具集合、打印器等运行环境
     * @param request 智能体请求，包含用户查询、智能体类型等信息
     * @return 处理结果字符串（通常为空，结果通过流式输出）
     */
    @Override
    public String handle(AgentContext agentContext, AgentRequest request) {
        MemoryPipeline memoryPipeline = openMemoryPipeline(agentContext, request);

        // ========== 第一阶段：智能体初始化 ==========
        PlanningAgent planning = new PlanningAgent(agentContext);
        ExecutorAgent executor = new ExecutorAgent(agentContext);
        SummaryAgent summary = new SummaryAgent(agentContext);
        summary.setSystemPrompt(summary.getSystemPrompt().replace("{{query}}", request.getQuery()));

        if (memoryPipeline != null) {
            memoryPipeline.history().hydrate(executor, agentContext);
            memoryPipeline.history().copyHydratedMessages(executor, planning);
            agentContext.setTurnIndex(memoryPipeline.resolveTurnIndex(executor));
        }

        log.info("[Memory][PlanSolveHandler] 轮次开始 conversationId={} sessionId={} turnIndex={} memoryEnabled={}",
                request.getAppId(), request.getSessionId(), agentContext.getTurnIndex(),
                genieConfig.isMemoryEnabled());

        // ========== 变更点 1：尝试从 message_plan 恢复中断的 Plan ==========
        // PlanSolve Checkpoint-Resume：任务中断后，新会话说"继续执行"时从
        // message_plan 表恢复 Plan 结构 + stepIdx，注入 Resume Prompt 让 LLM 从断点继续。
        //
        // 恢复前置条件（缺一不可）：
        //   ① L1.5 判定 isContinuation=true —— 用户意图是延续旧任务；
        //      若用户中途开启新任务（"算了，去做别的"），判定为 false，
        //      必须跳过恢复 + 清理废弃 checkpoint，防止误恢复旧 Plan。
        //   ② message_plan 存在该 session 的 checkpoint 记录。
        boolean isResuming = false;
        int resumeStepIdx = 0;
        try {
            resumeStepIdx = loadPlanFromCheckpoint(
                    request.getSessionId(), agentContext.getQuery(), planning);
            isResuming = resumeStepIdx >= 0;
        } catch (Exception e) {
            log.warn("[PlanSolve][Checkpoint] 恢复失败，降级为正常规划 sessionId={}: {}",
                    request.getSessionId(), e.getMessage());
        }

        // ========== 第二阶段：初始规划 ==========
        // 变更点 2/3：恢复模式直接取断点步骤（不重新规划）；正常模式规划后立即存档
        String planningResult;
        if (isResuming) {
            // 恢复模式：不触发 LLM 重新规划，直接从恢复的 Plan 取 in_progress 步骤
            planningResult = planning.getNextTask();
        } else {
            planningResult = planning.run(agentContext.getQuery());
            // 初始规划完成即存档（stepIdx=0），保证任意时刻中断都有 checkpoint 可恢复
            savePlanCheckpoint(request.getSessionId(), planning, 0);
        }

        // ========== 第三阶段：迭代执行循环 ==========
        // 变更点 4：恢复模式 stepIdx 从 checkpoint 恢复（迭代计数不重置），不从 0 开始
        int stepIdx = isResuming ? resumeStepIdx : 0;
        int maxStepNum = genieConfig.getPlannerMaxSteps();
        boolean memoryTurnFinished = false;

        // 防死循环守卫（P0 修复）：若 PlanningAgent 未创建 Plan 直接给出了纯文本回答（或直接返回 finish），
        // 直接作为最终结果输出并落库记忆，绝不进入 while (stepIdx <= maxStepNum) 空转烧 Token。
        boolean hasActivePlan = planning.getPlanningTool() != null && planning.getPlanningTool().getPlan() != null;
        if (!hasActivePlan || "finish".equals(planningResult)) {
            log.info("[PlanSolve] 初始规划未创建 Plan 或已直接完成（hasActivePlan={}），跳过执行循环 sessionId={}",
                    hasActivePlan, request.getSessionId());
            deletePlanCheckpoint(request.getSessionId());
            String directAnswer = StringUtils.hasText(planningResult) && !"finish".equals(planningResult)
                    ? planningResult
                    : summary.summaryTaskResult(planning.getMemory().getMessages(), request.getQuery()).getTaskSummary();
            Map<String, Object> directResult = new HashMap<>();
            directResult.put("taskSummary", directAnswer);
            agentContext.getPrinter().send(null, "result", directResult, null, true, null);

            // 将本轮用户提问与规划器直接回复写入 executor 记忆，确保 Checkpoint 完整记录本轮对话
            executor.getMemory().addMessage(com.jd.genie.agent.dto.Message.userMessage(request.getQuery(), null));
            List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
            finishMemoryTurn(request.getAppId(), request.getQuery(), directAnswer,
                    productFiles, planning.getLlm(), agentContext, executor);
            memoryTurnFinished = true;
        }

        while (!memoryTurnFinished && stepIdx <= maxStepNum) {
            // ---------- 3.1 任务分解 ----------

            // 将规划结果按 <sep> 分隔符分割成多个子任务
            // 为每个子任务添加统一的前缀，明确任务指令
            List<String> planningResults = Arrays.stream(planningResult.split("<sep>"))
                    .map(task -> "你的任务是：" + task)
                    .collect(Collectors.toList());

            String executorResult;
            // 清空上一轮的任务产出文件列表
            agentContext.getTaskProductFiles().clear();

            // ---------- 3.2 任务执行策略选择 ----------

            if (planningResults.size() == 1) {
                // 单任务场景：直接串行执行，避免并发开销
                executorResult = executor.run(planningResults.get(0));
            } else {
                // 多任务场景：使用并发执行提升效率

                // ========== 并发执行核心逻辑 ==========

                // 线程安全的结果存储容器，key为任务内容，value为执行结果
                Map<String, String> tmpTaskResult = new ConcurrentHashMap<>();

                // 并发同步机制：确保所有子任务完成后再继续
                CountDownLatch taskCount = ThreadUtil.getCountDownLatch(planningResults.size());

                // 记录主执行器当前的记忆索引，用于后续记忆合并
                int memoryIndex = executor.getMemory().size();

                // 子执行器列表：为每个子任务创建独立的执行器实例
                List<ExecutorAgent> slaveExecutors = new ArrayList<>();

                // ---------- 3.2.1 创建并启动子任务 ----------
                for (String task : planningResults) {
                    // 为每个子任务创建独立的执行器实例
                    ExecutorAgent slaveExecutor = new ExecutorAgent(agentContext);
                    // P1 修复：slave 与 master 共用同一 MemoryPipeline，
                    // 子任务工具调用写入同一 offload-{sessionId}.jsonl，不再丢记忆
                    slaveExecutor.setMemoryPipeline(memoryPipeline);

                    // 状态继承：子执行器继承主执行器的当前状态
                    slaveExecutor.setState(executor.getState());

                    // 记忆共享：子执行器获得主执行器的所有历史记忆
                    slaveExecutor.getMemory().addMessages(executor.getMemory().getMessages());

                    // 将子执行器添加到管理列表中
                    slaveExecutors.add(slaveExecutor);

                    // 提交子任务到线程池异步执行
                    ThreadUtil.execute(() -> {
                        // 执行子任务并获取结果
                        String taskResult = slaveExecutor.run(task);
                        // 将结果存储到线程安全的结果容器中
                        tmpTaskResult.put(task, taskResult);
                        // 任务完成，计数器减一
                        taskCount.countDown();
                    });
                }

                // ---------- 3.2.2 等待所有子任务完成 ----------
                ThreadUtil.await(taskCount);

                // ---------- 3.2.3 合并子任务结果和状态 ----------
                for (ExecutorAgent slaveExecutor : slaveExecutors) {
                    // 合并子执行器的新增记忆到主执行器
                    for (int i = memoryIndex; i < slaveExecutor.getMemory().size(); i++) {
                        executor.getMemory().addMessage(slaveExecutor.getMemory().get(i));
                    }

                    // 清理子执行器记忆，释放内存
                    slaveExecutor.getMemory().clear();

                    // 更新主执行器状态为子执行器的最终状态
                    executor.setState(slaveExecutor.getState());
                }

                // 合并所有子任务的执行结果
                executorResult = String.join("\n", tmpTaskResult.values());
            }

            // 如果本步调用了 ask_user_question 等待用户交互确认，存档当前 Plan 并优雅结束本轮
            if (agentContext.isWaitingForUserInput()) {
                savePlanCheckpoint(request.getSessionId(), planning, stepIdx);
                String waitMsg = "请在上方确认卡片中选择您的偏好，提交后我将按计划继续执行。";
                Map<String, Object> waitResult = new HashMap<>();
                waitResult.put("taskSummary", waitMsg);
                agentContext.getPrinter().send(null, "result", waitResult, null, true, null);
                List<File> partialFiles = ProductFileHelper.extractProductFiles(agentContext);
                finishMemoryTurn(request.getAppId(), request.getQuery(), waitMsg, partialFiles,
                        executor.getLlm(), agentContext, executor);
                memoryTurnFinished = true;
                break;
            }

            // ---------- 3.3 重新规划 ----------

            // 基于执行结果进行下一轮规划
            planningResult = planning.run(executorResult);

            // 变更点 5：每轮迭代后存档 —— 捕获 planning.run 内部 mark_step 更新的
            // 最新 stepStatus，配合当前迭代计数写入 message_plan，供中断后恢复
            savePlanCheckpoint(request.getSessionId(), planning, stepIdx);

            // ---------- 3.4 终止条件判断 ----------

            boolean planMissingAfterReplan = planning.getPlanningTool() == null
                    || planning.getPlanningTool().getPlan() == null;
            if ("finish".equals(planningResult) || planMissingAfterReplan) {
                if (planMissingAfterReplan && !"finish".equals(planningResult)) {
                    log.warn("[PlanSolve] 重规划后无活跃 Plan，触发防死循环熔断并直接汇总 sessionId={} stepIdx={}",
                            request.getSessionId(), stepIdx);
                }
                // 变更点 6：任务完成，软删 checkpoint，防止下次会话误恢复已完成的旧任务
                deletePlanCheckpoint(request.getSessionId());

                // ========== 任务成功完成，进入总结阶段 ==========

                // 调用总结智能体生成任务总结
                TaskSummaryResult result = summary.summaryTaskResult(executor.getMemory().getMessages(), request.getQuery());

                // 构建最终结果对象
                Map<String, Object> taskResult = new HashMap<>();
                taskResult.put("taskSummary", result.getTaskSummary());

                // 处理文件列表：优先使用总结智能体生成的文件列表
                if (CollectionUtils.isEmpty(result.getFiles())) {
                    // 如果总结智能体没有生成文件列表，则使用上下文中的产出文件
                    if (!CollectionUtils.isEmpty(agentContext.getProductFiles())) {
                        List<File> fileResponses = agentContext.getProductFiles();
                        // 过滤掉内部搜索结果文件，只保留用户关心的文件
                        fileResponses.removeIf(file -> Objects.nonNull(file) && file.getIsInternalFile());
                        // 反转文件列表，最新的文件排在前面
                        Collections.reverse(fileResponses);
                        taskResult.put("fileList", fileResponses);
                    }
                } else {
                    // 使用总结智能体生成的文件列表
                    taskResult.put("fileList", result.getFiles());
                }

                // 通过流式输出发送最终结果（附带总结 LLM 的 usage，供 persistFinal 落库 token）
                agentContext.getPrinter().send(null, "result", taskResult, null, true,
                       result.getUsage());

                // 异步写入上下文记忆（不阻塞 SSE 响应流）
                List<File> productFiles = ProductFileHelper.extractProductFiles(agentContext);
                finishMemoryTurn(request.getAppId(), request.getQuery(), result.getTaskSummary(),
                        productFiles, executor.getLlm(), agentContext, executor);
                memoryTurnFinished = true;

                // 任务成功完成，跳出循环
                break;
            }

            // 检查智能体状态：IDLE 表示达到最大迭代次数
            if (planning.getState() == AgentState.IDLE || executor.getState() == AgentState.IDLE) {
                String msg = "达到最大迭代次数，任务终止。";
                agentContext.getPrinter().send("result", msg);
                // 异常终止也记录已执行内容，避免该轮对话从记忆层消失
                List<File> partialFiles = ProductFileHelper.extractProductFiles(agentContext);
                finishMemoryTurn(request.getAppId(), request.getQuery(), msg, partialFiles,
                        executor.getLlm(), agentContext, executor);
                memoryTurnFinished = true;
                break;
            }

            // 检查智能体状态：ERROR 表示执行过程中出现异常
            if (planning.getState() == AgentState.ERROR || executor.getState() == AgentState.ERROR) {
                String msg = "任务执行异常，请联系管理员，任务终止。";
                agentContext.getPrinter().send("result", msg);
                // 异常终止也记录已执行内容，避免该轮对话从记忆层消失
                List<File> partialFiles = ProductFileHelper.extractProductFiles(agentContext);
                finishMemoryTurn(request.getAppId(), request.getQuery(), msg, partialFiles,
                        executor.getLlm(), agentContext, executor);
                memoryTurnFinished = true;
                break;
            }
            
            // 步数计数器递增，进入下一轮迭代
            stepIdx++;
        }

        if (!memoryTurnFinished) {
            String msg = "规划迭代达到上限，任务终止。";
            agentContext.getPrinter().send("result", msg);
            List<File> partialFiles = ProductFileHelper.extractProductFiles(agentContext);
            finishMemoryTurn(request.getAppId(), request.getQuery(), msg, partialFiles,
                    executor.getLlm(), agentContext, executor);
        }

        // 轮次快照：优先取 executor 的 ContextBreakdown；若跳过执行循环则取 planning 的快照
        ContextBreakdown roundBreakdown = executor.getLastContextBreakdown() != null
                ? executor.getLastContextBreakdown()
                : planning.getLastContextBreakdown();
        saveRoundContextSnapshot(request.getSessionId(), roundBreakdown);

        // Memory v2 Phase 2：flush events 到 COS + 合并 taskProductFiles 到 productFiles
        flushMemoryAndMergeProducts(request.getAppId(), agentContext);

        messageSessionRunCoordinator.markCompleted(request.getSessionId());
        agentStreamEventAppender.resetSessionSeq(request.getSessionId());

        // 返回空字符串（实际结果通过流式输出发送）
        return "";
    }

    /**
     * PlanSolve checkpoint 的唯一 message_id（每个 session 只保留一条 checkpoint）。
     *
     * <p>利用 {@code message_plan.uk_message_id} 唯一约束：同 session 重复存档天然走
     * "查重 → update" 的 upsert 语义，无需额外唯一性处理。
     */
    private String checkpointMessageId(String sessionId) {
        return sessionId + "_plan_ckpt";
    }

    /**
     * 保存 Plan checkpoint 到 message_plan 表（upsert）。
     *
     * <p>调用时机：初始规划完成后 + 每轮迭代的 planning.run 之后。
     * 此刻 Plan 的 stepStatus 是 LLM 通过 planning 工具 mark_step 更新后的最新值，
     * 存盘后任意时刻中断（agent_end / 异常 / 超时）都有完整状态可恢复。
     *
     * <p>存储映射：
     * <ul>
     *   <li>{@code steps / step_status / notes} → 直接 JSON 序列化 Plan 三数组</li>
     *   <li>{@code stages} → {@code {"stepIdx": 迭代计数, "mode": "PlanSolve", "updatedAt": ISO}} </li>
     * </ul>
     * 零 DDL 变更：所有列均为 message_plan 已有字段。
     *
     * @param sessionId 会话标识（= request.sessionId）
     * @param planning  规划智能体（从其 planningTool 取 Plan）
     * @param stepIdx   当前迭代计数（不精确等于步骤索引，仅作恢复进度参考）
     */
    private void savePlanCheckpoint(String sessionId, PlanningAgent planning, int stepIdx) {
        if (planning.getPlanningTool() == null || planning.getPlanningTool().getPlan() == null) {
            return;
        }
        try {
            Plan plan = planning.getPlanningTool().getPlan();

            // stages 存迭代进度元数据（复用闲置列，零 DDL）
            Map<String, Object> stages = new HashMap<>();
            stages.put("stepIdx", stepIdx);
            stages.put("mode", "PlanSolve");
            stages.put("updatedAt", Instant.now().toString());

            MessagePlan mp = MessagePlan.builder()
                    .sessionId(sessionId)
                    .messageId(checkpointMessageId(sessionId))
                    .title(plan.getTitle())
                    .steps(objectMapper.writeValueAsString(plan.getSteps()))
                    .stepStatus(objectMapper.writeValueAsString(plan.getStepStatus()))
                    .notes(objectMapper.writeValueAsString(plan.getNotes()))
                    .stages(objectMapper.writeValueAsString(stages))
                    .build();

            // Upsert：同 message_id 已存在则更新，否则插入
            MessagePlan existing = messagePlanService.getOne(
                    QueryWrapper.create().eq("message_id", checkpointMessageId(sessionId)));
            if (existing != null) {
                mp.setId(existing.getId());
                messagePlanService.updateById(mp);
            } else {
                messagePlanService.save(mp);
            }
            log.info("[PlanSolve][Checkpoint] Plan 已存档 sessionId={} title={} step={}/{}",
                    sessionId, plan.getTitle(), stepIdx + 1, plan.getSteps().size());
        } catch (Exception e) {
            // 存档失败不影响主流程（checkpoint 是增强能力，不是任务执行的前置条件）
            log.warn("[PlanSolve][Checkpoint] Plan 存档失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * 从 message_plan 表加载 Plan checkpoint 并注入 Resume Prompt。
     *
     * <p>恢复流程：
     * <ol>
     *   <li>查 message_plan（message_id={sessionId}_plan_ckpt），无记录返回 -1（不恢复）</li>
     *   <li><b>恢复条件闸门</b>：L1.5 判定必须为 isContinuation=true —— 用户意图是
     *       延续旧任务。用户中途开启新任务（"算了，去做别的"）时判定为 false：
     *       跳过恢复 + 清理废弃 checkpoint（防僵尸记录 + 防未来误恢复）</li>
     *   <li>反序列化 steps/stepStatus/notes 重建 {@link Plan}，set 回 PlanningTool ——
     *       后续 LLM 的 mark_step 直接基于恢复的计划推进</li>
     *   <li>拼接 {@code <resume-context>} 块注入 system prompt，告知 LLM 正在恢复任务、
     *       不要重新规划已完成步骤</li>
     *   <li>从 stages 解析上次迭代计数（缺省 0）</li>
     * </ol>
     *
     * <p>恢复判定键（workspaceId）必须与 {@code TaskBoundaryJudge.judgeAndTransition}
     * 的隔离键一致（= AgentContext.sessionId），判定与读取才能对应上。
     *
     * @param sessionId      会话标识（checkpoint 归属键）
     * @param workspaceId    L1.5 判定隔离键（= AgentContext.sessionId）
     * @param memoryPipeline 记忆管线（提供 taskBoundary() 判定读取）
     * @param planning       规划智能体（恢复的 Plan 注入其 planningTool）
     * @return 上次迭代计数（≥0 = 恢复成功；-1 = 无 checkpoint / 非延续任务，走正常规划）
     * @throws Exception 读取/反序列化异常（由调用方捕获并降级为正常规划）
     */
    private int loadPlanFromCheckpoint(String sessionId, String userQuery, PlanningAgent planning) throws Exception {
        MessagePlan mp = messagePlanService.getOne(
                QueryWrapper.create().eq("message_id", checkpointMessageId(sessionId)));
        if (mp == null || StringUtils.isEmpty(mp.getSteps())) {
            return -1;
        }

        // 轻量确定性延续判断（替代重型 L1.5 LLM 门神）：仅当用户明确表达继续/恢复意图时恢复中断计划
        if (!isExplicitContinuationQuery(userQuery)) {
            deletePlanCheckpoint(sessionId);
            log.info("[PlanSolve][Checkpoint] 非延续请求，跳过恢复并清理旧 checkpoint sessionId={}", sessionId);
            return -1;
        }

        // 解析 stages 中的上次迭代计数（缺省 0）
        int stepIdx = 0;
        if (StringUtils.hasText(mp.getStages())) {
            Map<String, Object> stages = objectMapper.readValue(
                    mp.getStages(), new TypeReference<Map<String, Object>>() {});
            Object v = stages.get("stepIdx");
            stepIdx = v instanceof Number ? ((Number) v).intValue() : 0;
        }

        // 重建 Plan 并注入 PlanningTool：后续 getNextTask / mark_step 直接基于恢复状态工作
        Plan plan = Plan.builder()
                .title(mp.getTitle())
                .steps(objectMapper.readValue(mp.getSteps(), new TypeReference<List<String>>() {}))
                .stepStatus(objectMapper.readValue(mp.getStepStatus(), new TypeReference<List<String>>() {}))
                .notes(StringUtils.hasText(mp.getNotes())
                        ? objectMapper.readValue(mp.getNotes(), new TypeReference<List<String>>() {})
                        : new ArrayList<>())
                .build();
        planning.getPlanningTool().setPlan(plan);

        // 注入 Resume Prompt：LLM 据此知道自己在恢复任务，不重做已完成步骤
        String resumeInjection = buildResumeInjection(plan, stepIdx);
        planning.setSystemPrompt(planning.getSystemPrompt() + "\n" + resumeInjection);
        planning.setSystemPromptSnapshot(planning.getSystemPrompt());

        log.info("[PlanSolve][Checkpoint] Plan 已恢复 sessionId={} title={} step={}/{}",
                sessionId, plan.getTitle(), stepIdx + 1, plan.getSteps().size());
        return stepIdx;
    }

    /**
     * 软删除 Plan checkpoint（任务正常完成后调用）。
     *
     * <p>利用 MyBatis-Flex 逻辑删除（isDelete=1）：物理数据保留可追溯，
     * 查询侧（loadPlanFromCheckpoint）自动过滤已删除记录。
     */
    private void deletePlanCheckpoint(String sessionId) {
        try {
            MessagePlan mp = messagePlanService.getOne(
                    QueryWrapper.create().eq("message_id", checkpointMessageId(sessionId)));
            if (mp != null) {
                messagePlanService.removeById(mp.getId());
                log.info("[PlanSolve][Checkpoint] Plan checkpoint 已清理 sessionId={}", sessionId);
            }
        } catch (Exception e) {
            log.debug("[PlanSolve][Checkpoint] checkpoint 清理失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * 构建 Resume Prompt（{@code <resume-context>} 块），注入 PlanningAgent system prompt。
     *
     * <p>给 LLM 的关键指令：
     * <ul>
     *   <li>明确"任务恢复模式"，禁止重新规划已完成步骤</li>
     *   <li>展示完整原计划（带每步状态图标），让 LLM 重建执行上下文</li>
     *   <li>指出当前进度位置 + 恢复指令（从 in_progress 步骤继续）</li>
     * </ul>
     */
    private String buildResumeInjection(Plan plan, int stepIdx) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n<resume-context>\n");
        sb.append("## 任务恢复模式\n\n");
        sb.append("你正在恢复一个之前中断的 PlanSolve 任务。");
        sb.append("**不要重新规划，直接从断点继续。**\n\n");

        sb.append("### 原计划\n");
        sb.append("**标题**：").append(plan.getTitle()).append("\n");
        sb.append("**步骤**：\n");
        List<String> steps = plan.getSteps();
        List<String> statuses = plan.getStepStatus();
        for (int i = 0; i < steps.size(); i++) {
            String icon = switch (statuses.get(i)) {
                case "completed" -> "✅";
                case "in_progress" -> "🔄";
                case "blocked" -> "🚫";
                default -> "⏳";
            };
            sb.append(String.format("  %d. %s %s\n", i + 1, icon, steps.get(i)));
        }

        sb.append("\n### 当前进度\n");
        int currentStep = Math.min(Math.max(stepIdx, 0), steps.size() - 1);
        sb.append(String.format("- 位置：第 %d/%d 步\n", currentStep + 1, steps.size()));
        if (!steps.isEmpty()) {
            sb.append(String.format("- 当前步骤：**%s**（%s）\n",
                    steps.get(currentStep), statuses.get(currentStep)));
        }

        sb.append("\n### 恢复指令\n");
        sb.append("1. 已完成步骤（✅）不要重新执行\n");
        sb.append("2. 从当前步骤（🔄）继续执行\n");
        sb.append("3. 需要之前的产物文件时通过 read_file 或记忆工具获取\n");
        sb.append("\n</resume-context>\n");
        return sb.toString();
    }

    /**
     * 新记忆系统：flush events 到 COS + 合并 taskProductFiles 到 productFiles。
     * 确保并发子任务的产物文件在主 productFiles 中可见，后续轮次能正确注入。
     */
    private void flushMemoryAndMergeProducts(String conversationId, AgentContext agentContext) {
        try {
            if (agentContext.getTaskProductFiles() != null && !agentContext.getTaskProductFiles().isEmpty()) {
                synchronized (agentContext.getProductFiles()) {
                    for (File f : agentContext.getTaskProductFiles()) {
                        if (f != null && !agentContext.getProductFiles().contains(f)) {
                            agentContext.getProductFiles().add(f);
                        }
                    }
                }
                agentContext.getTaskProductFiles().clear();
            }
        } catch (Exception e) {
            log.warn("[MemoryV2][PlanSolveHandler] 合并产物失败 conversationId={}: {}",
                    conversationId, e.getMessage());
        }
    }

    private void saveRoundContextSnapshot(String sessionId, ContextBreakdown bd) {
        if (sessionId == null || bd == null) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(bd);
            messageSessionService.saveContextBreakdown(sessionId, json);
            log.debug("[PlanSolveHandler] 轮次上下文快照已写入 sessionId={} modelWindow={} promptTokens={}",
                    sessionId, bd.getModelWindow(), bd.getPromptTokens());
        } catch (Exception e) {
            log.warn("[PlanSolveHandler] 轮次上下文快照写入失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    private MemoryPipeline openMemoryPipeline(AgentContext agentContext, AgentRequest request) {
        if (!memoryPipelineFactory.isAvailable()) {
            return null;
        }
        MemoryPipeline memoryPipeline = memoryPipelineFactory.open(
                request.getAppId(),
                request.getAppId(),
                request.getSessionId());
        agentContext.setMemoryPipeline(memoryPipeline);
        log.info("[Memory][PlanSolveHandler] MemoryPipeline 已打开 conversationId={} sandboxSessionId={}",
                request.getAppId(), request.getAppId());
        return memoryPipeline;
    }

    private void finishMemoryTurn(String conversationId, String userQuery, String assistantText,
                                  List<File> productFiles, LLM llm, AgentContext agentContext,
                                  ExecutorAgent executor) {
        MemoryPipeline pipeline = agentContext != null ? agentContext.getMemoryPipeline() : null;
        if (pipeline == null) {
            return;
        }
        try {
            pipeline.saveCheckpoint(
                    agentContext.getTurnIndex(),
                    MemoryTurnSupport.snapshotForCheckpoint(executor.getMemory(), assistantText));
            pipeline.close();
            log.info("[Memory][PlanSolveHandler] MemoryPipeline 回合收尾完成 conversationId={}", conversationId);
        } catch (Exception e) {
            log.warn("[Memory][PlanSolveHandler] MemoryPipeline 回合收尾失败 conversationId={}: {}",
                    conversationId, e.getMessage());
        }
    }

    private boolean isExplicitContinuationQuery(String query) {
        if (!StringUtils.hasText(query)) {
            return false;
        }
        String lower = query.trim().toLowerCase();
        return lower.contains("继续") || lower.contains("接着") || lower.contains("恢复")
                || lower.contains("resume") || lower.contains("continue");
    }





    /**
     * 更新智能体的工具集合（如果需要）
     * 
     * @param agentContext 智能体上下文
     */
    private void updateAgentToolCollection(AgentContext agentContext) {
        // 如果需要，可以在这里更新已创建的智能体的工具集合
        // 注意：这可能需要重新初始化智能体或提供动态更新机制
        log.debug("工具集合已更新，新增图像处理工具");
    }

    /**
     * 判断当前处理器是否支持处理指定的智能体请求
     * 
     * @param agentContext 智能体上下文（本方法中未使用）
     * @param request 智能体请求，通过agentType字段判断
     * @return true表示支持PLAN_SOLVE类型的请求，false表示不支持
     */
    @Override
    public Boolean support(AgentContext agentContext, AgentRequest request) {
        // 检查请求的智能体类型是否为PLAN_SOLVE（值为3）
        return AgentType.PLAN_SOLVE.getValue().equals(request.getAgentType());
    }
}
