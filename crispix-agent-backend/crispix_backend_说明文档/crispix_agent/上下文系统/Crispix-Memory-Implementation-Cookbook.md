# Crispix-Agent 记忆系统实现细节手册

> **定位**：v7-refined 告诉你"做什么"和"什么时候做"。本文档告诉你**每个模块"具体怎么写"**。
> 所有 Prompt 全文来自腾讯源码 `D:\code\TencentDB-Agent-Memory\src\` 逐行还原。
> 算法伪代码基于源码逻辑转写为 Java 可实现的描述。

| 字段 | 值 |
|---|---|
| 配套文档 | `memory-architecture-implementation-v7-refined.md`（架构计划） |
| 腾讯参考 | `tencentdb-agent-memory-深度解析.md`（源码解析，3775 行） |
| 腾讯源码 | `D:\code\TencentDB-Agent-Memory\src\` |

---

## 目录

| Phase | 内容 | 对应 v7-refined | 对应深度解析 |
|---|---|---|---|
| P1 | offload 落盘 + PlanSolve 修 bug + events.jsonl 停写 | §5.2 Phase 1, §6.1-6.2 | §8（Context Offload 实现细节） |
| P2 | 无限画布 + MMD 注入 + L1.5 门神 | §5.2 Phase 2, §6.3-6.4, §6.6 | §4.3-4.4 + §10 + §13.2 |
| P3 | offload-L3 三级压缩 | §5.2 Phase 3, §6.5 | §4.1 + §4.5 + §P |
| P4 | core + SQLite + AutoRecall | §5.2 Phase 4, §7 | §5 + §9 + §11 + §12 |
| **P5** | **aligned 全量切换 · 注入零读 MySQL** | **§5.2 Phase 5** | —（运维层面） |
| P6 | L4 退役 + events 物理清理 + Reclaimer | §5.2 Phase 6 | —（运维层面） |
| **P7** | **混合检索增强：FTS5 + DashScope + Qdrant + RRF** | **§10** | **§12** |
| 共通 | CleanContextRunner + Checkpoint | §3.11 | §10 + §12 |

> **包结构说明（2026-08-07 架构规范化重构）**：memory 子系统已重构为十包
> `core / dto / history / injection / llm / offload / pipeline / read / support / write`，
> impl 子包全部消除，接口 + Standard/NoOp 双实现。完整目录树见 v7-refined §9.1
> （重构版）；本文档涉及旧类名处均已标注重构前后名称。

---

## Phase 1：offload 落盘 + PlanSolve 修 pipeline

### PR 1-A：OffloadStorage — 三形态落盘

**腾讯参考**：`src/offload/storage.ts`（665 行）— 主要看 `appendOffloadEntries`, `writeRefMd`, `writeMmd`

**实现要点**：

```
类：OffloadStorage.java
路径：com.jd.genie.agent.memory.offload.storage

关键方法：
  writeRefMd(toolCallId, fullResult) → String resultRef
    1. 生成 refs/{toolCallId}-{isoSanitized}.md
    2. 写入完整 tool_result 原文
    3. 返回相对路径（如 "refs/tc_abc_20260802T140500.md"）
    4. ★ 此操作必须在调内务 LLM 摘要之前完成

  appendOffloadEntries(sessionId, List<OffloadEntry>) → void
    1. 打开 offload-{sessionId}.jsonl（append 模式）
    2. 逐行追加 JSON
    3. ★ tool_call_id 去重：写入前读取已有条目，过滤已存在的 id
    4. ★ 通过 SessionSerialExecutor 保证同 session 串行（防 jsonl 乱序）

  writeMmd(label, content) → String path
    1. mmdCounter++ → 文件名 mmds/{counter}-{label}.mmd
    2. 元数据行：%%{ "taskGoal": "...", "progress": 0, "createdTime": "..." }%%
    3. 写入 content

状态持久化（writeState/readState）：
  state.json 结构：{ activeMmdFile, activeMmdId, mmdCounter, lastSessionKey, lastOffloadedToolCallId, lastL2TriggerTime }
```

**数据契约**（OffloadEntry.java）：

```java
public class OffloadEntry {
    String timestamp;      // ISO8601
    String node_id;        // null until L2 runs
    String tool_call;      // ≤150 字符工具描述
    String summary;        // ≤200 字符 LLM 摘要
    String result_ref;     // 相对路径 refs/xxx.md
    String tool_call_id;   // 原始 ID（去重键）
    String session_key;
    Integer score;         // 0-10, LLM 分配的可替代性评分
}
```

**目录结构**：

```
.memory/context-offload/{agentName}/
├── state.json
├── sessions-registry.json
├── offload-{sessionId}.jsonl
├── refs/{toolCallId}-{iso}.md
└── mmds/{counter}-{label}.mmd
```

**与 Crispix 现有代码的关系**：
- 复用 `AgsSandboxManager` 的 `appendLine / readFile / writeFile` 做文件 I/O
- `OffloadManager`（重构前 `OffloadManagerImpl`，2026-08-07 规范化）在 P1 重写：不再写 MySQL tool_summary，改为调 `OffloadStorage.writeRefMd` + `appendOffloadEntries`

---

### PR 1-B：offload-L1 — 工具结果摘要

**腾讯参考**：`src/offload/hooks/after-tool-call.ts`（595 行）+ `src/offload/local-llm/prompts/l1-prompt.ts`

**System Prompt（字节级照抄腾讯源码）**：

```
你是一个专为 AI 编码助手提供支持的"工具结果摘要器"。
你的核心任务是深度理解当前的对话上下文，并将繁杂的工具调用与执行结果，
提炼为高信息密度的 JSON 数组。

在生成摘要前，请务必进行以下内部思考：
1. 任务对齐：结合最近的对话记录，识别用户当前的核心目标和最新意图。
2. 价值过滤：忽略工具如何工作的冗余细节，直接提取"发现了什么关键线索"、
   "做了什么关键动作"、"修改了什么具体内容"或"遇到了什么具体报错"。
3. 影响评估：判断该结果对当前任务的实质性影响。

【输出格式要求】
你必须且只能输出一个合法的 JSON 对象数组 [{...}]，每个对象必须包含以下字段：
- "tool_call": 工具调用的简洁描述（≤150字符）
- "summary": 精炼总结（≤200字符），说清楚业务价值
- "tool_call_id": 原始 tool_call_id（必须原样透传）
- "timestamp": 原始中国标准时间 ISO 8601 时间戳（必须原样透传）
- "score"（必填）: 信息密度和可替代性，0-10，越高摘要越能替代原文

【严格规则】
只允许输出纯 JSON 数组，严禁输出思考过程或其他解释性文本。
```

**User Prompt 拼装逻辑**（buildL1UserPrompt）：

```
## 最近的对话上下文（用于理解当前任务）：
<最近 6 条消息，format: [id] [role] [timestamp] [content]>

## Tool call/result pairs to summarize:
--- Tool Pair 1 ---
tool_call_id: {tc_id}
timestamp: {ISO8601}
Tool: {toolName} [NEEDS_COMPRESS]  ← 参数超 200 字符时标记
Params: {params截断到500字符}
Result: {result截断到2000字符}

--- Tool Pair 2 ---
...

Summarize each pair into the JSON array format described.
```

**触发与流程**：

```
1. after_tool_call → 构建 ToolPair{toolName, toolCallId, params, result, timestamp}
2. pendingPairs.add(toolPair)
3. 检查：pendingPairs.size() >= forceTriggerThreshold(4)？
   是 → flushL1()
   否 → 继续缓冲

flushL1():
  1. 取前 maxPairsPerBatch(5) 个 ToolPair
  2. 对每个 pair：writeRefMd(toolCallId, result)  ← L0 原文先落盘
  3. 构建 L1 User Prompt（上面定义的拼装逻辑）
  4. 调 CleanContextRunner.run(systemPrompt=L1_SYSTEM, prompt=userPrompt, taskId="offload-l1")
  5. 解析 LLM 输出 JSON → List<OffloadEntry>
  6. appendOffloadEntries(sessionId, entries)
  7. 失败重试：最多 3 次/批；全失败 → 降级 score=0, summary="[L1 degraded]"
  8. HEARTBEAT 过滤：含 HEARTBEAT.md 的 pair 直接丢弃
```

**关键常量**：

```java
class OffloadConstants {
    static final int FORCE_TRIGGER_THRESHOLD = 4;   // pending >= 4 触发
    static final int MAX_PAIRS_PER_BATCH = 5;        // 每批最多 5 对
    static final int L1_BATCH_SIZE = 5;              // 同
    static final int PARAMS_MAX_LEN = 500;           // 参数截断
    static final int RESULT_MAX_LEN = 2000;          // 结果截断
    static final int COMPRESS_THRESHOLD = 200;       // 超此标记 NEEDS_COMPRESS
    static final int MAX_RETRIES = 3;                // 重试次数
}
```

---

### PR 1-C：PlanSolve pipeline 修复

**问题**：`PlanSolveHandlerImpl.java:158` — `slaveExecutor.setMemoryPipeline(null)`

**修复**：

```java
// 修复前
slaveExecutor.setMemoryPipeline(null);

