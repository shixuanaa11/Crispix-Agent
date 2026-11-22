# PlanSolve Checkpoint Resume 实现方案

> 目标：PlanSolve 模式下，任务中断后新会话说"继续执行"，Agent 能恢复 Plan 状态并从断点继续。
> **存储方案**：复用现有 `message_plan` 表（MySQL），不引入新的文件 I/O。
> 改动范围：仅 `PlanSolveHandlerImpl.java`（注入 1 个 Service + 新增 3 个方法 + 修改 ~12 行）。

---

## 1. 为什么用 message_plan 而不是文件

`message_plan` 表（`create_table.sql:130-146`）**已经有了我们需要的所有字段**：

```sql
create table message_plan (
    id          bigint auto_increment primary key,
    session_id  varchar(64)  not null,
    message_id  varchar(64)  not null,
    title       varchar(255) null,
    stages      json         null,     -- ★ 未使用，可存 {stepIdx, mode, timestamp}
    steps       json         null,     -- ★ 步骤文本数组
    step_status json         null,     -- ★ 步骤状态数组
    notes       json         null,     -- ★ 步骤备注数组
    isDelete    tinyint default 0 not null,
    created_at  datetime default CURRENT_TIMESTAMP,
    constraint uk_message_id unique (message_id)
);
```

对比 PlanCheckpoint 的需求：

| 需求 | message_plan 字段 | 说明 |
|---|---|---|
| title | `title` | 直接映射 |
| steps[] | `steps` (JSON) | FastJSON 序列化 `List<String>` |
| stepStatus[] | `step_status` (JSON) | FastJSON 序列化 |
| notes[] | `notes` (JSON) | FastJSON 序列化 |
| stepIdx | `stages` (JSON) | `{"stepIdx": 2, "mode": "PlanSolve"}` |
| session_id | `session_id` | 直接映射 |
| 唯一键 | `message_id` = `"{sessionId}_plan_ckpt"` | 稳定的 checkpoint ID |

**零 DDL 变更**——`stages` 列已经存在且未被使用。唯一的 `message_id` 约束天然保证了每个 session 只有一条 checkpoint 记录。

## 2. 修改 PlanSolveHandlerImpl.java

### 2.1 注入 MessagePlanService

在类顶部（`@Autowired` 区域）新增：

```java
@Autowired
private MessagePlanService messagePlanService;
```

### 2.2 新增三个方法

