# 用户输入工具 `request_user_input`（兼容别名 `AskUserQuestion`）设计与实现（Crispix/JD-Agent 后端）

本文档基于 `JD-Agent-用户输入工具-request_user_input-实现指南.md`，描述如何在当前 `crispix-agent-backend`（Java）里落地一个与 OpenClaw 同款体验一致的 **用户输入工具**：

- **主工具名**：`request_user_input`（与 skills 生态兼容）
- **兼容别名**：`AskUserQuestion` / `ask_user` / `clarify`（可选，统一路由到同一实现）

目标效果：

- agent 运行中发起 **结构化提问（多题/选项/可保密）**
- 系统把问题 **发回同一个对话来源**（UI 表单优先；否则纯文本编号回退）
- agent run **挂起等待** 用户的下一条消息
- 用户回复后，系统把回复 **解析为结构化 answers** 并继续 run（把 answers 作为 tool result 注入）

> 背景：目前你们的 tool 调用链路是“模型发起 tool call → 后端同步执行 BaseTool.execute() → 以 tool_result 返回字符串”，缺少一种标准的“暂停执行、等待用户输入”的机制。本工具补齐这一能力。

---

## 目标与非目标

### 目标
- **模型侧**：能通过 tool call 发起 1~N 个问题（单选/多选/文本）并携带选项、默认值、是否必填等信息。
- **前端侧**：能把问题渲染成表单（radio/checkbox/input/select），并把答案回传。
- **后端侧**：
  - 能把 tool_result 以结构化 payload 输出到 SSE（`GptProcessResult.resultMap.eventData`）。
  - 能在用户回答后，恢复同一会话继续跑 agent（同一个 `sessionId` / `conversationId`）。
- **安全与可观测**：允许记录 `tool_call_id`、question ids、答案摘要，用于审计与排障。

### 非目标（本期不做/可选）
- 不做复杂的“表单验证 DSL”（如正则、范围、多步向导）。
- 不做“后端自动重放历史 step 的确定性执行”（只需把用户答案作为新的 user message 注入即可）。
- 不做前端统一组件（除非你们需要）；本文档只定义协议与最小渲染要求。

---

## 现状约束（基于当前代码）

### 1) Tool 执行是同步字符串返回
`BaseAgent.executeTool()` 当前逻辑会将 `availableTools.execute(name, args)` 的返回值强转为 `String`：

- 工具要么返回字符串，要么被当成错误。
- 因此：`request_user_input` 的一次 tool_call **只能用于“发问 + 挂起”**：后端保存 Pending，并把“问题表单 payload”通过 SSE 发给前端；随后 **停止推进当前 run**。真正的 tool result（`answers`）是在用户下一条消息到达、系统解析完成并恢复 run 时，才以 `role=tool` 的等价消息形式注入给模型。

### 2) SSE 输出结构可承载结构化 tool_result
你们的 SSE 返回是 `GptProcessResult`，其中 `resultMap.eventData` 会放入一个序列化的 `AgentResponse`（见 `BaseAgentResponseHandler`）。

换句话说：只要我们让 agent 产生一条 `messageType=tool_result` 的 `AgentResponse`，并在 `toolResult.toolName` 里标识为 `request_user_input`（或兼容别名），前端就能按 `eventData` 识别并渲染表单。

### 3) 会话透传已经具备
`MultiAgentServiceImpl.buildAgentRequest()` 已透传 `sessionId`（来自前端 `GptQueryReq`），因此 AskUserQuestion 只要把交互与恢复绑定在同一个 `sessionId` 即可。

---

## 工具协议设计（与 OpenClaw 对齐，建议照搬）

### Tool 名称
- **`request_user_input`**（建议主名）
- **别名兼容**（可选）：`AskUserQuestion` / `ask_user` / `clarify`

说明：
- skills（第三方 SKILL.md）里经常引用 `request_user_input`，因此建议你们 runtime 暴露该名字。
- 如果你们已经有大量内容引用 `AskUserQuestion`，也可以做别名工具：参数/行为完全一致，内部统一走同一套 Pending/解析/恢复逻辑。

