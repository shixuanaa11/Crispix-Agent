# Summary 阶段 LLM Token 计量解决方案

## 1. 问题描述

**现象**：规划/执行阶段经 SSE 落库的 LLM 调用能带上 `usage` 并写入 `message` / 累加 `message_session`；**总结（Summary）阶段**的 LLM 调用**没有**进入同等链路，导致该阶段 token **未计入**会话统计。

**影响**：同一段用户消息（`message_session`）在「整段执行完」做 `conversation` 累加时，**少算**总结模型的一次（或多次）调用用量；若未来按段展示「本段已用 token」，数据会系统性偏低。

---

## 2. 根因分析（代码依据）

### 2.1 Summary 走 `LLM.ask`，且固定非流式

`SummaryAgent.summaryTaskResult` 中调用：

```text
getLlm().ask(context, singletonList(userMessage), emptyList(), false, 0.01)
```

即 **`stream = false`**，不经过 `SSEPrinter`，也不会触发 `BaseAgentResponseHandler.persistFinal` 那条「SSE → 反序列化 → 持久化」链路。

### 2.2 非流式 `LLM.ask` 未解析 `usage`

`LLM.ask` 在非流式分支里对 `callOpenAI` 返回的 JSON **只解析** `choices[0].message.content`，**未读取**根节点上的 `usage`（与 `askTool` 非流式分支中 `applyUsageNode` 的处理不一致）。

因此即使网关/OpenAI 兼容响应里带了 `prompt_tokens` / `completion_tokens` / `total_tokens`，当前实现也会**直接丢弃**。

### 2.3 `TaskSummaryResult` 已预留字段但未赋值

`com.jd.genie.agent.dto.TaskSummaryResult` 已包含 `inputTokens` / `outputTokens` / `totalTokens`，但 `SummaryAgent.parseLlmResponse` / `summaryTaskResult` **从未**从 LLM 响应写入，下游自然无法用于落库或观测。

### 2.4 （次要）若将来 Summary 改为流式 `ask`

`LLM.callOpenAIStream` 当前同样**未**合并 SSE 中的 `usage` 块（与 `callOpenAIFunctionCallStream` 不同）。若以后 `SummaryAgent` 改为 `stream=true`，需在文档实现阶段一并补齐流式 `usage`，否则仍漏计。

---

## 3. 目标

| 目标 | 说明 |
|------|------|
| **计量完整** | Summary 一次非流式（或流式）调用的 `usage` 与 `askTool` 同源解析 |
| **与会话统计对齐** | 至少累加到当前 `message_session`；`conversation` 仍依赖既有「段末 flush」即可自动包含 |
| **兼容现有调用方** | 尽量不破坏现有 `CompletableFuture<String> ask(...)` 签名；优先**重载**或新增方法 |

---

## 4. 推荐方案（分两层）

### 4.1 LLM 层：非流式 `ask` 解析 `usage` 并返回

**做法（推荐）**：新增「带用量」的返回类型，避免大范围改动现有 `ask` 调用方。

1. 新增 DTO（示例命名）：
   - `com.jd.genie.agent.llm.LlmTextResponse`  
   - 字段：`String content`；`Integer promptTokens` / `completionTokens` / `totalTokens`（与 `ToolCallResponse` 语义对齐，便于复用 `applyUsageNode`）

2. 新增方法（示例）：

   ```text
   CompletableFuture<LlmTextResponse> askWithUsage(
       AgentContext context,
       List<Message> messages,
       List<Message> systemMsgs,
       boolean stream,
       Double temperature)
   ```

3. **非流式**实现要点：在现有 `thenApply` 解析 `choices` 之后，若 `jsonResponse.has("usage")`，调用与 `askTool` **相同的** `applyUsageNode` 逻辑（可将 `applyUsageNode` 抽成对「builder 或 LlmTextResponse.LlmTextResponseBuilder」的公共方法，避免两套解析）。

4. **流式**（若需要）：在 `callOpenAIStream` 中仿照 `callOpenAIFunctionCallStream`：
   - 循环中记录最后一个非空 `usage` 节点；
   - OpenAI 流式请求体增加 `stream_options.include_usage = true`（与 `askTool` 一致）；
   - `complete` 前组装 `LlmTextResponse`。

5. **保持旧 `ask`**：`ask(...)` 内部可改为 `return askWithUsage(...).thenApply(LlmTextResponse::getContent)`，行为与现网一致，仅多一次对象包装（或可保留原实现、仅 Summary 改用 `askWithUsage`）。