```java
/**
 * 保存 Plan checkpoint 到 message_plan 表。
 * 调用时机：初始规划后 + 每轮迭代后。
 * 使用 upsert 逻辑：同 session 已有记录则更新，否则插入。
 */
private void savePlanCheckpoint(String sessionId, PlanningAgent planning, int stepIdx) {
    Plan plan = planning.getPlanningTool().getPlan();
    if (plan == null) return;

    try {
        // 构建 stages JSON（存 stepIdx + mode）
        Map<String, Object> stages = new HashMap<>();
        stages.put("stepIdx", stepIdx);
        stages.put("mode", "PlanSolve");
        stages.put("updatedAt", Instant.now().toString());

        MessagePlan mp = MessagePlan.builder()
                .sessionId(sessionId)
                .messageId(sessionId + "_plan_ckpt")     // 唯一键
                .title(plan.getTitle())
                .steps(JSON.toJSONString(plan.getSteps()))
                .stepStatus(JSON.toJSONString(plan.getStepStatus()))
                .notes(JSON.toJSONString(plan.getNotes()))
                .stages(JSON.toJSONString(stages))
                .build();

        // Upsert：先查是否存在
        MessagePlan existing = messagePlanService.getOne(
                new QueryWrapper()
                        .eq("message_id", sessionId + "_plan_ckpt")
                        .eq("isDelete", 0));
        if (existing != null) {
            mp.setId(existing.getId());
            messagePlanService.updateById(mp);
        } else {
            messagePlanService.save(mp);
        }

        log.info("[PlanSolve][Checkpoint] Plan saved sessionId={} title={} step={}/{}",
                sessionId, plan.getTitle(), stepIdx + 1, plan.getSteps().size());
    } catch (Exception e) {
        log.warn("[PlanSolve][Checkpoint] Failed to save plan checkpoint: {}", e.getMessage());
    }
}

/**
 * 加载 Plan checkpoint（v2：恢复条件绑定 L1.5 isContinuation 闸门）。
 *
 * 恢复前置条件（缺一不可）：
 *   ① L1.5 判定 isContinuation=true —— 用户意图是延续旧任务；
 *      用户中途开启新任务（"算了，去做别的"）时判定为 false：
 *      跳过恢复 + 清理废弃 checkpoint（防僵尸记录 + 防未来误恢复）。
 *   ② message_plan 存在该 session 的 checkpoint 记录。
 *
 * 实际实现说明（vs 早期设计稿）：
 *   - MemoryPipeline 无 isContinuation() 方法 → 通过 TaskBoundaryJudge.isContinuation(workspaceId)
 *     读取 CanvasSessionState.lastJudgment（见 §2.5）
 *   - 判定缺失（lastJudgment=null）→ 保守返回 null（宁可不恢复，不可误恢复）
 *   - JSON 用项目已有 ObjectMapper（非 FastJSON）；QueryWrapper 用 QueryWrapper.create()（非泛型）
 *
 * 返回 null 表示无 checkpoint / 非延续任务，走正常规划。
 */
private int loadPlanFromCheckpoint(String sessionId, String workspaceId,
                                   MemoryPipeline memoryPipeline, PlanningAgent planning) throws Exception {
    MessagePlan mp = messagePlanService.getOne(
            QueryWrapper.create().eq("message_id", sessionId + "_plan_ckpt"));
    if (mp == null || StringUtils.isEmpty(mp.getSteps())) {
        return -1;
    }

    // 恢复条件闸门：L1.5 判定必须是"延续历史任务"
    boolean isContinuation = memoryPipeline != null && memoryPipeline.taskBoundary() != null
            && memoryPipeline.taskBoundary().isContinuation(workspaceId);
    if (!isContinuation) {
        // 放弃场景：清理废弃 checkpoint，避免僵尸记录和未来误恢复
        deletePlanCheckpoint(sessionId);
        log.info("[PlanSolve][Checkpoint] 非延续任务（isContinuation=false），跳过恢复并清理废弃 checkpoint sessionId={}", sessionId);
        return -1;
    }

    // 解析 stages 中的 stepIdx
    int stepIdx = 0;
    if (mp.getStages() != null) {
        Map<String, Object> stages = objectMapper.readValue(mp.getStages(), new TypeReference<Map<String, Object>>() {});
        Object v = stages.get("stepIdx");
        stepIdx = v instanceof Number ? ((Number) v).intValue() : 0;
    }

    // 恢复 Plan 到 PlanningTool
    Plan plan = Plan.builder()
            .title(mp.getTitle())
            .steps(objectMapper.readValue(mp.getSteps(), new TypeReference<List<String>>() {}))
            .stepStatus(objectMapper.readValue(mp.getStepStatus(), new TypeReference<List<String>>() {}))
            .notes(mp.getNotes() != null ?
                    objectMapper.readValue(mp.getNotes(), new TypeReference<List<String>>() {}) : new ArrayList<>())
            .build();
    planning.getPlanningTool().setPlan(plan);

    // 注入 Resume Prompt
    String resumeInjection = buildResumeInjection(plan, stepIdx);
    planning.setSystemPrompt(planning.getSystemPrompt() + "\n" + resumeInjection);
    planning.setSystemPromptSnapshot(planning.getSystemPrompt());

    log.info("[PlanSolve][Checkpoint] Plan resumed sessionId={} title={} step={}/{}",
            sessionId, plan.getTitle(), stepIdx + 1, plan.getSteps().size());
    return stepIdx;
}

/**
 * 软删除 Plan checkpoint（任务正常完成后清理，保证下次不恢复已完成的任务）。
 */
private void deletePlanCheckpoint(String sessionId) {
    try {
        MessagePlan mp = messagePlanService.getOne(
                QueryWrapper.create().eq("message_id", sessionId + "_plan_ckpt"));
        if (mp != null) {
            messagePlanService.removeById(mp.getId());
            log.info("[PlanSolve][Checkpoint] Plan checkpoint deleted sessionId={}", sessionId);
        }
    } catch (Exception e) {
        log.debug("[PlanSolve][Checkpoint] Failed to delete: {}", e.getMessage());
    }
}
```

### 2.3 修改 handle() 方法