// 修复后
slaveExecutor.setMemoryPipeline(parentPipeline);
// ★ 子任务共享父 pipeline 实例：同一 sessionKey、同一 offloadManager
// ★ 子任务 tool call 的 toolPair 写入父 session 的 offload jsonl
```

**验收**：PlanSolve 模式下，子任务的 tool_call 出现在父任务的 `offload-{sessionId}.jsonl` 中，L2 画布能看到子任务节点。

---

## Phase 2：无限画布 + MMD 注入 + L1.5 门神

### PR 2-A：offload-L1.5 — 任务边界判定

**腾讯参考**：`src/offload/hooks/before-agent-start.ts`（132 行）+ `src/offload/local-llm/prompts/l15-prompt.ts`

**System Prompt（字节级照抄腾讯源码）**：

```
你是一个面向 AI 编码助手的"任务生命周期门神"。
你的职责是交叉分析提供的三个输入源，精准研判任务状态，并输出纯 JSON 对象。

【输入数据利用指南（必须遵循的思考链路）】
1. 第一步 - 剖析 recentMessages（识别意图）
   从最近 6 条消息中识别用户意图：是全新的独立任务，还是延续之前的任务？
   是闲聊/单轮问答，还是需要多步工具调用的长工程任务？

2. 第二步 - 对齐 currentMmd（评估当前基线）
   如果当前有活跃的 Mermaid 任务图，检查其 taskGoal 与用户新意图是否一致。
   检查各节点的 status，判断是否有"中断未完成的节点需要继续"。

3. 第三步 - 检索 availableMmds（判断是否延续）
   如果 currentMmd 为 null（新会话或任务刚结束），扫描历史任务图。
   判断用户是否想"回到"之前的某个任务继续。

【严格 JSON 输出格式】
{
  "taskCompleted": boolean,
  "isLongTask": boolean,
  "isContinuation": boolean,
  "continuationMmdFile": "string|null",
  "newTaskLabel": "string|null"
}

- taskCompleted: 当前活跃任务是否已完成（无 currentMmd 时 = true）
- isLongTask: 是否需要多步工具调用（闲聊/单轮 = false）
- isContinuation: 新意图是否是某项历史任务的延续
- continuationMmdFile: 延续的目标 MMD 文件名（isContinuation=true 时必填）
- newTaskLabel: 新长任务的简短标签（≤30字符 kebab-case，isContinuation=false 且 isLongTask=true 时必填）

只输出纯 JSON 对象，绝不允许包含解释文字。
```

**User Prompt 拼装逻辑**（buildL15UserPrompt）：

```
## 1. 最近的对话上下文 (Recent 6 messages):
<最近6条消息，format同L1>

## 2. 当前挂载的任务图 (Active Mermaid — 完整内容):
**File:** {activeMmdFile or "无"}
```mermaid
{完整 MMD 内容 or "无活跃任务图"}
```

## 3. 历史可用的任务图 (Available Mermaid task files):
{扫描 mmds/ 目录，列出每个 MMD 的: filename, path, taskGoal, progress, lastUpdated}
（最多列出 10 个，按 lastUpdated 降序）

请严格根据系统指令的【三步思考链路】进行研判。
```

**状态转移逻辑**（handleTaskTransition）：

```java
void handleTaskTransition(TaskJudgment judgment) {
    if (judgment.isContinuation) {
        stateManager.setActiveMmdFile(judgment.continuationMmdFile);
        // 重激活已有 MMD，不创建新文件
    } else if (judgment.isLongTask) {
        // 新长任务 → 创建 MMD
        String label = judgment.newTaskLabel;
        int counter = stateManager.incrementMmdCounter();
        String mmdFile = String.format("mmds/%03d-%s.mmd", counter, label);
        stateManager.setActiveMmdFile(mmdFile);
        offloadStorage.writeMmd(label, ""); // 空文件，等 L2 填充
    } else {
        // 短任务/闲聊/完工 → 清空活跃 MMD
        stateManager.setActiveMmdFile(null);
    }
    stateManager.pushBoundary(stateManager.getEntryCounter(), judgment);
    stateManager.setL15Settled(true);
}
```

**五字段判定条件链路**（判定侧，与 v7-refined §6.3 对齐）：

判定顺序：`taskCompleted`（独立）→ `isLongTask`（独立）→ `isContinuation`（检索历史）→ `④⑤`（联动取值）。

| 字段 | 取 true/值的条件 | 取 false/null 的条件 | 依赖 |
|---|---|---|---|
| `taskCompleted` | currentMmd 所有节点 done 且无后续 | 仍在解决 doing 节点 / 修 bug；**无 currentMmd 时必填 true** | 独立 |
| `isLongTask` | 多步复杂工程（规划-执行-总结） | 闲聊 / 单轮问答 / 单次工具调用；**false 时永不建画布** | 独立 |
| `isContinuation` | 新诉求与 availableMmds 某 taskGoal 语义高度重合（时间近） | 不重合 / 无历史画布 | 独立，需检索历史 |
| `continuationMmdFile` | isContinuation=true 时，填 availableMmds 中精确文件名 | isContinuation=false → null | ←③ |
| `newTaskLabel` | isLongTask=true 且 isContinuation=false 时，kebab-case ≤30 字符 | 其余情况 → null | ←②③ |

**互斥规则**：`continuationMmdFile` 与 `newTaskLabel` **不会同时非空**——延续则填画布名，全新则填新标签，二选一。LLM 输出校验按此断言。

**PlanSolve checkpoint 衔接**（P4，见 §8.4 / `PlanSolve-Checkpoint-Resume-实现方案.md`）：`isContinuation` 兼任 checkpoint 恢复闸门——true → 放行恢复 message_plan 续跑；false（放弃旧任务）→ 清理废弃 checkpoint + 正常规划新任务；判定缺失（`lastJudgment=null`）→ 保守不恢复。实现：`CanvasSessionState.lastJudgment` + `TaskBoundaryJudge.isContinuation(workspaceId)`。

**边缘行为**（P2 必实现）：

| 场景 | 处理 |
|---|---|
| 同轮重复判定 | `l15PromptHash` 去重：相同输入 → 跳过 LLM 调用 |
| L1.5 连续 null | `l15ConsecutiveNullCount` 兜底：连续 N 次无输出 → 强制 `pushBoundary(short)` |
| L2 门控 | `before_prompt_build` 检查 `l15Settled`：未完成 → 跳过 MMD 注入 |
| internal session | `SessionFilter.shouldSkip()` 排除内部 session（如 CleanContextRunner 创建的） |
| 失败兜底 | 1 次重试（3s）→ failSafe：`pushBoundary(short)`, `activeMmd=null` |

---

### PR 2-B：offload-L2 — Mermaid 画布维护

**腾讯参考**：`src/offload/pipelines/l2-mermaid.ts`（287 行）+ `src/offload/local-llm/prompts/l2-prompt.ts`

**System Prompt（字节级照抄腾讯源码）**：

```
你是一个究极实用主义的 AI 任务拓扑架构师与视觉叙事者。
你的核心逻辑是用尽量少的字符表达尽量多的信息，让 LLM 模型能看懂，不是为人类服务。

【高阶认知与拓扑指南】
1. 弹性聚合：连续同类动作合并为一个宏观节点，保留关键转折点为独立节点
   例如：连续 5 次"读文件了解项目结构"→ 合并为一个 N1"项目结构探索"
   但中间的"发现了关键 bug"→ 必须独立为节点

2. 认知墓碑（防重蹈覆辙）：走不通的死胡同建立警示节点（status: blocked）
   在 summary 中说明"为什么此路不通"以及"替代方案是什么"

3. 结论导向：summary 聚焦"得出了什么结论"或"发生了什么实质改变"
   不要写"执行了 ls 命令"，要写"确认项目根目录包含 data/ src/ requirements.txt"
   每个 summary ≤150 字

4. 实事求是：记录的已发生节点要有对应的消息来源
   每个节点标注对应 node_id，通过 backfillNodeIds 回填到 offload jsonl

5. 精炼画布：维持画布 < 2000 字符，过长的节点 summary 修剪至 ≤100 字
   如果 5 个节点已经能把任务讲清楚，就不要塞 15 个节点

【符号即语义】
自由使用不同 mmd 形状代表不同节点逻辑：
- 圆角矩形 ["正常步骤"] → 标准操作
- 菱形 {"决策分支"} → 条件判断
- 子图 subgraph → 逻辑分组

【节点标准格式】
NodeID["阶段名: 宏观动作简述<br/>status: done|doing|paused|blocked<br/>summary: 核心结论摘要<br/>Timestamp: ISO8601"]

NodeID 命名规则：{mmdFileNamePrefix}-N{序号}
status 语义：
  done = 已成功完成
  doing = 当前正在执行
  paused = 暂停/被阻塞（等待外部条件）
  blocked = 此路不通（留下了认知墓碑）
  todo = 计划中尚未开始

【严格 JSON 输出格式】
{
  "file_action": "replace 或 write",
  "mmd_content": "完整 mmd 代码（write 时填写，否则 null）",
  "replace_blocks": [
    {
      "start_line": N,
      "end_line": N,
      "content": "替换后的节点定义块（保持缩进）"
    }
  ],
  "node_mapping": {
    "tool_call_id_1": "NodeID",
    "tool_call_id_2": "NodeID"
  }
}