**供应商差异说明**：当前 `applyUsageNode` 面向 OpenAI 兼容字段名（`prompt_tokens` 等）。若总结模型走 Claude 网关且 JSON 结构不同，需在同一节点增加分支或统一由网关转成 OpenAI 形态（与 `askTool` 保持一致策略）。

---

### 4.2 业务层：Summary 写回用量并累加 `message_session`

**做法**：

1. `SummaryAgent.summaryTaskResult` 改为调用 `askWithUsage`（非流式保持 `false`）。

2. 将解析到的 token 写入 `TaskSummaryResult` 三个字段（便于 `PlanSolveHandlerImpl` / `ReactHandlerImpl` 打日志或后续扩展）。

3. **累加会话**：在拿到 `LlmTextResponse` 且 `sessionId` 有效时，调用已有：

   ```text
   messageSessionService.addLlmTokens(sessionId, input, output, total)
   ```

   其中 `sessionId` 使用 **`AgentContext.getSessionId()`**，须与持久化层使用的 `AgentRequest.getSessionId()` **一致**（若入口曾用 `requestId` 代替 `sessionId`，需先统一，否则累加会打到错误行或无效）。

4. **是否写 `message` 表**（可选）：
   - **最小方案**：只 `addLlmTokens`，不写 `message` 行——实现快，与「总结为内部步骤」一致。
   - **完整审计**：新增 `message_type`（如 `summary_llm`）+ `persistSummaryTokens(...)` 写一条 `ChatMessage` 及扩展明细表（若需要可研）；成本更高，适合强审计场景。

**与 `conversation` 的关系**：段末 `flushConversationLlmTokens` 会读取 `message_session` 累计值；只要步骤 3 在 **flush 之前**执行（当前 `handler.handle` 内 Summary 先于 `GenieController.finally` flush），**无需**再改 flush 逻辑。

---

## 5. 调用链自检清单

| 检查项 | 说明 |
|--------|------|
| `AgentContext.sessionId` | 与 `AgentRequest.sessionId` / `message_session.session_id` 一致 |
| `appId` | Summary 不落 `message` 时仍可只累加 session；若写 `message` 则需 `conversationId` |
| 异常路径 | `ask` 失败时无 `usage`，不应调用 `addLlmTokens` 或传 0 |
| 并发 | `addLlmTokens` 已为 SQL 原子增量，与 `persistFinal` 内累加方式一致 |

---

## 6. 测试建议

1. **单测 / 集成**：Mock `callOpenAI` 返回带 `usage` 的 JSON，断言 `askWithUsage` 三个 token 字段非空且与 JSON 一致。  
2. **端到端**：跑完含 Summary 的 PLAN_SOLVE 流程后，查 `message_session` 在总结前后 `total_tokens` 增加量与网关账单（或响应内 `usage`）一致。  
3. **回归**：确认未改 `ask` 行为的其它调用方（若有）仍只拿文本内容。

---

## 7. 工作量与优先级（建议）

| 优先级 | 项 |
|--------|-----|
| P0 | `ask` 非流式解析 `usage` + `SummaryAgent` 调 `addLlmTokens` |
| P1 | 抽出 `applyUsageNode` 复用 + `TaskSummaryResult` 填值 |
| P2 | 流式 `ask` / `callOpenAIStream` 的 `usage`（仅当产品要求 Summary 流式输出时） |
| P3 | 可选 `message` 审计行 + 前端展示「总结阶段用量」 |

---

## 8. 相关文件索引

| 文件 | 作用 |
|------|------|
| `src/main/java/com/jd/genie/agent/agent/SummaryAgent.java` | 总结入口，改为 `askWithUsage` 并累加 session |
| `src/main/java/com/jd/genie/agent/llm/LLM.java` | `ask` 非流式分支、`applyUsageNode`、可选 `callOpenAIStream` |
| `src/main/java/com/jd/genie/agent/dto/TaskSummaryResult.java` | 已有 token 字段，赋值即可 |
| `src/main/java/com/jd/genie/data/Service/MessageSessionService.java` | `addLlmTokens` |
| `src/main/java/com/jd/genie/service/impl/MessagePersistenceServiceImpl.java` | `flushConversationLlmTokens`（段末，无需改即可吃到 Summary 增量） |

---

## 9. 文档维护

- 实施完成后在本节记录：**PR 链接**、**是否采用最小方案（仅 session）或含 message 审计**。  
- 若网关响应格式变更，同步更新第 4.1 节「供应商差异」说明。