```java
@Override
public String handle(AgentContext agentContext, AgentRequest request) {
    MemoryPipeline memoryPipeline = openMemoryPipeline(agentContext, request);

    PlanningAgent planning = new PlanningAgent(agentContext);
    ExecutorAgent executor = new ExecutorAgent(agentContext);
    SummaryAgent summary = new SummaryAgent(agentContext);
    summary.setSystemPrompt(summary.getSystemPrompt().replace("{{query}}", request.getQuery()));

    if (memoryPipeline != null) {
        memoryPipeline.history().hydrate(executor, agentContext);
        memoryPipeline.history().copyHydratedMessages(executor, planning);
        agentContext.setTurnIndex(memoryPipeline.resolveTurnIndex(executor));
    }

    // ★ 变更 1：尝试从 message_plan 恢复 Plan（v2：先触发 L1.5 判定，再查记录）
    // 恢复判定键（workspaceId）与 TaskBoundaryJudge.judgeAndTransition 一致（= AgentContext.sessionId）
    boolean isResuming = false;
    int resumeStepIdx = 0;
    try {
        // 主动触发一次 L1.5 判定，为恢复判定提供 isContinuation 依据。
        // TaskBoundaryJudge 按 lastJudgedTurnIndex 轮次去重：此处判定后，
        // 后续 BaseAgent.run 内不再重复判定（总 LLM 调用次数不变，仅提前时序）。
        if (memoryPipeline != null && memoryPipeline.taskBoundary() != null) {
            memoryPipeline.taskBoundary().judgeAndTransition(
                    agentContext.getSessionId(),
                    genieConfig.getMemoryOffloadAgentName(),
                    executor.getMemory().getMessages(),
                    agentContext.getTurnIndex());
        }
        resumeStepIdx = loadPlanFromCheckpoint(
                request.getSessionId(), agentContext.getSessionId(), memoryPipeline, planning);
        isResuming = resumeStepIdx >= 0;
    } catch (Exception e) {
        // checkpoint 读取/判定异常不阻塞主流程，降级为正常规划
        log.warn("[PlanSolve][Checkpoint] 恢复失败，降级为正常规划 sessionId={}: {}",
                request.getSessionId(), e.getMessage());
    }

    // ========== 初始规划（或恢复后直接获取下一步）==========
    String planningResult;
    if (isResuming) {
        // ★ 变更 2：恢复模式——不重新规划
        planningResult = planning.getNextTask();
    } else {
        planningResult = planning.run(agentContext.getQuery());
        // ★ 变更 3：初始规划后存档
        savePlanCheckpoint(request.getSessionId(), planning, 0);
    }

    // ★ 变更 4：恢复模式从 checkpoint 恢复 stepIdx
    int stepIdx = isResuming ? resumeStepIdx : 0;
    int maxStepNum = genieConfig.getPlannerMaxSteps();
    boolean memoryTurnFinished = false;

    while (stepIdx <= maxStepNum) {
        // ... 3.1-3.2 任务分解+执行（现有代码不变） ...

        planningResult = planning.run(executorResult);

        // ★ 变更 5：每轮迭代后存档
        savePlanCheckpoint(request.getSessionId(), planning, stepIdx);

        if ("finish".equals(planningResult)) {
            // ★ 变更 6：任务完成，软删除 checkpoint
            deletePlanCheckpoint(request.getSessionId());
            // ... summary + finishMemoryTurn ...
            break;
        }
        // ...
        stepIdx++;
    }
    // ...
}
```

### 2.4 buildResumeInjection（同上，参数改为 Plan + stepIdx）

```java
private String buildResumeInjection(Plan plan, int stepIdx) {
    StringBuilder sb = new StringBuilder();
    sb.append("\n\n<resume-context>\n");
    sb.append("## ⚠️ 任务恢复模式\n\n");
    sb.append("你正在恢复一个之前中断的 PlanSolve 任务。");
    sb.append("**不要重新规划，直接从断点继续。**\n\n");

    sb.append("### 原计划\n");
    sb.append("**标题**：").append(plan.getTitle()).append("\n");
    sb.append("**步骤**：\n");
    for (int i = 0; i < plan.getSteps().size(); i++) {
        String icon = switch (plan.getStepStatus().get(i)) {
            case "completed" -> "✅";
            case "in_progress" -> "🔄";
            case "blocked" -> "🚫";
            default -> "⏳";
        };
        sb.append(String.format("  %d. %s %s\n", i + 1, icon, plan.getSteps().get(i)));
    }

    sb.append("\n### 当前进度\n");
    int currentStep = Math.min(stepIdx, plan.getSteps().size() - 1);
    sb.append(String.format("- 位置：第 %d/%d 步\n", currentStep + 1, plan.getSteps().size()));
    sb.append(String.format("- 当前步骤：**%s**（%s）\n",
            plan.getSteps().get(currentStep), plan.getStepStatus().get(currentStep)));

    sb.append("\n### 恢复指令\n");
    sb.append("1. 已完成步骤（✅）不要重新执行\n");
    sb.append("2. 从当前步骤（🔄）继续执行\n");
    sb.append("3. 需要之前的产物文件时通过 read_file 或记忆工具获取\n");
    sb.append("\n</resume-context>\n");
    return sb.toString();
}
```