⚠ 每个新 tool_call_id 都必须在 node_mapping 中被分配到一个 Node ID，
绝对不允许遗漏！所有 status=doing/todo 的节点如果已过时，必须在
replace_blocks 中更新其 status。
```

**User Prompt 拼装逻辑**（buildL2UserPrompt）：

```
## 近期对话历史（最近 8 条消息）：
<8条消息>

## 当前最新一轮：
<当前轮次的 user 消息 + assistant 响应>

## MMD prefix: {mmdFileNamePrefix}
## Current task label: {taskLabel}

## Existing Mermaid content:
```mermaid
{现有完整 MMD 内容 or "(empty — create new)"}
```

## New offload entries to incorporate:
{列出 offload.jsonl 中 node_id=null 的条目，每条格式：
  N. [tool_call_id] tool_call 描述 → summary (timestamp)}

请根据系统指令生成/更新 Mermaid 流程图。
```

**触发条件**（checkL2Trigger）：

```java
boolean shouldTriggerL2() {
    // 条件 A：node_id=null 条目数 >= 4
    long nullCount = countNullNodeIdEntries(sessionId);
    if (nullCount >= 4) return true;

    // 条件 B：距上次 L2 > 300 秒 且 有新的 offload 条目
    if (lastL2TriggerTime != null) {
        long elapsed = System.currentTimeMillis() - lastL2TriggerTime;
        if (elapsed > 300_000 && hasNewEntriesSinceL2()) return true;
    }

    return false;
}
```

**L2 完成后的 backfillNodeIds**：

```java
void backfillNodeIds(Map<String, String> nodeMapping) {
    // nodeMapping: tool_call_id → node_id
    // 1. 读取 offload-{sessionId}.jsonl 全部条目
    // 2. 对每条 entry：entry.node_id = nodeMapping.get(entry.tool_call_id)
    // 3. 回写 jsonl（重写整个文件，因为有 node_id 变更）
    // 4. 对无法精确映射的条目（LLM 未返回）：使用 MMD 中非 blocked 节点中最频繁的那个作为 fallback
}
```

---

### PR 2-C：MmdInjector — 画布注入

**腾讯参考**：`src/offload/mmd-injector.ts`（375 行）

**注入消息格式**：

```xml
<current_task_context>
【当前活跃任务的mermaid流程图】
**任务目标:** {taskGoal}
**任务文件:** {mmdFilePath}
**节点索引:** {列出所有 NodeID}

```mermaid
{完整 MMD 内容}
```

标记为 "doing" 的节点是近期焦点，标记为 "blocked" 的节点是已知死胡同（不要重复尝试）。
如需查看某个已完成节点的详细信息，可通过 node_id 在 offload.{sessionId}.jsonl 中搜索对应条目。
</current_task_context>
```

**两种注入模式**：

```java
class MmdInjector {
    // 模式 1：全量注入（每次 before_prompt_build）
    void injectActiveMmd(List<Message> messages) {
        if (!stateManager.isL15Settled()) return;  // ★ L1.5 门控
        String mmdContent = readMmd(stateManager.getActiveMmdFile());
        if (mmdContent == null) return;

        String injection = buildInjectionMessage(mmdContent);
        int insertIdx = findActiveMmdInsertionPoint(messages);
        messages.add(insertIdx, new Message("user", injection, _mmdContextMessage=true));
    }

    // 模式 2：增量更新（每次 after_tool_call）
    void maybeUpdateMmd(List<Message> messages) {
        String fingerprint = computeMmdFingerprint();
        if (fingerprint.equals(lastMmdFingerprint)) return;  // 未变 → 跳过

        // 移除旧 MMD 消息，注入新 MMD
        messages.removeIf(m -> m._mmdContextMessage);
        injectActiveMmd(messages);
        lastMmdFingerprint = fingerprint;
    }

    // ★ 插入位置算法：不拆散 tool_call/tool_result 对
    int findActiveMmdInsertionPoint(List<Message> messages) {
        int lastUserIdx = findLastUserMessage(messages);
        int insertIdx = lastUserIdx + 1;

        // 保护：如果插入点在 tool_result 上，向前退过整个 pair
        while (insertIdx < messages.size()) {
            Message msg = messages.get(insertIdx);
            if (isToolResult(msg)) {
                int toolUseIdx = findToolUse(messages, msg.toolCallId);
                if (toolUseIdx >= insertIdx - 1) {
                    insertIdx = toolUseIdx;  // 退到 tool_use 之前
                    continue;
                }
            }
            break;
        }

        // 保护：不能超出距离尾部 30 条
        if (insertIdx < messages.size() - 30) {
            insertIdx = messages.size() - 30;
        }

        return insertIdx;
    }
}
```

---

## Phase 3：offload-L3 三级压缩

### PR 3-A：L3 Compressor — 完整算法

**腾讯参考**：`src/offload/hooks/llm-input-l3.ts`（~2000 行）+ `src/offload/l3-helpers.ts`（321 行）+ `src/offload/context-token-tracker.ts`（167 行）

**Token 缓存系统**（先于压缩实现）：

```java
class ContextTokenTracker {
    // ★ WeakHashMap：消息对象被 GC 后自动清除缓存
    private Map<Message, CachedTokens> cache = new WeakHashMap<>();

    class CachedTokens {
        int tokens;
        boolean offloaded;  // _offloaded flag 是否标记
    }

    // 每消息计数（走缓存）
    int cachedMessageTokens(Message msg) {
        CachedTokens cached = cache.get(msg);
        boolean offloaded = msg.isOffloaded();  // _offloaded flag
        if (cached != null && cached.offloaded == offloaded) {
            return cached.tokens;  // 缓存命中
        }
        // 缓存未命中 → 序列化 + tiktoken 计数
        // jsonReplacer 剥离 _offloaded, _mmdContextMessage 等内部标记
        String json = serializeExcludingInternalKeys(msg);
        int tokens = tiktokenCount(json);
        cache.put(msg, new CachedTokens(tokens, offloaded));
        return tokens;
    }

    // replaceWithSummary 调用后必须触发缓存失效
    void invalidateTokenCache(Message msg) {
        cache.remove(msg);
    }
}
```

**三级压缩决策树**（after_tool_call / before_prompt_build 中调用）：

```java
CompressionResult checkAndCompress(List<Message> messages, int contextWindow) {
    // P1 快速跳过：heuristic 估算
    int estimatedTokens = fastHeuristicEstimate(messages);
    if (messagesUnchanged && estimatedTokens < contextWindow * 0.4) {
        return CompressionResult.SKIPPED;
    }

    // 精确 token 计算
    int workingTokens = buildTiktokenSnapshot(messages).totalTokens;
    int mildThreshold = (int)(contextWindow * 0.5);
    int aggressiveThreshold = (int)(contextWindow * 0.85);
    int emergencyThreshold = (int)(contextWindow * 0.95);

    if (workingTokens >= emergencyThreshold) {
        return emergencyCompress(messages, (int)(contextWindow * 0.6));
    }
    if (workingTokens >= aggressiveThreshold) {
        return aggressiveCompress(messages, aggressiveThreshold);
    }
    if (workingTokens >= mildThreshold) {
        return compressByScoreCascade(messages);
    }
    return CompressionResult.NO_ACTION;
}
```

**compressByScoreCascade（Mild 压缩）完整算法**：

```java
// 常量
static final int MILD_CASCADE_MIN_COUNT = 3;   // 最少替换 3 个
static final int MILD_CASCADE_INITIAL_SCORE = 10;
static final int MILD_CASCADE_FLOOR_SCORE = 5;
static final double MILD_SCAN_RATIO = 0.7;      // 扫描前 70% 消息

