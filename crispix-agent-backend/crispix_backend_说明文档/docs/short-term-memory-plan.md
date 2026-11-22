# 短期记忆落地方案（LangGraph Checkpointer 对齐）

> 产品历史表（`message_session` / `message` / `message_result`）与 Agent 运行时 checkpoint **分表、分职责**。

## 目标

| 尺度 | 模块 | 跨 HTTP | 存储 |
|---|---|---|---|
| 短期 | `HistoryHydrator` → `messages[]` | hydrate | legacy 读产品表 **或** `conversation_checkpoint` |
| 会话 | Offload | 已有 jsonl | workspace |
| 长期 | Memory Core | AutoRecall | pg/sqlite + JSONL |

---

## Phase 1 · Legacy Hydrate（默认，**已上线**）

**改动**：`memory.enabled=true` 且 `context_memory.enabled=false` 时，仍装配 `StandardHistoryHydrator`。

**读路径**：`LegacySessionHydrator` 从 `message_session` + `message_result` 重建近 N 轮 user/assistant。

**配置**：

```yaml
autobots.autoagent.session_memory.max_turns: 8
```

---

## Phase 2 · Conversation Checkpoint（可选，**代码已上线**；默认关开关）

**新表**：`conversation_checkpoint`（MySQL JSON，与产品历史分离）

**写路径**：`finishTurn` → 序列化 `runtimeMessages` → UPSERT by `conversation_id`

**读路径**：`hydrate` → 优先 checkpoint → miss 则 fallback legacy

**配置**：

```yaml
autobots.autoagent.agent.memory.short_term.checkpoint_enabled: true
autobots.autoagent.agent.memory.short_term.max_messages: 200
```

**DDL**：见 [conversation_checkpoint.sql](./ddl/conversation_checkpoint.sql)

### 构建规则（写 / 读）

| 规则 | 说明 |
|---|---|
| **何时写** | 每轮 HTTP 结束，`finishTurn` 将 `executor.getMemory().getMessages()` **整包 UPSERT** |
| **写前过滤** | 去掉 `ephemeral=true`（next_step 引导词）；超过 `max_messages` 只**保留尾部 N 条** |
| **何时读** | 下轮请求开始 `hydrate()`，加载进 Agent memory，再 append 本轮用户新消息 |
| **不序列化** | `offloaded` / `mmdContextMessage` / `mmdInjection` 等内部标记 |

实现：`ConversationCheckpointMessageCodec.prepareForSave()`。

---

## Checkpoint 构建示例（短对话 vs 长对话）

以下默认 `checkpoint_enabled=true`，`max_messages=200`。若关闭 checkpoint，则 fallback **legacy**（每轮仅 user + 最终 assistant 一对，见例 2 对比）。

### 例 1 · 短对话 · React · 2 轮（无工具）

**第 1 轮** — 用户：「帮我做一张天猫主图，简约风」

本轮结束时 runtime memory（简化）：

```
[1] USER      「帮我做一张天猫主图，简约风」
[2] ASSISTANT 「好的，我建议简约白底+居中商品…（最终答复）」
[3] USER*     next_step 引导词（ephemeral=true → 保存时丢弃）
```

写入 checkpoint 的 JSON（2 条）：

```json
[
  {"role":"USER","content":"帮我做一张天猫主图，简约风"},
  {"role":"ASSISTANT","content":"好的，我建议简约白底+居中商品…（最终答复）"}
]
```

`conversation_checkpoint` 表：

| conversation_id | message_count | turn_count |
|---|---|---|
| conv-001 | 2 | 1 |

**第 2 轮** — 用户：「刚才说的简约风，主色改成红色」

1. `hydrate` 加载上表 2 条  
2. append 本轮 USER + 本轮 ASSISTANT  
3. `finishTurn` 再写 checkpoint（4 条）：

```json
[
  {"role":"USER","content":"帮我做一张天猫主图，简约风"},
  {"role":"ASSISTANT","content":"好的，我建议简约白底…"},
  {"role":"USER","content":"刚才说的简约风，主色改成红色"},
  {"role":"ASSISTANT","content":"明白，在上一轮简约方案基础上，主色改为红色…"}
]
```

