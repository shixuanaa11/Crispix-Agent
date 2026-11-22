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
 * 加载 Plan checkpoint（如果存在且 L1.5 判定 isContinuation=true）。
 * 返回 null 表示无 checkpoint 或不需要恢复。
 */
private Plan loadPlanFromCheckpoint(String sessionId, PlanningAgent planning,
                                     MemoryPipeline pipeline) {
    if (pipeline == null || !pipeline.isContinuation()) return null;

    try {
        MessagePlan mp = messagePlanService.getOne(
                new QueryWrapper()
                        .eq("message_id", sessionId + "_plan_ckpt")
                        .eq("isDelete", 0));
        if (mp == null) return null;

        // 解析 stages 中的 stepIdx
        int stepIdx = 0;
        if (mp.getStages() != null) {
            Map<String, Object> stages = JSON.parseObject(mp.getStages());
            stepIdx = (int) stages.getOrDefault("stepIdx", 0);
        }

        // 恢复 Plan 到 PlanningTool
        Plan plan = Plan.builder()
                .title(mp.getTitle())
                .steps(JSON.parseArray(mp.getSteps(), String.class))
                .stepStatus(JSON.parseArray(mp.getStepStatus(), String.class))
                .notes(mp.getNotes() != null ?
                        JSON.parseArray(mp.getNotes(), String.class) : new ArrayList<>())
                .build();
        planning.getPlanningTool().setPlan(plan);

        // 注入 Resume Prompt
        String resumeInjection = buildResumeInjection(plan, stepIdx);
        planning.setSystemPrompt(planning.getSystemPrompt() + "\n" + resumeInjection);
        planning.setSystemPromptSnapshot(planning.getSystemPrompt());

        log.info("[PlanSolve][Checkpoint] Plan resumed sessionId={} title={} step={}/{}",
                sessionId, plan.getTitle(), stepIdx + 1, plan.getSteps().size());

        // 返回 plan 对象，让 handle() 获取 stepIdx
        return plan;
    } catch (Exception e) {
        log.warn("[PlanSolve][Checkpoint] Failed to load checkpoint: {}", e.getMessage());
        return null;
    }
}

/**
 * 软删除 Plan checkpoint（任务正常完成后清理，保证下次不恢复已完成的任务）。
 */
private void deletePlanCheckpoint(String sessionId) {
    try {
        MessagePlan mp = messagePlanService.getOne(
                new QueryWrapper().eq("message_id", sessionId + "_plan_ckpt"));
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

    // ★ 变更 1：尝试从 message_plan 恢复 Plan
    boolean isResuming = false;
    int resumeStepIdx = 0;
    Plan restoredPlan = loadPlanFromCheckpoint(
            request.getSessionId(), planning, memoryPipeline);
    if (restoredPlan != null) {
        isResuming = true;
        // 从 stages JSON 中读取 stepIdx（loadPlanFromCheckpoint 内部已解析，此处传回）
        try {
            MessagePlan mp = messagePlanService.getOne(
                    new QueryWrapper().eq("message_id", request.getSessionId() + "_plan_ckpt"));
            Map<String, Object> stages = JSON.parseObject(mp.getStages());
            resumeStepIdx = (int) stages.getOrDefault("stepIdx", 0);
        } catch (Exception ignored) {}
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
  │     → plan_checkpoint.json:                      │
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

  plan_checkpoint.json 状态:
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
□ PlanCheckpoint.java 通过编译，Jackson 序列化/反序列化正常
□ normal 路径：初始规划后 plan_checkpoint.json 写入成功
□ normal 路径：每轮迭代后 plan_checkpoint.json 更新（stepStatus 变化 + stepIdx 递增）
□ normal 路径：planningResult="finish" 时 plan_checkpoint.json 被删除
□ resume 路径：plan_checkpoint.json 存在 + isContinuation=true → Plan 正确恢复
□ resume 路径：getNextTask() 返回正确的 in_progress 步骤
□ resume 路径：system prompt 包含 <resume-context> 块
□ resume 路径：stepIdx 从 checkpoint 恢复，不从 0 开始
□ resume 路径：连续 3 次中断恢复，每次 Plan 状态正确
□ 异常路径：plan_checkpoint.json 损坏 → 降级为 normal 路径（日志 warn）
```