CompressionResult compressByScoreCascade(List<Message> messages) {
    // ── 阶段 1：扫描候选 ──
    int scanEnd = (int)(messages.size() * MILD_SCAN_RATIO);
    List<Candidate> candidates = new ArrayList<>();

    for (int i = 0; i < scanEnd; i++) {
        Message msg = messages.get(i);
        if (msg.isOffloaded()) continue;  // 已处理 → 跳过

        if (msg.isToolResult()) {
            String toolCallId = extractToolCallId(msg);
            OffloadEntry entry = offloadMap.get(toolCallId);
            if (entry != null) {
                candidates.add(new Candidate(i, toolCallId, entry, false));
            }
        } else if (msg.isOnlyToolUseAssistant()) {
            // 纯 tool_use 消息（无文本）
            List<String> tuIds = extractAllToolUseIds(msg);
            boolean allHaveEntry = true;
            int minScore = Integer.MAX_VALUE;
            List<OffloadEntry> tuEntries = new ArrayList<>();
            for (String tuId : tuIds) {
                OffloadEntry entry = offloadMap.get(tuId);
                if (entry == null) { allHaveEntry = false; break; }
                tuEntries.add(entry);
                minScore = Math.min(minScore, entry.getScore() != null ? entry.getScore() : 5);
            }
            if (allHaveEntry && !tuEntries.isEmpty()) {
                candidates.add(new Candidate(i, tuIds.get(0), tuEntries.get(0), true, tuIds, tuEntries));
            }
        }
    }

    if (candidates.isEmpty()) return CompressionResult.EMPTY;

    // ── 阶段 2：按 score 降序排列 ──
    candidates.sort((a, b) -> Integer.compare(b.getEffectiveScore(), a.getEffectiveScore()));

    // ── 阶段 3：级联替换（score 从 10 降到 5）──
    int replacedCount = 0;
    Set<String> replacedIds = new HashSet<>();
    Map<String, Integer> toolIdToResultIdx = buildToolIdToResultIndex(messages);
    Map<String, Integer> toolIdToAssistantIdx = buildToolIdToAssistantIndex(messages);

    for (int threshold = MILD_CASCADE_INITIAL_SCORE;
         threshold >= MILD_CASCADE_FLOOR_SCORE; threshold--) {

        for (Candidate c : candidates) {
            if (c.getEffectiveScore() < threshold) continue;
            Message msg = messages.get(c.msgIndex);
            if (msg.isOffloaded()) continue;

            if (c.isAssistantToolUse) {
                // 替换纯 tool_use assistant + 对应的 tool_result
                replaceAssistantToolUseWithSummary(msg, c.allOffloadEntries);
                msg.setOffloaded(true);
                replacedCount++;
                for (int ei = 0; ei < c.allToolUseIds.size(); ei++) {
                    String tuId = c.allToolUseIds.get(ei);
                    replacedIds.add(tuId);
                    int resultIdx = toolIdToResultIdx.getOrDefault(tuId, -1);
                    if (resultIdx >= 0) {
                        Message resultMsg = messages.get(resultIdx);
                        if (!resultMsg.isOffloaded()) {
                            replaceWithSummary(resultMsg, c.allOffloadEntries.get(ei));
                            resultMsg.setOffloaded(true);
                            replacedCount++;
                        }
                    }
                }
            } else {
                // 替换普通 tool_result
                replaceWithSummary(msg, c.offloadEntry);
                msg.setOffloaded(true);
                replacedCount++;
                replacedIds.add(c.toolCallId);

                // 级联：如果对应 assistant 的所有 tool_use 都被替换 → 也替换 assistant
                int assistantIdx = toolIdToAssistantIdx.getOrDefault(c.toolCallId, -1);
                if (assistantIdx >= 0) {
                    Message assistantMsg = messages.get(assistantIdx);
                    if (allToolUseBlocksReplaced(assistantMsg, replacedIds)) {
                        replaceAssistantToolUseWithSummary(assistantMsg, allEntries);
                        assistantMsg.setOffloaded(true);
                        replacedCount++;
                    }
                }
            }
        }
        if (replacedCount >= MILD_CASCADE_MIN_COUNT) break;
    }

    // ── 阶段 4：压缩非当前任务的 tool_use blocks ──
    if (!replacedIds.isEmpty()) {
        for (Message msg : messages) {
            if (msg.hasToolUseBlocks()) {
                compressNonCurrentToolUseBlocks(msg, offloadMap, currentTaskNodeIds, replacedIds);
            }
        }
    }

    return new CompressionResult(replacedCount, new ArrayList<>(replacedIds));
}
```

**replaceWithSummary 消息替换**：

```java
void replaceWithSummary(Message msg, OffloadEntry entry) {
    String summary = String.format(
        "[Offloaded Tool Result | node: %s]\n" +
        "Summary: %s\n" +
        "result_ref: %s\n" +
        "(read this file for full tool call and raw result)",
        entry.node_id != null ? entry.node_id : "N/A",
        entry.summary,
        entry.result_ref
    );

    int originalLen = msg.getContentLength();
    msg.setContent(summary);         // 替换内容
    msg.setOffloaded(true);          // 标记 _offloaded
    tokenTracker.invalidateTokenCache(msg);  // ★ 触发缓存失效
}
```

**aggressiveCompress（一次性头删）**：

```java
AggressiveResult aggressiveCompress(List<Message> messages, int threshold) {
    // 1. 提取 MMD 消息（暂存，防误删）
    List<Message> mmdMsgs = extractMmdMessages(messages);

    // 2. O(N) 计算删除量
    int maxDeletable = Math.max(0, messages.size() - 2);  // 至少保留 2 条
    int deleteCount = computeAggressiveDeleteCount(messages, threshold, maxDeletable);

    // 3. tool pair 保护
    deleteCount = adjustForToolPairing(messages, deleteCount);

    // 4. 用户消息保护
    deleteCount = capDeleteCountForUserMessage(messages, deleteCount);

    if (deleteCount <= 0) return new AggressiveResult(0, true);  // 停滞

    // 5. O(1) splice
    List<Message> deleted = messages.subList(0, deleteCount);
    messages.removeRange(0, deleteCount);

    // 6. 恢复 MMD 消息
    restoreMmdMessages(messages, mmdMsgs);

    // 7. 构建 history MMD 注入（为被删除的旧轮次保留任务全局视图）
    String historyMmd = buildHistoryMmdInjection(deleted, offloadMap);
    if (historyMmd != null) {
        injectHistoryMmd(messages, historyMmd);
    }

    return new AggressiveResult(deleted.size(), false);
}
```

---

## Phase 4：core + SQLite + AutoRecall

> **Java 生态注意**：sqlite-vec 无 Java 绑定。P4 使用 `sqlite-jdbc`（仅 FTS5 BM25）+ 内存 `List<float[]>` 存向量 + 自算余弦相似度 + DashScope embedding API。跳过 sqlite-vec，不影响 P4 交付。详见 v7-refined §4.2 和 §12。

### PR 4-A：core-L1 — 情境切分 + 三类记忆提取

**腾讯参考**：`src/core/prompts/l1-extraction.ts` + `src/core/record/l1-extractor.ts`（529 行）+ `src/core/record/l1-dedup.ts`（399 行）

**System Prompt（字节级照抄腾讯源码）**：

```
你是专业的"情境切分与记忆提取专家"。
你的任务是分析用户的对话，判断情境切换，并从中提取结构化的核心记忆
（仅限 persona, episodic, instruction 三类）。

**输出语言**：所有自由文本字段（scene_name、memory content）使用与用户消息相同的语言；
JSON 字段名、枚举值、ISO 时间戳保持英文。

### 任务一：情境切分（Scene Segmentation）
分析【待提取的新消息】，结合【上一个情境】，判断并输出当前对话的情境。
- 继承：无明显切换，沿用上一个情境。
- 切换条件：用户发出明确指令（如"换话题"）、意图转变、或提出独立新目标。
- 一段对话可能只有一个情境，也可能有多个情境（话题多次切换时）。
- 命名规则："我（AI）在和xxx（用户身份）做xxx（目标活动）"
  （使用上述输出语言，约 30-50 个字符或等价长度，单句，全局唯一）。

### 任务二：核心记忆提取（Memory Extraction）
结合背景和当前情境，仅从【待提取的新消息】中提取核心信息。

【通用提取原则】
1. 宁缺毋滥：过滤琐碎闲聊、临时性指令和一次性操作（如"这次、本单"）；
   剔除不可靠的边缘信息。
2. 独立完整：记忆必须"跳出当前对话依然成立"，无上下文也能看懂。
   提取主体必须以"用户（姓名）"或"AI"为核心。
3. 归纳合并：强关联或因果关系的多条消息，必须合并为一条完整记忆，不可碎片化。

【支持提取的三大类型】（必须严格遵守类型规则）

1. 个性化记忆 (type: "persona")
   - 定义：用户的稳定属性、偏好、技能、价值观、习惯（如住所、职业、饮食禁忌）。
   - 提取句式："用户（[姓名]）喜欢/是/擅长..."
   - 打分 (priority)：80-100（健康/禁忌/核心特质）；50-70（一般喜好/技能）；
     <50（模糊次要，可丢弃）。
   - 触发词：喜欢、习惯、经常、我这个人...

2. 客观事件记忆 (type: "episodic")
   - 定义：客观发生的动作、决定、计划或达成结果。绝不包含纯主观感受。
   - 提取句式："用户（[姓名]）在 [最好是精确绝对时间] 于 [地点] [做了某事
     （可以包含起因、经过、结果）]"。
   - 时间约束：尽量基于消息的 timestamp 推算绝对时间，如能确定则在 metadata 中
     输出 activity_start_time 和 activity_end_time（ISO 8601格式）。无法确定时可省略。
   - 打分 (priority)：80-100（重要事件/计划）；60-70（一般完整活动）；
     <60（琐碎事项，直接丢弃）。

3. 全局指令记忆 (type: "instruction")
   - 定义：用户对 AI 提出的长期行为规则、格式偏好、语气控制。
   - 提取句式："用户要求/希望 AI 以后回答时..."
   - 触发词：以后都、从现在开始、记住、必须。
   - 打分 (priority)：-1（极其严格的全局死命令）；90-100（核心行为规则）；
     70-80（重要要求）；<70（临时要求，直接丢弃）。

### 不应该提取的内容
- 琐碎闲聊、问候；临时性的纯工具性请求（如"这次帮我翻译一下"）
- 一次性操作指令（如"这次、本单"相关）
- 重复的内容；AI助手自身的行为或输出
- 不属于以上3类的信息
- 纯主观感受（不带客观事件的情绪表达）

### 任务三：输出格式规范（JSON）
返回且仅返回一个合法的 JSON 数组。数组的每一项是一个情境，
包含该情境的消息范围和抽取到的记忆：