第 2 轮模型能看见第 1 轮原话，可理解「刚才说的简约风」。

---

### 例 2 · 短对话 · React · 1 轮带工具（checkpoint vs legacy）

用户：「按这张参考图生成主图」+ 上传图片

**本轮 runtime memory（ReAct）：**

```
[1] USER       「按这张参考图生成主图」+ imageUrls
[2] ASSISTANT  toolCalls: [generate_image(...)]
[3] TOOL       toolCallId=call_1, content=「{fileId: file_xxx, ...}」
[4] ASSISTANT  「已生成主图，风格与参考图一致…」
[5] USER*      ephemeral next_step
```

**checkpoint 保存（4 条，含 tool 链）：**

```json
[
  {"role":"USER","content":"按这张参考图生成主图","imageUrls":["https://..."]},
  {"role":"ASSISTANT","content":null,"toolCalls":[{"id":"call_1","name":"generate_image"}]},
  {"role":"TOOL","toolCallId":"call_1","content":"{\"fileId\":\"file_xxx\"}"},
  {"role":"ASSISTANT","content":"已生成主图，风格与参考图一致…"}
]
```

**legacy hydrate（checkpoint 关闭）仅 2 条：**

```json
[
  {"role":"USER","content":"按这张参考图生成主图"},
  {"role":"ASSISTANT","content":"已生成主图，风格与参考图一致…"}
]
```

中间 tool 过程丢失；若下轮问「你用的哪个 fileId」，legacy 可能答不准，checkpoint 可以。

---

### 例 3 · 长对话 · 8 轮纯聊天（未触顶）

8 轮问答，每轮 1 user + 1 assistant，无 tool → checkpoint 内 **16 条**，小于 `max_messages=200`，**全量保留**：

```
U1 → A1 → U2 → A2 → … → U8 → A8
```

第 9 轮 hydrate 时，模型可见全部 8 轮原文。

---

### 例 4 · 长对话 · 触顶截断（`max_messages=200`）

20 轮对话，每轮 ReAct 约 15 条（user + assistant + 多次 tool）≈ **300 条**。

`prepareForSave(..., 200)` **只保留最后 200 条**（从头部截断）：

```
丢弃：约第 1～7 轮的消息
保留：第 8～20 轮（尾部 200 条）
```

**与 legacy `max_turns=8` 对比：**

| | checkpoint | legacy |
|---|---|---|
| 截断单位 | **message 条数**（200） | **轮次**（8 轮 ≈ 16 条 U+A） |
| 单轮多 tool | 一轮占多条，更快触顶 | 每轮仍只占 2 条（问+最终答） |
| 保留内容 | 近期完整 tool 链 | 近期仅问+最终答 |

---

### 例 5 · Plan-Solve · 跨 2 轮 HTTP

**第 1 轮（Plan）** — 用户：「给手机壳做一套主图+详情页」

`finishTurn` 写入 executor 全量 memory（示意）：

```json
[
  {"role":"USER","content":"给这个手机壳做一套主图+详情页"},
  {"role":"ASSISTANT","toolCalls":[...],"content":null},
  {"role":"TOOL","content":"plan created: 3 steps"},
  {"role":"ASSISTANT","content":"已完成主图初稿，详情页进行中…"}
]
```

同时 **`message_plan`** 存 `steps` / `stepStatus` / `stepIdx`（任务断点，与 checkpoint 分离）。

**第 2 轮（新 HTTP）：**

```
hydrate()           → 加载 conversation_checkpoint
copyHydratedMessages(executor → planning)
[可选] message_plan → 恢复 Plan 断点
append 用户新消息 → ReAct / Plan 循环
finishTurn()        → 更新 checkpoint
```

| 存储 | 管什么 |
|---|---|
| `conversation_checkpoint` | 跨轮对话 + tool 链 |
| `message_plan` | 本轮 Plan 任务进度 |

---

### 例 6 · 单轮时序（何时读写 checkpoint）

```
HTTP 请求开始
  hydrate()              ← 读「上一轮结束态」（不含本轮）
  append 用户消息
  ReAct / Plan 循环
  SSE result
  finishTurn()
    save checkpoint      ← 写「含本轮完整 memory」
HTTP 结束
```