### 参数与 tool result 约定格式（与 OpenClaw 示例一致）

**对外协议固定为下面两段 JSON 的形态**（你们与第三方 skill 对齐时，以这两段为准）：

1. **arguments**：顶层只有 `questions[]`；每题必须带 **`id`**（与下方 `answers` 的 key 一一对应，例如 `choice`、`repo` 这类业务 id）。
2. **`threadId` / `turnId` / `itemId`**：仍建议由执行器在收到 `tool_call` 后写入 `PendingUserInput`（映射见下节），**不必**出现在模型 arguments 里；与 OpenClaw 字段名兼容即可。

**可选兼容**：若模型漏传某题 `id`，后端在落 Pending 前可 **normalize** 补全唯一 id；下发给前端与生成 `answers` 时，一律以 **最终确定的** `questions[].id` 为准。

**`request_user_input` arguments（示例）：**

```json
{
  "questions": [
    {
      "id": "string",
      "header": "string",
      "question": "string",
      "isOther": false,
      "isSecret": false,
      "options": [
        { "label": "Fast", "description": "Use less reasoning" },
        { "label": "Deep", "description": "Use more reasoning" }
      ]
    }
  ]
}
```

> 说明：上例中 `"id": "string"` 表示占位；真实调用里应为稳定唯一标识（如 `choice`、`repo`），且须与 tool result 里 `answers` 的键名一致。

#### 与 Crispix / JD-Agent 的 ID 映射（不要照搬 OpenClaw 字面含义填错）

为兼容第三方 skill，**tool 参数名仍可叫** `threadId` / `turnId` / `itemId`（与 OpenClaw 一致），但在你们项目里应映射为下面实际字段（实现侧建议 **后端自动注入/覆盖**，不要依赖模型每次填对）。

| OpenClaw 风格字段 | 在本项目中的含义与取值来源 | 说明 |
|-------------------|---------------------------|------|
| `threadId` | **`GptQueryReq.sessionId` → `AgentRequest.sessionId`** | 与库表 `message_session.session_id`、多轮对话一致；用户提交答案后的下一次请求必须 **沿用同一 `sessionId`**，否则无法命中同一 `PendingUserInput`。 |
| `turnId` | **`GptQueryReq.traceId` → `AgentRequest.requestId`** | 表示「**本次** `/AutoAgent`（或等价入口）这一趟执行」的追踪 id；用于与并发、日志、单次 SSE 生命周期对齐。当前仓库没有单独的 `runId` 时，**用 `requestId` 充当 turn/run 边界**即可；若以后引入显式 `runId`，再替换此映射。 |
| `itemId` | **OpenAI `tool_call.id`**（即 `ToolCall.id`，常见 `call_...`） | 与「这一次 `request_user_input` 调用」绑定，用于把用户答案挂回正确的 pending、并生成对应的 tool result。 |

实现建议（强烈推荐）：

1. **模型可省略** `threadId` / `turnId` / `itemId`：在 agent 执行器解析到 `request_user_input` 的 `tool_call` 后，用当前 `AgentRequest` / `ToolCall` **自动写入或覆盖**上述三字段，再落库 `PendingUserInput`、再推给前端。
2. **前端展示**：原样展示模型传来的 `questions[]` 即可；`threadId/turnId/itemId` 主要用于你们自己关联 pending，可不在 UI 上展示。
3. **注意**：`GenieController` 构建 `AgentContext` 时当前把 `AgentContext.sessionId` 设成了 `request.getRequestId()`，与 `AgentRequest.sessionId`（来自 `GptQueryReq.sessionId`）**可能不一致**。实现 `request_user_input` 时，**Pending 与恢复应以 `AgentRequest.sessionId` 为准**（或与持久化层一致的那一字段），不要仅依赖 `AgentContext.sessionId`。