### 2.5 恢复判定闸门：L1.5 isContinuation（放弃任务场景增强）

> **为什么需要**：checkpoint 记录存在 ≠ 用户在延续任务。任务执行中途用户说
> "算了，去做别的"（如 618 主图 → 写周报）时，若只按记录存在就恢复，会**误恢复旧 Plan**、
> 且 `PlanningTool.createPlan` 会因 "A plan already exists" 卡死 LLM。恢复必须与
> L1.5 任务生命周期判定绑定，不能只看存储。

**恢复判定流程（v2）**：

```mermaid
flowchart TB
    H["新会话 handle()"] --> G{"恢复闸门<br/>L1.5 isContinuation?"}
    G -- "false · 放弃旧任务" --> C["清理废弃 checkpoint<br/>deletePlanCheckpoint（防僵尸）"]
    C --> N["正常规划新任务<br/>planning.run(新 query)"]
    G -- "true · 延续任务" --> M["查 message_plan 记录"]
    M -- "有记录" --> R["恢复 Plan + 注入 resume-context"]
    R --> T["getNextTask 取断点"]
    T --> E["迭代执行 → finish → 清理闭环"]
    M -- "无记录" --> N
```

**三个文件改动**（v2 新增）：

| 文件 | 改动 |
|---|---|
| `CanvasSessionState` | 新增 `volatile TaskJudgment lastJudgment`（内存态，不持久化） |
| `TaskBoundaryJudge` | `judgeAndTransition` 判定成功后 `state.setLastJudgment(judgment)`；新增 `isContinuation(workspaceId)` 读取方法（workspaceId 与判定一致 = `AgentContext.sessionId`） |
| `PlanSolveHandlerImpl` | 变更点 1 主动触发一次 `judgeAndTransition`（提前判定时序）；`loadPlanFromCheckpoint` 加闸门 |

**时序要点**：判定提前到恢复检查之前，由 handle() 主动触发一次——
`TaskBoundaryJudge` 按 `lastJudgedTurnIndex` 轮次去重，后续 `BaseAgent.run` 内
不再重复判定，**总 LLM 调用次数不变，仅时序提前**。

**恢复条件（缺一不可）**：
1. L1.5 判定 `isContinuation=true`
2. `message_plan` 存在该 session 的 checkpoint 记录

**判定缺失兜底**：`lastJudgment == null`（如 L1.5 判定尚未执行）→ 保守返回不恢复
（宁可不恢复，不可误恢复）。

---

## 3. 改动汇总

| 改动 | 说明 |
|---|---|
| 注入 `MessagePlanService` | Server 层，MyBatis-Flex 已有 |
| 新增 `savePlanCheckpoint()` | 写 `message_plan`，判断 upsert |
| 新增 `loadPlanFromCheckpoint()` | 读 `message_plan`，恢复 Plan + 注入 Resume Prompt |
| 新增 `deletePlanCheckpoint()` | 软删除（isDelete=1），利用 MyBatis-Flex 逻辑删除 |
| 新增 `buildResumeInjection()` | 构建 Resume Prompt 文本 |
| 修改 `handle()` 6 个点 | 同上方案 |
| **DDL** | **零改动** |
| **新文件** | **零新增** |
| **总计** | **注入 1 个 Service + ~70 行代码** |

**相比文件方案的优点**：
- 不依赖 AGS Sandbox 文件 API，PlanSolveHandlerImpl 原本就有 `@Autowired` 注入链
- `message_plan` 的 `stages` 列是 JSON 类型，天然适合存 `{stepIdx, mode, timestamp}`
- 利用 MyBatis-Flex 逻辑删除（`isDelete=1`），物理数据不丢，可追溯
- 唯一键 `uk_message_id` 保证每个 session 只有一个 checkpoint，upsert 语义天然

---

## 4. 完整执行流程示例

### 场景：用户要求"设计 618 主图"，任务中断后恢复