第 N 轮进行中，checkpoint 仍是第 N-1 轮结束态；第 N+1 轮 hydrate 才能看到第 N 轮。

---

### 短 vs 长 · 对照表

| 场景 | checkpoint 内容概要 | 约条数 |
|---|---|---|
| 短对话 2 轮、无 tool | U1, A1, U2, A2 | 4 |
| 短对话 1 轮、3 次 tool | U, A+tool, T, …, A | ~8 |
| 长对话 8 轮、无 tool | 16 条全保留 | 16 |
| 长对话 20 轮、多 tool | 尾部 200 条，头部丢弃 | ≤200 |
| legacy fallback | 每轮仅 U+A | ≤8 轮×2=16 |

### 与产品历史表的区别（同一段对话）

**产品层** `message_*`（给前端）：

```
message_session.user_query = 「帮我做天猫主图」
message 表: plan / tool_result / result 等 SSE 事件
message_result.result_text = 「好的，我建议简约白底…」
```

**checkpoint**（给 LLM）：runtime `Message[]`（role + content + toolCalls），**不**把 plan 卡片 JSON 原样塞进 checkpoint。

---


LangGraph **不为 ReAct / Plan 各做一套 checkpointer**，而是：**同一 checkpointer + 同一 `thread_id`**，差别在 **Graph State 的字段形状**。

| LangGraph | Crispix React | Crispix Plan-Solve |
|---|---|---|
| `thread_id` | `conversationId` | 同左 |
| State 主载体 | `messages[]` | `messages[]` + Plan 字段 |
| 单 agent 循环 | `ReactHandlerImpl` → `ReactImplAgent` | — |
| Planner / Executor / Replanner | — | `PlanningAgent` / `ExecutorAgent` / `SummaryAgent` |
| Plan 任务态 | `plan` / `past_steps` 在 graph state | `message_plan` 表（steps / stepStatus / stepIdx） |
| 跨轮对话 hydrate | checkpointer load | `history().hydrate(executor)` |
| Planner 看到历史 | 同一 state | `copyHydratedMessages(executor → planning)` |
| 回合结束写 checkpoint | super-step 或 invoke 结束 | `finishTurn(executor.messages)` |
| Plan 迭代中存档 | state 内 plan 字段更新 | `savePlanCheckpoint()` 每轮 planning 后 |

### 数据流（两层短期状态）

```mermaid
flowchart TB
  subgraph CONV["跨 HTTP · conversation 级（React / Plan 共用）"]
    CP["conversation_checkpoint / legacy hydrate"]
    MSG["messages[]"]
    CP --> MSG
  end

  subgraph PLAN["Plan 专用 · session 级"]
    MP["message_plan<br/>plan / stepStatus / stepIdx"]
  end

  subgraph REACT["React"]
    R1["hydrate → executor.run"] --> FIN["finishTurn 写 CP"]
  end

  subgraph PLANSOLVE["Plan-Solve"]
    P1["hydrate → executor"] --> P2["copy → planning"]
    P2 --> P3["message_plan 恢复 Plan"]
    P3 --> P4["plan / execute / replan"]
    P4 --> P5["savePlanCheckpoint"]
    P5 --> FIN2["finishTurn 写 CP"]
  end

  REACT --> CONV
  PLANSOLVE --> CONV
  PLANSOLVE --> PLAN
```

**要点**：

- **`conversation_checkpoint`**：跨轮「用户/助手/工具说了啥」——两种模式共用。
- **`message_plan`**：Plan 模式「任务做到哪、下一步是什么」——≈ LangGraph `PlanExecute.plan` / `past_steps`。
- LangGraph 把两层塞进 **一个 state 对象**；你们用 **两张表**，职责更清晰，也与前端 SSE 历史表分离。

**代码入口**：

- React：`ReactHandlerImpl` — hydrate + finishTurn
- Plan：`PlanSolveHandlerImpl` — hydrate + copyHydratedMessages + message_plan 恢复/存档 + finishTurn

---

## LangGraph 怎么分层？和「对话记忆 / 历史」一样分开吗？

### LangGraph 官方只明确分两层

