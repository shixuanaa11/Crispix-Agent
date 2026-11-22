# JD-Agent 用户输入工具实现指南（复刻 OpenClaw `request_user_input` 同款效果）

本文档指导你在 **Java / JD-Agent + OpenAI Chat API（tool calling）** 中实现与 OpenClaw（Codex app-server）同等体验的“用户输入工具”，达到 **一模一样的效果**：

- agent 在运行中发起 **结构化提问（多题/选项/可保密）**
- 系统把问题 **发回同一个对话来源**（UI 表单优先；否则纯文本编号回退）
- agent run **挂起等待** 用户的下一条消息
- 用户回复后，系统把回复 **解析为结构化 answers** 并继续 run

> OpenClaw 侧的证据参考（你可对齐其行为）
> - 参数类型：`ToolRequestUserInputParams` / `ToolRequestUserInputQuestion`
> - 行为：触发 `onBlockReply`，随后 `handleQueuedMessage(...)` 解析下一条消息并 resolve answers

---

## 1. 你需要实现的“能力”是什么（行为契约）

### 1.1 核心行为（必须一致）

当模型（或上层 harness）触发一次 `request_user_input`：

1. **在当前对话**向用户展示问题（推荐 UI 表单 / 选项按钮）。
2. **暂停当前 run**（不要让模型继续“猜答案”）。
3. 等待用户下一条消息（或 UI 提交）。
4. 将用户输入映射为结构化答案：
   - 单选/多选 options
   - free text（isOther）
   - secret（isSecret：不落日志/不回显）
5. 把 answers 作为 tool result 返给模型/harness，继续 run。

### 1.2 多题场景必须支持两种输入法

为了做到“跨渠道一致”，必须支持：

- **模式 A：编号选择**（适合聊天渠道）
  - 例：`2` 表示选择第 2 个 option
- **模式 B：keyed 多题回复**（适合一次回答多题）
  - 例：
    ```
    repo: openclaw
    scope: Tests
    ```

这与 OpenClaw 的测试行为一致（Codex user-input bridge 会把 keyed 回复映射到答案 id）。

---

## 2. 工具协议（建议你直接照搬）

### 2.1 Tool 名称

建议 tool 名就叫：

- `request_user_input`

（skills 里经常引用该名字；你也可以兼容别名 `AskUserQuestion` / `ask_user`，但最终都路由到同一个实现。）

### 2.2 参数结构（强烈建议与 OpenClaw 一致）

```json
{
  "threadId": "string",
  "turnId": "string",
  "itemId": "string",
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

字段含义：
- `threadId`：对话线程/会话 id（用于定位消息来源、路由回同一聊天）
- `turnId`：当前 run 的 turn id（用于并发隔离、恢复一致性）
- `itemId`：触发提问的工具项 id（用于调试/回溯）
- `questions[]`：问题列表
  - `id`：**必须唯一**，用于 keyed 回复映射与 answers 键
  - `header`：UI 标题（可选但推荐）
  - `question`：问题文本
  - `options`：
    - `null` 表示自由输入
    - 非空数组表示可选项（单选/多选由你扩展字段或默认单选）
  - `isOther`：允许用户填“其他”文本（无 options 或 options+other）
  - `isSecret`：答案为敏感信息（不要写日志/不要在聊天回显具体值）

### 2.3 返回结构（tool result）

```json
{
  "answers": {
    "choice": { "answers": ["Deep"] },
    "repo": { "answers": ["openclaw"] }
  }
}
```

**规则**：
- 以 question id 为 key
- `answers` 永远是数组（即使单选也用数组），便于统一处理

---

## 3. 运行时状态机（你要做到“挂起等待再继续”）

你需要在 JD-Agent 的执行器中加入一个“阻塞点”：

### 3.1 数据结构（建议）

```text
PendingUserInput:
  threadId
  turnId
  requestId        # tool call id（或你自己的 uuid）
  questions[]
  createdAt
  expiresAt        # 可选
  deliveryMode     # "ui_form" | "chat_text"