字段含义（OpenClaw 语义 + 上表项目映射）：
- `threadId`：对话线程/会话 id（用于定位消息来源、路由回同一聊天）→ **本项目 = `sessionId`**
- `turnId`：当前 run 的 turn id（用于并发隔离、恢复一致性）→ **本项目 = `requestId`（由 `traceId` 透传）**，直至你们引入独立 `runId`
- `itemId`：触发提问的工具项 id（用于调试/回溯）→ **本项目 = `tool_call.id`**
- `questions[]`：
  - `id`：**必须唯一**，与 tool result 里 `answers` 的 key **一一对应**（示例：`choice`、`repo`）；若模型漏传则由后端 normalize 补全（可选）
  - `header`：UI 标题（可选但推荐）
  - `question`：问题文本
  - `options`：
    - `null`/缺省：自由输入题
    - 非空数组：选项题（单选/多选可在你们扩展字段里补；MVP 可默认单选）
  - `isOther`：允许用户填“其他”自由文本
  - `isSecret`：敏感答案（不要写日志/不要在聊天回显具体值）

### 返回结构（tool result）——与 OpenClaw 对齐

工具最终需要把用户回答组织为：

```json
{
  "answers": {
    "choice": { "answers": ["Deep"] },
    "repo": { "answers": ["openclaw"] }
  }
}
```

> 说明：`answers` 下的 `choice`、`repo` 必须与 arguments 里对应题目的 `questions[].id` 相同（两题两键）；多题时以此类推。

规则：
- 以 `question.id` 为 key（示例中 `choice`、`repo` 即两道题的 `id`）
- `answers` 永远是数组（即使单选也用数组），便于统一处理

---

## 前端/调用方交互协议（必须约定）

### 1) 如何识别这是一个“提问事件”
前端从 SSE 里拿到 `GptProcessResult.resultMap.eventData`，当：
- `eventData.messageType` 对应 `AgentResponse.messageType == "tool_result"`
- 且 `eventData.toolResult.toolName` 为 `request_user_input`（或别名 `AskUserQuestion`）
- 且 `eventData.toolResult.toolParam`/`toolResult` 中包含 `questions[]`（用于渲染）

则渲染交互表单，并暂停“把该条当作普通聊天输出”的处理。

### 2) 用户作答如何回传（两种模式必须支持）
对齐指南，你们必须支持两种输入法：

- **模式 A：编号选择**（适合聊天渠道）
  - 单题时，用户回复 `2` 表示选择第 2 个 option
- **模式 B：keyed 多题回复**（适合一次回答多题）
  - 示例：
    ```text
    repo: openclaw
    scope: Tests
    ```

回传通道建议：
- 仍走你们已有 `queryAgentStreamIncr` / `AutoAgent` 链路
- 保证带上同一个 `sessionId`（对应 `threadId`）

---

## 后端实现建议（按你们项目结构）

### A. 新增工具类：`request_user_input`
路径建议：
- `src/main/java/com/jd/genie/agent/tool/common/RequestUserInputTool.java`

实现要点：
- `getName()` 返回 `"request_user_input"`
- `toParams()`：按本节“参数结构”生成 JSON schema（`threadId/turnId/itemId/questions[]`）
- `execute(input)`：
  - **不要**在这里等待用户输入（后端无法阻塞）
  - 做最小校验（questions 非空、id 唯一、options label 非空等）
  - 把本次提问写入一个 Pending（见下节状态机）
  - 返回一个用于前端渲染的 payload（可放在 `toolResult` 或 `toolParam` 里；你们现有 `AgentResponse.ToolResult` 同时有 `toolParam` 与 `toolResult` 字段）

别名兼容（可选）：
- 额外实现一个 `AskUserQuestionTool`，`getName()` 返回 `"AskUserQuestion"`，内部直接委托到 `RequestUserInputTool`（同一套 Pending 存储）。

### B. 注册到 ToolCollection
在 `GenieController.buildToolCollection()` 中加入：
- new `AskUserQuestionTool()` 并 `setAgentContext(agentContext)`
- `toolCollection.addTool(...)`

### C. 运行时状态机：挂起等待再继续（必须）
对齐指南，你需要在 JD-Agent 执行器中加入 Pending 阻塞点。