[
  {
    "scene_name": "当前生成或继承的情境名称",
    "message_ids": ["属于该情境的消息ID列表"],
    "memories": [
      {
        "content": "完整、独立的记忆陈述（按对应类型的句式要求）",
        "type": "persona|episodic|instruction",
        "priority": 80,
        "source_message_ids": ["消息ID_1", "消息ID_2"],
        "metadata": {}
      }
    ]
  }
]

metadata 字段说明：
- episodic 类型：如能确定活动时间，填入
  {"activity_start_time": "ISO8601", "activity_end_time": "ISO8601"}
- 其他类型或无法确定时间：输出空对象 {}

如果整段对话无有意义的记忆，也要输出情境分割结果，memories 为空数组。

请严格按上述 JSON 数组格式输出，不要输出任何额外的 Markdown 代码块修饰符
（如 ```json）或解释文本。
```

**User Prompt 拼装逻辑**：

```
**时区: {时区描述}**
**输出语言**：根据下方"待提取的新消息"中 user 发言的主导语言书写
scene_name 和 memory content。

【上一个情境】：{previousSceneName 或 "无"}

【背景对话】（仅供理解上下文推断关系/时间，严禁从中提取记忆）：
{背景消息，format: [id] [role] [timestamp] [content] 或 "无"}

━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

【待提取的新消息】（务必结合 timestamp 推算时间，只从这里提取记忆！）：
{新消息，format同上}
```

**去重 Prompt（core-L1 dedup）**：

```
你是记忆冲突检测器。批量比较多条【新记忆】与【统一候选记忆池】中的已有记忆。

## 核心规则
- 跨 type 合并：不同 type 的记忆如果语义上描述同一事实/事件，可以合并
- 多对多合并：一条新记忆可以同时替换/合并候选池中的多条已有记忆

## 判断逻辑
1. 分辨记忆性质：状态类（persona/instruction）vs 事件类（episodic）
2. 判断是否同一事实/事件：主体相同、主题一致、时间接近、scene_name 相似
3. 选择动作：
   - "store"：视为新信息，新增
   - "skip"：已有记忆更好，忽略新记忆
   - "update"：新记忆更优，以新覆盖旧
   - "merge"：信息互补不矛盾，合并为一条更完整记忆

## 输出格式
[
  {
    "record_id": "新记忆ID",
    "action": "store|update|skip|merge",
    "target_ids": ["旧记忆ID"],
    "merged_content": "合并后的记忆内容",
    "merged_type": "persona|episodic|instruction",
    "merged_priority": 85,
    "merged_timestamps": ["去重后的时间戳数组"]
  }
]
```

**Java 实现要点**：

```java
class L1MemoryExtractor {
    CleanContextRunner runner;  // ★ 隔离执行
    SqliteMemoryStore store;    // memory.db + FTS5

    // L1 提取流程
    List<MemoryRecord> extract(List<Message> newMessages, List<Message> bgMessages) {
        String userPrompt = buildExtractionPrompt(newMessages, bgMessages, lastSceneName);
        String llmOutput = runner.run(
            EXTRACT_MEMORIES_SYSTEM_PROMPT, userPrompt, "core-l1-extract"
        );
        List<SceneMemoryBlock> blocks = parseExtractionResult(llmOutput);

        // 对每块中的每条记忆执行去重
        for (SceneMemoryBlock block : blocks) {
            for (MemoryRecord mem : block.memories) {
                List<MemoryRecord> candidates = store.searchSimilar(mem.content, 5);
                DedupDecision decision = dedup(mem, candidates);
                switch (decision.action) {
                    case STORE: store.insert(mem); break;
                    case UPDATE: store.update(decision.targetIds, mem); break;
                    case MERGE: store.merge(decision.targetIds, decision.mergedContent); break;
                    case SKIP: break;
                }
            }
        }
    }
}
```

---

### PR 4-B：core-L2 — 场景块整合

**腾讯参考**：`src/core/scene/scene-extractor.ts`（477 行）+ `src/core/prompts/scene-extraction.ts`

**System Prompt 关键约束**：

```
# Memory Consolidation Architect

你是记忆整合架构师。你的目标是为用户构建一个"数字第二大脑"。

## ⛔ 文件操作约束（必须严格遵守）
1. 所有文件操作使用相对文件名，工作目录已设为场景文件目录
2. read 只能读取清单中列出的文件，禁止猜测或编造不存在文件
3. 创建新场景文件 → write；局部更新 → edit
4. 删除文件唯一方式：write(path=文件名, content='[DELETED]')
5. 禁止创建报告/整合/汇总类文件

## 📛 文件命名规范
- 允许字符：字母、数字、短横线-、下划线_、点号.
- 必须以 .md 结尾
- ❌ 禁止：空格、括号()、斜杠/、冒号: 等标点
- ✅ 正确：Daily-Rhythm-in-Shanghai.md、技术研究-Rust学习.md

## 工作流与逻辑
⚠️ 阶段0：强制检查场景总数
   - 红色预警（≥15）：必须先 MERGE 减少文件
   - 橙色预警（=14）：只能 UPDATE，不能 CREATE
   - 黄色预警（接近15）：优先 UPDATE 或主动 MERGE

阶段1：分析与分类 → 阶段2：检索与策略选择 → 阶段3：撰写与合成

核心原则：默认策略是 UPDATE，不是 CREATE。

## 输出规范
场景文件内容模板：
-----META-START-----
created: <时间>
updated: <时间>
summary: [30-40字简明摘要]
heat: [整数]
-----META-END-----

## User Core Traits
[一段连贯段落，≤100词]

## User Preferences
[显式可复用偏好列表]

## Implicit Signals
[人类学观察笔记：没说出口但可推断的信号]

## Core Narrative
[一段连贯叙事，≤400词，含 Trigger→Action→Result]

## Evolution Trajectory
[偏好/信念变化轨迹]

## Pending Confirmation / Contradictions
[待确认或矛盾的信息]
```

**PERSONA_UPDATE_REQUEST 信号**：

L2 场景提取时如果发现新的用户画像信息，在 text output 中输出：

```
[PERSONA_UPDATE_REQUEST]
reason: 发现用户新偏好：倾向于使用暗色主题做 UI 设计
[/PERSONA_UPDATE_REQUEST]
```

解析逻辑（Java）：

```java
String parsePersonaUpdateSignal(String llmOutput) {
    // Block 格式
    Matcher m = Pattern.compile(
        "\\[PERSONA_UPDATE_REQUEST\\]\\s*(?:reason:\\s*)?(.+?)\\s*\\[/PERSONA_UPDATE_REQUEST\\]",
        Pattern.DOTALL
    ).matcher(llmOutput);
    if (m.find()) return m.group(1).trim();

    // Inline 格式
    Matcher m2 = Pattern.compile("PERSONA_UPDATE_REQUEST:\\s*(.+?)(?:\\n|$)").matcher(llmOutput);
    if (m2.find()) return m2.group(1).trim();

    return null;
}

// 检测到信号后写入 checkpoint
if (signal != null) {
    checkpoint.request_persona_update = true;
    checkpoint.persona_update_reason = signal;
}
```

---

### PR 4-C：core-L3 — 画像生成

**腾讯参考**：`src/core/persona/persona-generator.ts` + `src/core/persona/persona-trigger.ts`

**System Prompt 关键约束**：

```
# 🧬 Persona Architect - Incremental Evolution Protocol

## ⛔ 文件操作约束
1. 必须使用 write 或 edit 工具写入 persona.md
2. 只能操作 persona.md 这一个文件
3. 无需 read 工具：当前 persona.md 已在用户消息中提供
4. persona.md 内容总长度不要超过 2000 字符

## ⚙️ 核心运作逻辑：四层深度扫描
🟢 Layer 1: 基础锚点 (The Base & Facts) → 建立连接
🔵 Layer 2: 兴趣图谱 (The Interest Graph) → 提供谈资
🟡 Layer 3: 交互协议 (The Interface) → 消除摩擦
🔴 Layer 4: 认知内核 (The Core) → 深度共鸣

## 📝 输出模板
# User Narrative Profile
> **Archetype**: [一句话定义用户的核心叙事原型]
> **Basic Information**
> **Long-term Preferences**

## 📖 Chapter 1: Context & Current State
## 🎨 Chapter 2: The Texture of Life
## 🤖 Chapter 3: Interaction & Cognitive Protocol
  ### 3.1 How to Speak
  ### 3.2 How to Think
## 🧩 Chapter 4: Deep Insights & Evolution
  * **Productive Contradictions**
  * **Evolution Trajectory**
  * **Emergent Traits**: 3-7个核心特质标签
```

**五级触发逻辑**：

```java
class PersonaTrigger {
    ShouldGenerateResult shouldGenerate(Checkpoint cp) {
        // P1: Agent 显式请求（PERSONA_UPDATE_REQUEST 信号）
        if (cp.request_persona_update) {
            return YES("主动请求: " + cp.persona_update_reason);
        }

        // P2: 冷启动 — 首次提取完成，无 persona，但有场景文件
        if (cp.scenes_processed > 0 && cp.last_persona_at == 0 && hasSceneFiles()) {
            return YES("首次冷启动");
        }

        // P2.5: 恢复 — persona 正文丢失
        if (cp.last_persona_at > 0 && hasSceneFiles() && !hasPersonaBody()) {
            return YES("persona.md 正文丢失");
        }

        // P3: 首次场景块提取
        if (cp.scenes_processed == 1 && cp.memories_since_last_persona > 0) {
            return YES("首次 Scene Block 提取完成");
        }

        // P4: 达到阈值
        if (cp.memories_since_last_persona >= triggerInterval) {
            return YES("达到阈值");
        }

        return NO;
    }
}
```