| 层 | 机制 | 范围 | 典型内容 |
|---|---|---|---|
| **短期** | **Checkpointer** + `thread_id` | 单 thread（≈单对话） | graph state，含 `messages[]`、Plan 字段等 |
| **长期** | **Store** | 跨 thread | user 偏好、fact、共享知识 |

文档：[Persistence](https://docs.langchain.com/oss/python/langgraph/persistence) · [Memory overview](https://langchain-ai.github.io/langgraph/concepts/memory/)

LangGraph **没有**内置第三层叫「产品展示历史」——checkpointer 里的 `messages` 往往就是 Agent 续聊用的**唯一对话真源**。

### 那「对话记忆」和「历史记录」在 LangGraph 里分不分？

**官方模型里：不分。**  
Thread 的 checkpoint state（尤其 `messages`）同时承担：

- Agent 下一轮推理的上下文（对话记忆）
- 从 checkpoint 读出的会话内容（若 UI 直接绑 graph state）

很多 LangGraph 示例 / Agent Server：**一个 persistence 后端管 thread**，UI 和 Agent 读同一份 state。

### Crispix 为什么要多分一层？

你们是 **HTTP 无状态 + SSE 流式落库 + 富交互 UI**，天然多出 **产品历史层**：

| 层 | Crispix | LangGraph 典型 |
|---|---|---|
| **产品历史（给前端）** | `message_session` + `message` + `message_result` | 常无独立层，或 UI 读 checkpoint |
| **Agent 短期（给 LLM）** | `conversation_checkpoint` / legacy hydrate → `messages[]` | Checkpointer → `state.messages` |
| **Plan 任务态** | `message_plan` | `state.plan` / `past_steps` |
| **长期** | Memory Core | Store |

所以：

- **LangGraph**：短期（checkpointer） vs 长期（store）——**两层**。
- **Crispix**：产品历史 vs Agent checkpoint vs 长期 Core——**三层**，其中「产品历史 vs Agent checkpoint」是**应用架构选择**，不是 LangGraph 强制要求的。

### 对照表

| 问题 | LangGraph | Crispix |
|---|---|---|
| Agent 跨 HTTP 续聊靠啥？ | Checkpointer + `thread_id` | hydrate + `conversation_checkpoint` |
| 前端历史页靠啥？ | 常同源 checkpoint，或自建 API | **固定**读 `message_*` 表 |
| 两者是否必须分表？ | **不必须** | **建议分**（SSE 事件模型 ≠ runtime Message[]） |
| Plan 任务断点 | 同在 graph state | `message_plan`（session 级） |
| 长期用户画像 | Store | Memory Core L0–L3 |

**Legacy hydrate 的特殊性**：Phase 1 从**产品表**反推 Agent `messages[]`，是过渡捷径；Phase 2 checkpoint 才是与 LangGraph 对齐的 **Agent 专用持久化**，与前端历史并行、不替代。

---

## 验收

1. 同 conversation 连聊 3 轮，第 3 轮能引用第 1 轮内容  
2. 前端历史页仍只读 `message_*` 表，行为不变  
3. `checkpoint_enabled=true` 时日志出现 `[Memory][Checkpoint] saved/loaded`  
4. checkpoint miss 时 fallback legacy，不阻塞对话  
5. **Plan 模式**：跨轮对话 + `message_plan` 断点恢复互不干扰  

---

## 与 LangGraph 对照（速查）

| LangGraph | Crispix |
|---|---|
| `checkpointer` + `thread_id` | `conversation_checkpoint` + `conversationId` |
| `state.messages` | checkpoint JSON / legacy hydrate |
| `state.plan` / `past_steps` | `message_plan` |
| `Store`（跨 thread） | Memory Core L0–L3 |
| （通常无独立 UI 历史表） | `message_*` 产品层 |

## 外部参考

- [Checkpointers](https://docs.langchain.com/oss/python/langgraph/checkpointers)
- [Persistence（Checkpointer vs Store）](https://docs.langchain.com/oss/python/langgraph/persistence)
- [Memory overview](https://langchain-ai.github.io/langgraph/concepts/memory/)
- [Plan-and-Execute 教程](https://langchain-ai.github.io/langgraph/tutorials/plan-and-execute/plan-and-execute/)