```
会话 1 (sess_abc):
  ┌─────────────────────────────────────────────────┐
  │ handle()                                        │
  │   planning.run("设计618主图")                     │
  │     → PlanningTool.create("618主图设计", [5步])   │
  │     → Plan: stepStatus = [in_progress,...,]      │
  │     → getNextTask() → "调研竞品价格带"            │
  │                                                  │
  │   ★ savePlanCheckpoint(sess_abc, planning, 0)    │
  │     → message_plan 表 (message_id=sess_abc_plan_ckpt):│
  │         title: "618主图设计"                      │
  │         steps: [调研竞品..., 生成方案A, ...]       │
  │         stepStatus: [in_progress, not_started...] │
  │         stepIdx: 0                               │
  │                                                  │
  │   while (stepIdx=0):                             │
  │     执行 "调研竞品价格带"                          │
  │     planning.run(executorResult)                 │
  │       → mark_step(0, "completed")               │
  │       → mark_step(1, "in_progress")              │
  │       → getNextTask() → "生成方案A"              │
  │                                                  │
  │     ★ savePlanCheckpoint(sess_abc, planning, 0)  │
  │       → stepStatus: [completed, in_progress...]  │
  │                                                  │
  │   stepIdx++ → 1                                  │
  │     执行 "生成方案A" → 生成了 3 张图               │
  │     planning.run(executorResult)                 │
  │       → mark_step(1, "completed")               │
  │       → mark_step(2, "in_progress")              │
  │       → getNextTask() → "生成方案B"              │
  │                                                  │
  │     ★ savePlanCheckpoint(sess_abc, planning, 1)  │
  │       → stepStatus: [completed, completed,       │
  │                       in_progress, not_started...]│
  │       → stepIdx: 1                               │
  │                                                  │
  │   stepIdx++ → 2                                  │
  │     开始执行 "生成方案B" ...                      │
  │     ⚡ 会话中断！                                 │
  └─────────────────────────────────────────────────┘

  message_plan 表状态（steps/step_status/stages 列）:
  {
    "plan": {
      "title": "618主图设计",
      "steps": ["调研竞品价格带","生成方案A","生成方案B","对比选择","定稿输出"],
      "stepStatus": ["completed","completed","in_progress","not_started","not_started"]
    },
    "stepIdx": 1
  }

会话 2 (sess_def) — 用户: "继续执行":
  ┌─────────────────────────────────────────────────┐
  │ handle()                                        │
  │   memoryPipeline.isContinuation() → true        │
  │                                                  │
  │   ★ cp = loadPlanCheckpoint(sess_def)           │
  │     → Plan: title="618主图设计",                 │
  │       stepStatus=[completed,completed,in_progress...] │
  │     → stepIdx=1                                 │
  │                                                  │
  │   ★ isResuming = true                           │
  │     → planning.getPlanningTool().setPlan(cp.plan.toPlan())│
  │     → planning.setSystemPrompt(+resumeInjection) │
  │     → planningResult = planning.getNextTask()   │
  │         → "生成方案B"  ← 正确的 in_progress 步骤！│
  │                                                  │
  │   ★ stepIdx = 1（恢复，不从 0 开始）              │
  │                                                  │
  │   while (stepIdx=1):                             │
  │     执行 "生成方案B"                              │
  │     planning.run(executorResult)                 │
  │       → mark_step(2, "completed")               │
  │       → ...                                     │
  │     savePlanCheckpoint(...)                      │
  │                                                  │
  │   继续执行直到 finish → deletePlanCheckpoint()    │
  └─────────────────────────────────────────────────┘
```

---

## 5. 与 v7-refined §8.4 的关系

本文档是 **实现级方案**——精确到了类、方法、行号。v7-refined §8.4 是**架构级方案**——描述了问题、设计决策、三种方案对比。

- 读 v7-refined §8.4 理解"为什么这么做"
- 读本文档知道"具体改哪里"
- 实现时对照本文档逐行修改

---

## 6. 验收检查表

```
□ PlanSolveHandlerImpl 通过编译；savePlanCheckpoint / loadPlanFromCheckpoint / deletePlanCheckpoint 逻辑正确
□ normal 路径：初始规划后 message_plan 表写入成功（message_id={sessionId}_plan_ckpt）
□ normal 路径：每轮迭代后 message_plan 表更新（stepStatus 变化 + stepIdx 递增）
□ normal 路径：planningResult="finish" 时 checkpoint 软删除（isDelete=1）
□ resume 路径：message_plan 记录存在 + isContinuation=true → Plan 正确恢复
□ resume 路径：getNextTask() 返回正确的 in_progress 步骤
□ resume 路径：system prompt 包含 <resume-context> 块
□ resume 路径：stepIdx 从 checkpoint 恢复，不从 0 开始
□ resume 路径：连续 3 次中断恢复，每次 Plan 状态正确
□ 放弃场景：中断任务后用户开新任务（同 sessionId）→ 不恢复旧 Plan，正常规划新任务
□ 放弃场景：废弃 checkpoint 被清理（message_plan 记录删除，防僵尸/防误恢复）
□ 判定缺失：lastJudgment=null → 保守不恢复（走正常规划）
□ 异常路径：message_plan 读取异常 / 记录缺失 → 降级为 normal 路径（日志 warn）
```