#### C1. 建议数据结构
```text
PendingUserInput:
  threadId
  turnId
  requestId        # tool call id（或你自己的 uuid）
  itemId
  questions[]
  createdAt
  expiresAt        # 可选（TTL）
  deliveryMode     # "ui_form" | "chat_text"
```

#### C2. 挂起与恢复流程（必须）
1) LLM 返回 tool_call：`request_user_input`  
2) 系统：
   - 保存 Pending（按 threadId/turnId）
   - 向用户发送问题（UI 或文本）
   - **停止推进当前 run**（不要继续调用 LLM）
3) 用户回复到达：
   - 若存在匹配 threadId 的 Pending：按解析规则（见下节）解析为 answers
   - 将 answers 作为该 tool_call 的 result 注入到对话上下文（等价于追加一条 `role=tool` 消息）
   - 继续该 turn（再次调用 LLM，让它基于 answers 继续）

> 关键：用户回复必须进入同一个 run 的 follow-up 队列，而不是被当作新任务开新 turn。

### D. ResponseType 扩展（可选）
当前 `ResponseTypeEnum` 只有 `markdown/text/card`。如果前端希望更明确：
- 增加 `form` 或 `ask_user` 类型
- 在 `BaseAgentResponseHandler.buildIncrResult()` 里根据 toolName 设置 `streamResult.responseType`

这不是必需，但能让前端逻辑更干净。

---

## 回复解析规则（像 OpenClaw 一样好用）

收到用户一条消息 `text` 后，解析优先级（对齐指南）：

1) 若只存在 1 个 pending question，且用户回复是纯数字 `^\d+$`：
   - 视为对该题 options 的编号选择
2) 否则尝试解析 keyed：
   - 每行匹配：`^\s*([a-zA-Z0-9_-]+)\s*:\s*(.+?)\s*$`
   - key 对应该题 **normalize 后的** id（与前端收到的 `questions[].id` 一致）
3) 若 keyed 未命中，但只有 1 题且 `isOther=true` 或 options=null：
   - 全文作为自由输入
4) 否则：提示用户按格式重试（pending 不变）

options 匹配：
- 支持输入 `1..N` 编号
- 支持输入 label 的大小写不敏感匹配（trim 后比对）

secret 处理（`isSecret=true`）：
- 日志中将答案替换为 `***`
- 向用户的确认消息只回显“已收到”而不回显明文
- 存储时加密（或至少与普通消息分开存储）

---

## 兼容 Skills 生态的落地建议

为了让第三方 skill（如 baoyu-skills）在你们运行时可用：

- 在 tools 列表中暴露 `request_user_input`
- 在 system prompt 里明确：当需要用户选择/确认时优先调用 `request_user_input`
- 若极简 runtime 不启用该工具，skill 的 fallback（纯文本编号）仍能工作

这样同一份 skill 能在“有/无 AskUserQuestion”两种环境下自然降级。

---

## 测试清单（建议）

### 单元测试
- 输入 questions 为空 → 返回错误 JSON 或 error string
- select 题 options 为空 → 错误
- 模型未传每题 `id` → normalize 后生成唯一 id，且 `answers` key 与之对齐
- 模型显式传入重复 `id` → 按你们策略报错或去重（需有明确单测）

### 联调测试（SSE）
- 触发 `request_user_input` tool call → SSE 输出 eventData 中出现 tool_result，toolName=`request_user_input`（或别名），包含 `questions[]` payload
- 前端渲染表单 → 回传 answers（编号/或 keyed）→ 后端解析为 `{ answers: { <id>: { answers: [...] } } }`
- 后端将 answers 作为该 tool_call 的 tool result 注入历史并继续 run（再次调用 LLM）

---

## 参考：你们当前关键代码位置

- 工具执行入口：`src/main/java/com/jd/genie/agent/agent/BaseAgent.java` 的 `executeTool()`
- 工具注册：`src/main/java/com/jd/genie/controller/GenieController.java` 的 `buildToolCollection()`
- SSE 结构化输出：`src/main/java/com/jd/genie/handler/BaseAgentResponseHandler.java`
- SSE 对外 DTO：`src/main/java/com/jd/genie/model/response/GptProcessResult.java`