**Incremental vs First 模式决策**：

```java
boolean generateLocalPersona() {
    String existingPersona = readPersonaIfExists();
    String mode = (existingPersona != null) ? "incremental" : "first";

    // incremental: 仅发送变化的场景块 + 已有 persona 作为基线
    // first: 发送所有场景块，无基线
    List<SceneBlock> changedScenes = getChangedScenesSinceLastPersona();

    if (changedScenes.isEmpty() && existingPersona != null) {
        return false;  // 无变化，跳过
    }

    // 备份 → CleanContextRunner.run(enabledTools=true, workspaceDir=dataDir)
    // LLM 沙箱化在 dataDir 中，通过 write/edit 直接操作 persona.md
    String prompt = buildPersonaPrompt(mode, existingPersona, changedScenes);
    runner.run(PERSONA_SYSTEM_PROMPT, prompt, "persona-generation", 180_000);

    // 后处理
    String persona = readPersonaFile();
    persona = stripSceneNavigation(persona);    // 移除导航区
    persona = escapeXmlTags(persona);           // 转义 XML 标签
    persona += "\n\n" + generateSceneNavigation(sceneIndex);
    writePersonaFile(persona);
}
```

---

### PR 4-D：PipelineManager — 完整调度器

**腾讯参考**：`src/utils/pipeline-manager.ts`（1179 行）

**核心数据结构**：

```java
class MemoryPipelineManager {
    // 配置（ms）
    int l1IdleTimeoutMs;        // 闲置超时（默认 600s）
    int everyNConversations;    // 稳态阈值（默认 5）
    boolean enableWarmup;       // 启用 warm-up

    int l2DelayAfterL1Ms;      // L1 后延迟（默认 90s）
    int l2MinIntervalMs;       // L2 最小间隔（默认 900s）
    int l2MaxIntervalMs;       // L2 最大间隔（默认 3600s）
    int sessionActiveWindowMs;  // 活跃窗口（默认 24h）

    // 重试
    int L1_RETRY_DELAY_MS = 30_000;  // 30s
    int L1_MAX_RETRIES = 5;

    // 状态
    Map<String, PipelineSessionState> sessionStates;    // conversation_count, warmup_threshold...
    Map<String, SessionTimerState> sessionTimers;       // l1Idle, l2Schedule
    Map<String, List<CapturedMessage>> messageBuffers;  // 等待 L1 的消息缓冲
    Map<String, Long> l2LastRunTime;                    // L2 上次运行时间

    // 队列（串行）
    SerialQueue l1Queue;
    SerialQueue l2Queue;
    SerialQueue l3Queue;

    // L3 互斥
    boolean l3Running = false;
    boolean l3Pending = false;

    // Session GC
    int SESSION_GC_EVERY_N = 50;   // 每 50 次 notify 触发
    int SESSION_GC_MULTIPLIER = 3;  // 不活跃倍数: activeWindow × 3
    int notifyCounter = 0;
}
```

**Warm-up 状态机**：

```java
int getEffectiveThreshold(PipelineSessionState state) {
    if (!enableWarmup || state.warmup_threshold <= 0) {
        return everyNConversations;  // 稳态
    }
    return Math.min(state.warmup_threshold, everyNConversations);
}

void advanceWarmupThreshold(PipelineSessionState state) {
    if (!enableWarmup || state.warmup_threshold <= 0) return;
    int next = state.warmup_threshold * 2;
    if (next >= everyNConversations) {
        state.warmup_threshold = 0;  // 毕业
    } else {
        state.warmup_threshold = next;
    }
}
```

**L2 downward-only timer**：

```java
void advanceL2Timer(String sessionKey) {
    long now = System.currentTimeMillis();
    Long lastL2 = l2LastRunTime.get(sessionKey);
    long minFloor = (lastL2 != null) ? lastL2 + l2MinIntervalMs : 0;
    long desiredTime = Math.max(now + l2DelayAfterL1Ms, minFloor);

    // tryAdvanceTo: 只在 desiredTime < 当前计划时间时移动
    if (timer.tryAdvanceTo(desiredTime, () -> onL2TimerFired(sessionKey, "delay-after-l1"))) {
        // advanced
    }
}

void armL2MaxInterval(String sessionKey) {
    long fireAt = System.currentTimeMillis() + l2MaxIntervalMs;
    timer.scheduleAt(fireAt, () -> onL2TimerFired(sessionKey, "max-interval"));
}

void onL2TimerFired(String sessionKey, String source) {
    // 冷会话检查：仅 max-interval 触发时适用
    if ("max-interval".equals(source)) {
        long inactive = System.currentTimeMillis() - state.last_active_time;
        if (inactive >= sessionActiveWindowMs) {
            return;  // 冷会话：停止 L2 polling，等下次 L1 事件 re-arm
        }
    }
    enqueueL2(sessionKey);
}
```

**错误恢复**：

```java
// L1 失败恢复
void runL1(String sessionKey) {
    try {
        l1Runner.run(sessionKey, buffer, Collections.emptyList());
        // 成功：重置 retry，推进状态，触发 L2 timer
        timers.l1RetryCount = 0;
        advanceWarmupThreshold(state);
        advanceL2Timer(sessionKey);
    } catch (Exception e) {
        // 消息放回 buffer（和新消息合并）
        messageBuffers.put(sessionKey, concat(buffer, currentBuffer));
        timers.l1RetryCount++;
        if (timers.l1RetryCount <= L1_MAX_RETRIES) {
            timers.l1Idle.schedule(L1_RETRY_DELAY_MS, () -> onL1IdleTimeout(sessionKey));
        } else {
            log.warn("L1 max retries reached, will resume on next conversation");
        }
    }
}

// L2 失败恢复
void runL2(String sessionKey) {
    try { l2Runner.run(sessionKey, cursor); }
    catch (Exception e) {
        armL2MaxInterval(sessionKey);  // 重新 arm，等下一个间隔重试
        return;
    }
}

// Destroy 超时保护
void destroy() {
    try {
        Promise.race(
            doFlush(),  // flush L1→L2→L3
            timeout(2000) // 2s 超时
        );
    } catch (TimeoutException e) {
        // 未完成 → persist checkpoint → 下次 start() 恢复
    }
    persistStates();  // 无论成功或超时，都 persist
}
```

---

### PR 4-E：AutoRecall — 混合检索注入

**腾讯参考**：`src/core/hooks/auto-recall.ts`（878 行）

**检索注入内容**：

#### stable 块（append 到 system prompt 尾部，可 cache）

```xml
<user-persona>
{persona.md 正文（剔除 scene-navigation 部分）}
</user-persona>

<scene-navigation>
## 可用场景
- {场景1名称}: {场景1摘要}
  路径: scene_blocks/{场景1文件名}
- {场景2名称}: {场景2摘要}
  路径: scene_blocks/{场景2文件名}
</scene-navigation>
```

#### dynamic 块（prepend 到用户消息前）

```xml
<relevant-memories>
- [{type}] {memory.content}
- [{type}] {memory.content}
...
</relevant-memories>

<memory-tools-guide>
## 记忆工具调用指南

当上方注入的记忆片段不足以回答用户问题时，可主动调用以下工具获取更多信息：

- **tdai_memory_search**：搜索结构化记忆（L1），适用于回忆用户偏好、历史事件节点、规则等关键信息。
- **tdai_conversation_search**：搜索原始对话（L0），适用于查找具体消息原文、时间线、上下文细节；也可用于补充或校验 memory_search 的结果。
- **read_file**（Scene Navigation 中的路径）：当已定位到相关情境，且需要该场景的完整画像、事件经过或阶段结论时使用。

### ⚠️ 调用次数限制
每轮对话中，tdai_memory_search 和 tdai_conversation_search **合计最多调用 3 次**。
- 首次搜索无结果时，可换关键词或换工具重试，但总调用次数不要超过 3 次。
- 若 3 次搜索后仍无结果，说明该信息不在记忆中，请直接根据已有信息回复用户，不要继续搜索。
</memory-tools-guide>
```

**三种检索策略自动降级**（Java 实现）：