```

`PendingUserInput` 存在期间：
- 当前 turn 的 LLM 循环停止推进
- 新的用户消息先尝试匹配并完成该 Pending

### 3.2 挂起与恢复流程（必须）

1) LLM 返回 tool_call：`request_user_input`  
2) 你的系统：
   - 保存 Pending
   - 向用户发送问题（UI 或文本）
   - 返回一个“等待状态”（内部，不要继续让模型走下一步）
3) 用户回复到达：
   - 若存在匹配 threadId 的 Pending：解析为 answers
   - 将 answers 作为该 tool_call 的 result 注入到对话上下文
   - 继续该 turn（再次调用 LLM，让它基于 answers 继续）

> 关键：**用户回复必须进入同一个 run 的 follow-up 队列**，而不是被当作新任务开新 turn。

---

## 4. 交互呈现（UI 表单优先，纯文本回退）

### 4.1 UI 表单（推荐）

如果你的前端支持：
- 单选：radio
- 多选：checkbox
- 自由输入：textbox（可标 secret）

则把 `questions` 渲染为一个提交表单；提交时直接生成结构化 answers，不需要解析自然语言。

### 4.2 聊天纯文本回退（必须）

当 UI 不支持表单（如 Telegram/纯 CLI）：

- 对每个问题输出：
  - `header`
  - `question`
  - options 列表用 **编号 1..N**
  - 如果 `isOther` 为 true，说明可以直接输入文本

并提示用户两种回复方式：

- **单题编号**：`2`
- **多题 keyed**：
  ```
  <id>: <答案或选项label或编号>
  <id2>: <...>
  ```

---

## 5. 回复解析规则（要“像 OpenClaw 一样好用”）

### 5.1 解析优先级

收到用户一条消息 `text` 后：

1) 如果只存在 1 个 pending question，且用户回复是纯数字 `^\d+$`：
   - 视为对该题 options 的编号选择
2) 否则尝试解析 keyed：
   - 每行匹配：`^\s*([a-zA-Z0-9_-]+)\s*:\s*(.+?)\s*$`
   - key 对应 question id
3) 若 keyed 未命中，但只有 1 题且 `isOther=true` 或 options=null：
   - 全文作为自由输入
4) 否则：提示用户按格式重试（保持 pending 不变）

### 5.2 options 的匹配

对每个 question：
- 如果 options 存在：
  - 支持输入 `1..N` 编号
  - 支持输入 label 的大小写不敏感匹配（trim 后比对）
- 如果 options 不存在：
  - 直接作为自由输入

### 5.3 secret 处理

若 question.isSecret == true：
- 日志中将答案替换为 `***`
- 向用户的确认消息只回显“已收到”而不回显明文
- 存储时加密（或至少与普通消息分开存储）

---

## 6. 与 Skills 的集成（实现“一模一样的效果”的关键）

你的 skills（`SKILL.md`）会写类似：
> Prefer built-in user-input tools … e.g., `AskUserQuestion`, `request_user_input`, `ask_user` …

要做到“skill 写法不变但运行时可用”，你需要：

1. **在 tool 列表中暴露 `request_user_input`**（OpenAI tools schema）
2. 在 system prompt / developer prompt 中明确：
   - 当需要用户选择/确认时，优先调用 `request_user_input`（而不是发一堆自由文本问题）
3. 如果某 runtime 没有该工具（例如极简模式），skill 里的 fallback（编号文本）仍然能工作。

---

## 7. OpenAI Chat API（tool calling）落地建议（Java）

你需要把 `request_user_input` 加入 OpenAI tools：

- Tool schema（简化示例）：
  - name: `request_user_input`
  - parameters: `threadId, turnId, itemId, questions[]`

执行器伪流程：

1) `messages = [system + history + user]`
2) `chat.completions` 带 tools
3) 如果返回 tool_call：
   - 若是 `request_user_input`：
     - 保存 pending
     - 发问
     - **不要继续调用 LLM**
4) 当用户回复到达：
   - 解析 answers
   - 将 tool result 作为 `tool` role message（或你框架等价表示）附加到历史
   - 再次调用 `chat.completions` 继续

---

## 8. 时序图（端到端）

```mermaid
sequenceDiagram
  participant U as User
  participant A as JD-Agent Runtime
  participant L as OpenAI Chat API
  participant UI as Chat/UI

  U->>A: 用户请求（需要选择/确认）
  A->>L: chat.completions (tools包含 request_user_input)
  L-->>A: tool_call: request_user_input(questions...)
  A->>A: 保存 PendingUserInput(threadId,turnId,questions)
  A->>UI: 发送表单/编号问题（block reply）
  UI-->>U: 展示问题

  U->>UI: 回复（如 "2" 或 "repo: xxx"）
  UI->>A: 转发用户消息
  A->>A: 解析回复 -> answers
  A->>L: 继续 chat.completions（附加 tool result: answers）
  L-->>A: 继续输出（可能继续 tool calls 或最终回复）
  A->>UI: 输出最终结果
```

---

## 9. 关键边界条件（要和 OpenClaw 一样“不会乱”）

- **并发**：同一个 threadId 同时只能有一个 pending；否则需要 turnId 精确匹配
- **过期**：pending 需要 TTL（例如 10 分钟）；过期后提示用户重新发起
- **撤销**：用户发送 `cancel`/`/cancel` 可清除 pending（可选）
- **重入**：用户在 pending 期间发了新问题 → 先提示“请先回答上一个问题/或取消”
- **日志**：secret 不记录明文；普通答案可记录但要脱敏

---

## 10. 你要复制到自己项目的最小实现清单（MVP）

1) 定义 tool：`request_user_input`
2) 在 agent 执行器中加入 Pending 阻塞点
3) 实现两种展示：UI 表单（如有）+ 文本编号回退
4) 实现两种解析：纯数字单题 + keyed 多题
5) 把 tool result 注入回 LLM 历史并继续 run

做到这 5 步，你的效果就会与 OpenClaw 的 `request_user_input` 在体验层面一致。