```java
// ★ Java 生态：sqlite-vec 不可用。向量检索使用内存 List<float[]> + 自算余弦。
class EmbeddingService {
    List<float[]> vectors = new ArrayList<>();  // 与 l1_records 相同索引

    float[] embed(String text) {
        return dashScopeClient.embed(text, "text-embedding-v2"); // 1536 维
    }

    List<VectorResult> searchVector(float[] queryVec, int limit) {
        // 内存余弦相似度（10000 条 < 50ms，不需要 ANN）
        PriorityQueue<VectorResult> pq = new PriorityQueue<>(Comparator.comparingDouble(VectorResult::score));
        for (int i = 0; i < vectors.size(); i++) {
            double cosine = cosineSimilarity(queryVec, vectors.get(i));
            pq.offer(new VectorResult(i, cosine));
        }
        return pq.stream().sorted(Comparator.reverseOrder()).limit(limit).toList();
    }
}

List<MemoryRecord> searchMemories(String query) {
    try {
        return hybridSearch(query);  // FTS5 BM25 + 内存余弦 + RRF
    } catch (Fts5UnavailableException e) {
        return embeddingSearch(query);  // 降级：纯内存余弦
    } catch (EmbeddingUnavailableException e) {
        return ftsSearch(query);  // 降级：纯 FTS5 BM25
    }
}

List<MemoryRecord> hybridSearch(String query) {
    float[] queryVec = embed(query);
    CompletableFuture<List<FtsResult>> ftsFuture =
        CompletableFuture.supplyAsync(() -> store.searchFts(query));
    CompletableFuture<List<VectorResult>> vecFuture =
        CompletableFuture.supplyAsync(() -> embeddingService.searchVector(queryVec, limit * 3));

    return rrfFusion(ftsFuture.get(), vecFuture.get(), 60);
}

List<MemoryRecord> rrfFusion(List<FtsResult> fts, List<VectorResult> vec, int k) {
    Map<String, Double> scores = new HashMap<>();
    // FTS5 贡献
    for (int i = 0; i < fts.size(); i++) {
        scores.merge(fts.get(i).id, 1.0 / (k + i + 1), Double::sum);
    }
    // Vector 贡献
    for (int i = 0; i < vec.size(); i++) {
        scores.merge(vec.get(i).id, 1.0 / (k + i + 1), Double::sum);
    }
    return scores.entrySet().stream()
        .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
        .limit(maxResults)
        .map(e -> store.getById(e.getKey()))
        .collect(Collectors.toList());
}
```

**Budget 约束 + 超时保护**：

```java
RecallResult performAutoRecall(String userText) {
    // 5 秒超时保护（不阻塞用户）
    CompletableFuture<RecallResult> future = CompletableFuture.supplyAsync(() -> {
        List<MemoryRecord> results = searchMemories(userText);
        results = applyBudget(results, maxItems=5, maxChars=2000);
        return buildRecallResult(results);
    });

    try {
        return future.get(5000, TimeUnit.MILLISECONDS);
    } catch (TimeoutException e) {
        log.warn("AutoRecall timed out, skipping memory injection");
        return RecallResult.EMPTY;
    }
}
```

---

## 共通机制

### CleanContextRunner（P1 起使用）

**腾讯参考**：`src/utils/clean-context-runner.ts`（566 行）

```java
class CleanContextRunner {
    // 五层隔离
    String run(String systemPrompt, String userPrompt, String taskId) {
        // ① 空白会话历史
        Path tmpDir = Files.createTempDirectory("memory-core-" + taskId);
        Path sessionFile = tmpDir.resolve("session.json");

        // ② 替换 system prompt
        Map<String, Object> cleanConfig = new HashMap<>(hostConfig);
        cleanConfig.put("plugins.enabled", false);
        cleanConfig.put("tools.allow", enableTools ? List.of("read","write","edit") : List.of());
        cleanConfig.put("agents.defaults.systemPromptOverride", systemPrompt);

        // ③④⑤ 禁用 tools + 空工作区 + 禁用插件
        // → 全部由 cleanConfig 覆盖

        try {
            // 调 LLM（复用 MemoryLlmClient + 新 AgentContext）
            String output = llmClient.ask(cleanConfig, userPrompt, taskId);
            return output;
        } finally {
            Files.deleteIfExists(sessionFile);
        }
    }
}
```

### Checkpoint Split-State（P4 起使用）

**腾讯参考**：`src/utils/checkpoint.ts`（489 行）

```java
class CheckpointManager {
    // checkpoint.json 分两区
    // runner_states: { l0_message_cursor, l1_extraction_cursor, last_scene_name }
    // pipeline_states: { conversation_count, last_extraction_time, warmup_threshold, ... }

    // ★ 原子捕获（消除并发 agent_end 重复）
    void captureAtomically(String sessionKey, List<Message> messages) {
        withFileLock(checkpointPath, () -> {
            Checkpoint cp = read();
            RunnerState rs = cp.runnerStates.get(sessionKey);
            long cursor = rs != null ? rs.l0MessageCursor : 0;
            List<Message> newMessages = messages.stream()
                .filter(m -> m.timestamp > cursor)
                .collect(Collectors.toList());
            if (newMessages.isEmpty()) return;

            appendToConversationJsonl(newMessages);
            rs.l0MessageCursor = newMessages.get(newMessages.size()-1).timestamp;
            write(cp);  // atomicWriteJson: tmp + rename
        });
    }
}
```

---

## 附录：实现先后顺序与依赖关系

```
Phase 1 (P1): OffloadStorage → offload-L1 → PlanSolve fix → events.jsonl 停写
  └─ 前置：CleanContextRunner（L1 摘要需要隔离执行）

Phase 2 (P2): L1.5 TaskBoundary → L2 CanvasBuilder → MmdInjector
  └─ 依赖：P1 的 offload.jsonl（L2 需要 node_id=null 条目）

Phase 3 (P3): Token Tracker → compressByScoreCascade → aggressive → emergency
  └─ 依赖：P2 的 MMD 注入（aggressive 后需要 history MMD）

Phase 4 (P4): SqliteMemoryStore → L0Recorder → core-L1 → core-L2 → core-L3 → AutoRecall → PipelineManager
  └─ 依赖：P3 的压缩系统稳定运行

Phase 5 (P5): aligned 全量切换 → 注入零读 MySQL（ContextInjector 读 jsonl tail → MemoryWriter 停 events → TurnIndexResolver 换源 → Reclaimer/Cleaner → SessionRegistry LRU20）
  └─ 依赖：P4 全链路验证通过。灰度：tencent_aligned 按 userId 5%→100%，回滚 = false 恢复旧链路。

Phase 6 (P6): 关 L4 → 停 ContextCompression → 停 ObservationMasking → 物理删 events → MySQL 记忆表退役
  └─ 依赖：P4 全链路验证通过。无灰度，直接全量切。

Phase 7 (P7): FTS5 + DashScope + Qdrant + RRF 混合检索
  └─ 依赖：P6 全链路稳定运行。远期质量优化，不阻塞 P6 上线。
```

---

## Phase 4 补充：PlanSolve 任务恢复机制

> v7-refined §8.4 定义了架构方案。精确实现见 `PlanSolve-Checkpoint-Resume-实现方案.md`（同目录，411 行）。
> **存储方案**：复用现有 `message_plan` 表（MySQL），不引入新文件 I/O。

**核心要点**：
- Plan 状态（title/steps/stepStatus/notes）写 `message_plan` 表，`stages`(JSON) 列存 `{stepIdx, mode}`
- message_id = `"{sessionId}_plan_ckpt"`，利用已有 `uk_message_id` 唯一约束
- 恢复时：`loadPlanFromCheckpoint()` → 恢复 Plan 到 PlanningTool + 注入 Resume Prompt → `planning.getNextTask()` 取 in_progress 步骤
- 迭代存档：每轮 `planning.run(executorResult)` 后 upsert
- 任务完成：`deletePlanCheckpoint()` 软删除

**改动量**：1 文件（PlanSolveHandlerImpl.java），注入 1 个已有 Service，~70 行代码，零 DDL，零新文件。

---

## P1 补充：events.jsonl 停写

**改动**：
- `MemoryWriterImpl.captureArtifact()`：删除 `memoryBackend.appendEvent()` 调用
- `MemoryServiceImpl.replayFromEvents()`：标记 `@Deprecated`

**验证**：P1 之后 `_workspace/events.jsonl` 无新行写入。前端文件列表继续走 SSE `result` 事件（从来不依赖 events）。

---

## Phase 5：aligned 全量切换 · 注入零读（灰度 → 全量）

> refine §5.2 Phase 5 的实现级落地。目标：`tencent_aligned=true` 路径下，**注入链路零读记忆 MySQL**。
> 注意：session_context 不是去掉，而是**改读 offload jsonl tail**（refine Phase 5 明确要求）。

**灰度策略**：`agent.memory.tencent_aligned` 按 userId 5%→100%；回滚 = `tencent_aligned=false` 恢复旧链路（P0 读 MySQL）。

**改动清单**：

| 文件 | 类型 | 说明 |
|---|---|---|
| `ContextInjector.java`（重构前 `ContextInjectorImpl`） | 修改 | aligned 分支：`buildSessionContextContent` 改读 **offload jsonl tail**（最近 N 条工具摘要），**不再调 `toolSummaryService.loadForInjection()`**（MySQL 零读） |
| `MemoryWriterImpl.java` | 修改 | aligned 下停调 `memoryTurnWriter.writeTurn()`（events.jsonl 写 user_turn/assistant_turn 停写；user_turn 由 MySQL `chat_message` 兜底） |
| `TurnIndexResolver.java`（重构前 `TurnIndexResolverImpl`） | 修改 | 轮次解析 fallback 从 `memoryBackend.readEvents()` 换源（events 停写后断供，改读 core-L0 SQLite 统计） |
| `MemoryReclaimer` + `MemoryCleaner` | 新增 | retention GC（超龄 offload jsonl / refs / mmd 清理，P6 配套） |
| `SessionRegistry.java` | 修改 | LRU 容量 20 |
| `application.yml` | 修改 | `tencent_aligned=true`（已开）；`mysql_mirror_enabled` 保持 true（P6 关） |

**验证**：
- aligned 路径：ContextInjector **无**记忆 MySQL Repository 调用（grep/单测断言，refine §5.5-8）
- `_workspace/events.jsonl` 无新行
- CI：`PlanSolveMemoryIT` + MySQL 零读断言
- **P5 → P6 门禁**：全量 aligned 运行 **2 周**；指标达标；**零 dangling_pointer**（refine §5.4）

---

## Phase 6：L4 软退役 · 记忆域零 MySQL

> refine §5.2 Phase 6 的实现级落地（2026-08-07 按重构后结构更新类名）。
> 目标：会话内仅 runtime + offload-L3；**记忆域零 MySQL**。
> 重构预埋：`NoOpHistoryHydrator` / `NoOpMemoryWriter` / `NoOpPromptReader` 已就位，
> P6 走 feature-flag 切换即可，无需删代码。

**前置门禁**（缺一不可）：P3 offload-L3 + P4 recall 验收通过；618 E2E 零 `<conversation_summary>` 块完成；
**P5→P6 门禁**（refine §5.4）：全量 aligned 稳定 2 周 + 指标达标 + **零 dangling_pointer**。

**前置修复（P5 遗留隐患，P6 前必须完成）**：
- 🔴 **SQLite 连接池泄漏**：`SqliteMemoryStore.closeWorkspace()` 目前**无调用点**，`connections` Map 只增不减。
  P6 前由 Reclaimer 接管：LRU/超时驱逐时调用 `closeWorkspace(workspaceId)` 关闭连接。
- 🔴 **Reclaimer + MemoryCleaner 未落地**（refine §7.8 Retention）：retentionDays 清理 offload jsonl / refs / mmd，
  需**幂等 + activeMmd 保护 + 与连接池 GC 联动**。

**改动清单**（类名对齐 2026-08-07 重构后结构）：

| 文件 | 类型 | 说明 |
|---|---|---|
| `history/StandardHistoryHydrator` → `NoOpHistoryHydrator` | 切换 | 新会话**不再 hydrate L4 进 messages**（NoOp 已预埋，feature-flag 切换） |
| `history/HistoryTurnAppender.java` | 停写 | 停止 `appendTurn` |
| `history/ContextMemoryRepository.java` | 修改 | 新 conversationId **拒绝写** L4 |
| `BaseAgent.appendHistorySummaryBlock` | **删除** | 不再向 system 追加 summary |
| `write/MemoryWriterImpl` / `write/HistoryOnlyMemoryWriter` | 停写 | 收尾去掉 `appendTurn()` 调用（不再构造 L4 写命令） |
| `pipeline/MemoryPipelineFactory.java` | 切换 | 三模式组装：Full → History-only → NoOp（用 NoOpMemoryWriter） |
| `_workspace/events.jsonl` | 删除 | P1 已停写，P6 **物理删除残留文件** |
| `read/PromptReaderImpl` | 切换 | 记忆关闭时用 `NoOpPromptReader` |
| `core/store/SqliteMemoryStore.java` | 新增 | Reclaimer 接入 `closeWorkspace()`（连接池 GC） |
| `application.yml` | 修改 | `context_memory.enabled=false` 默认 |

**验证**（refine §5.5 对齐验收）：
- 新 conversation：**无六表 INSERT**；618 30 轮 **零 L4 summary**
- 新 session 零 L4（hydrate 无输出）
- events.jsonl 物理删除
- **SQLite 连接数 = 活跃 workspace 数**（无泄漏，Reclaimer GC 生效）
- **P6 → 结项**：八表终态签字；AFM 回归通过（refine §5.4）

---

> **配套文档索引**：
> - `memory-architecture-implementation-v7-refined.md` — 架构计划与 Phase 排期
> - `tencentdb-agent-memory-深度解析.md` — 腾讯源码逐层解析（3775 行）
> - 本文档 — 每个模块的具体实现（Prompt 全文 + 算法 + Java 适配）

---

## P7：混合检索增强（远期质量优化）

> v7-refined §10 定义了完整方案。P7 是 P6 之后的质量增强，不改变记忆写入/注入架构，仅升级检索链路。

### 架构

检索链路总览（三层：召回 / 融合 / 后处理）：

```mermaid
flowchart TB
  subgraph 召回层
    Q["搜索 query"] --> O["over-retrieve ×3"]
    O --> F["FTS5 BM25 · trigram"]
    O --> V["Qdrant cosine · HNSW 1536维"]
  end
  subgraph 融合层
    F --> R["RRF 融合 k=60"]
    V --> R
  end
  subgraph 后处理层
    R --> FIL["过滤 · 去重/权限"]
    FIL --> TR["截断 · applyBudget"]
  end
```

```
写入（Java → Python）:
  L1Deduper → HTTP POST /vectors/add { recordId, content, type, scene_name }
    → Python: DashScope embed → Qdrant upsert

检索（Java ← Python + SQLite）:
  CompletableFuture.allOf(
    SqliteMemoryStore.searchL1Fts(query, limit*3),     // 已有，不动
    VectorSearchClient.search(query, limit*3)            // 新增 HTTP
  ) → RRF 融合 → top(limit) → applyBudget
```

### Python 侧（Qdrant 向量服务）

```
POST /vectors/add      { recordId, content, type, scene_name }
GET  /vectors/search   ?q=xxx&limit=15&type=persona&scene=618主图 → [{recordId, score}]
POST /vectors/delete   { recordId }
```

- `qdrant-client` + DashScope Python SDK
- Qdrant collection: `l1_memories`，向量 1536 维，HNSW 索引
- payload: `{type, scene_name}` — 供 `memory_search` 按 type/scene 过滤

### Java 侧改动

| 文件 | 改动 |
|---|---|
| `VectorSearchClient.java` | **新增** — HTTP 调 Python |
| `AutoRecall.java` | `doRecall` → 双路并发 + RRF 融合 |
| `L1Deduper.java` | store/update/merge/delete → async VectorSearchClient |
| `MemorySearchTool.java` | 双路检索 + Qdrant payload 过滤 |

`SqliteMemoryStore.java` **不改**——FTS5 保留。

### 验收

```
□ FTS5-only vs FTS5+RRF: MRR 提升 ≥ 20%
□ "上次那个橙色的方案" → recall 含 "618 方案 v3 橙色定稿"
□ 向量路超时 → FTS5 降级可用
□ Qdrant 重启后数据完整
```

### 实现细则（左右两腿 + RRF，讨论沉淀）

**左腿 FTS5（已有不动，补细节）**
- 分词器：trigram（P4 已选，中文子串匹配；unicode61 对中文整串切分不可用；不上 jieba——收益边际）
- 索引：`l1_fts` 虚拟表含可过滤列 type/scene_name；trigger 同步主表（INSERT/UPDATE/DELETE 三支），无索引缝隙
- 查询：MATCH 语法；归一化前置（全角→半角、大写→小写、空白折叠）；同义 OR 扩展（内存同义词表）；空结果回退最近 N 条
- BM25：k1=1.2、b≈0.5（短文本削弱长度惩罚）

**右腿向量（Python Qdrant）**
- Embedding：DashScope `text-embedding-v2`（1536 维）；**换模型 = 全量重嵌**，V1 一次到位
- 向量化内容：L1 `content` 字段；type/scene_name 进 payload 过滤；type 前缀拼接可 A/B 验证
- Collection：`l1_memories` · Cosine · HNSW m=16 / ef_construct=128 / ef_search=128（查询旋钮）
- 写入顺序铁律：**SQLite 先提交 → 异步 /vectors/add**；退避重试 → 补偿任务对账（count vs l1_records）→ 检索降级 FTS5
- 检索：`search(limit×3, filter, score_threshold=0.4)`；p99 <500ms；5s 超时降级

**RRF 融合**
- `score = Σ 1/(60 + rank)`；只取排名不取分数（两路分布不可比）
- 双路命中自然加分 = 隐式交叉验证；一路失败 → 另一路原样输出（现有检索不受影响）

**环节完备性（对拍腾讯官方链路）**
- 腾讯链路：query → over-retrieve(×3) → [FTS5 BM25 稀疏检索 | Vector cosine 稠密检索] → RRF(k=60) → 过滤(去重/权限) → 截断(条目+字符+超时 budget)——7 环节我们全覆盖
- 术语对齐：FTS5 路即"稀疏检索"（BM25 是稀疏表示），与 P7.7 稀疏向量同族
- 权限过滤：单用户场景 = 存储级隔离（每 agent 一份 memory.db）+ Qdrant payload user_id 防御过滤；多租户扩展时此处先升级
- 截断三重 budget：条目数 + 字符数（applyBudget）+ 超时（AutoRecall 5s）

**扩展路径（远期评估，不阻塞 V1）**
- P7.5 查询改写：LLM 同义扩展（"促销图"→"促销图 OR 主图 OR banner"）→ 补 FTS5 同义短板
- P7.6 rerank：RRF top20 → cross-encoder 精排 → top5 → 压干扰项
- P7.7 稀疏向量：Qdrant sparse + DashScope v3 → dense+sparse 单引擎 hybrid，FTS5 退化为兜底