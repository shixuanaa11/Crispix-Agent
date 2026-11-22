# Crispix Agent 优化执行方案

> 版本：2026-08-12（rev.3）  
> 状态：待评审  
> 原则：**效果不降级 > 工程优化 > 架构大换**  
> 配置哲学：**上线系统写死正确行为，yml 只保留运维参数与迁移开关，不为每项优化加 `_enabled`**

---

## 0. 目标与边界

### 0.1 要解决的问题

| 现象 | 根因（已确认） | 目标 |
|------|----------------|------|
| 发消息后 ~5s 才有首 token | 记忆 hydrate + ContextInjector + AutoRecall + HTTP 回环叠加 | P95 首事件 < 1.5s（不含 LLM TTFT） |
| 前端流式不稳定 | Handler messageType 映射 + reducer 不统一 | 同一 messageType 前后端一致 |
| 刷新/切页丢进度 | 仅 `isFinal=true` 入业务表；`tool_status` 不入库 | 回来能续看进行中任务 |
| 多轮对话误判 FINISHED | `initStatus` 按 conversation 有无 result 判断 | 按**最新 session** 判断 |
| legacy 双读路径 | checkpoint 迁移过渡期 | 观察后关闭 fallback |

### 0.2 明确不做（本轮）

- ❌ 去掉 HTTP 回环（`/web/api/...` → `127.0.0.1:8080/AutoAgent`）
- ❌ 全量 Event Envelope / 对齐 LangGraph Message 结构
- ❌ 改动 L1.5 TaskBoundaryJudge 热路径逻辑
- ❌ 改动 SummaryAgent 逻辑
- ❌ 前端 shadcn 混用（保持 antd + @ant-design/x）

### 0.3 设计原则

1. **记忆瘦身 = 写对逻辑，不是加开关**：无数据就不 IO、不 recall、不注入占位符——这是正确实现，不是可选优化
2. **消息三层不变**：`Message` → `AgentResponse` → `GptProcessResult/EventMessage`
3. **yml 只管「运维需要调的数」**：超时、条数上限、连接串、迁移期 fallback；**不为 dedupe / skip-empty / async persist 单独开 flag**
4. **回滚靠发版**，不靠把 yml 改回 false
5. **有内容必注入**：persona / recalled / session_context 有数据时行为与现网一致，用单测 snapshot 保效果

### 0.4 yml 里什么该留、什么不该加

| 保留（已有或迁移必需） | 本轮不加 |
|------------------------|----------|
| `recall_timeout_ms`、`max_messages`、`tool_summary_max_count` | `skip_recall_enabled`、`stable_cache_enabled` 等 |
| `legacy_fallback_enabled`（迁移期，完成后 **改默认 false 并删代码**） | `injection.optimization.*` 整段 |
| `memory.enabled` / `checkpoint_enabled`（子系统级，非逐项优化） | `agent.execution.mode`（暂缓项也不先做双模式配置） |
| pgvector url、embedding model | 每项优化的 warn 阈值配置 |

---

## 1. 阶段总览

```
Phase 0   可观测基线           3–5 天   无行为变更
Phase 1   记忆热路径瘦身       5–7 天   零效果损失
Phase 2   SSE 首包 + persist 异步  2–3 天   体感 + 热路径
Phase 2.5 SSE 异步化（断线续看） 5–7 天   ★ 用户回页续看执行态
Phase 3   消息协议增量修       3–5 天   前端 reducer
Phase 4   运维收尾             持续     legacy 下线
─────────────────────────────────────────────
暂缓      HTTP 进程内直调 / LangGraph 适配 / SSE 长连接 resume
```

**建议人力**：1 后端 + 1 前端（Phase 2.5 起前后端同发版）  
**总工期**：约 4–5 周（含断线续看联调）

---

## 2. Phase 0：可观测基线（3–5 天）

> 先量后改。所有后续优化用同一套指标验收。

### 2.1 任务清单

| # | 任务 | 改动点 | 验收 |
|---|------|--------|------|
| 0.1 | 回合耗时分解日志 | `ReactHandlerImpl` / `MemoryPipeline.hydrate` / `ContextInjector.build` | 每条请求输出 `[Perf] hydrate=Xms inject=Yms recall=Zms think=...` |
| 0.2 | legacy fallback 计数 | `StandardHistoryHydrator` | 日志 `[Memory][Checkpoint] strategy=legacy_fallback` 可 grep 统计 |
| 0.3 | 注入块字符数基线 | 已有 `[ContextInjector] 完成 ...Chars=` | 导出到 metrics 或结构化 log field |
| 0.4 | SSE 首事件耗时 | `GptProcessServiceImpl` → `MultiAgentServiceImpl` → 首个 `buildIncrResult` | `[Perf] sse.first_event_ms` |
| 0.5 | 压测脚本（可选） | `scripts/` 或 Postman collection | 10 轮同会话 / 10 轮新会话 P95 基线 |

### 2.2 基线采集表（填一次留档）

| 场景 | hydrate | inject | recall | HTTP 回环 | 首 SSE | LLM TTFT |
|------|---------|--------|--------|-----------|--------|----------|
| 新会话首轮 | | | | | | |
| 同会话第 5 轮 | | | | | | |
| 有 L1 记忆 workspace | | | | | | |
| 空 workspace | | | | | | |

---

## 3. Phase 1：记忆热路径瘦身（5–7 天）

> **红线**：persona / recalled / session_context **有内容时行为不变**。  
> **不新增 yml**：下列项全部直接改 Java，属于「本该如此」的实现修正。

### 3.1 任务清单（纯代码）

| # | 任务 | 文件 | 实现要点 | 性质 |
|---|------|------|----------|------|
| 1.1 | stable 块去重 | `ContextInjector.java` | `build()` 内只调一次 `buildStableBlock()`，persona/scene 共用 | **bugfix**（重复读） |
| 1.2 | 空 workspace 不 recall | `CoreMemoryPipeline.buildDynamicBlock` | store 无该 workspace 记录时直接返回 `""`，不调 AutoRecall | **正确短路** |
| 1.3 | 无 offload 文件不读 | `ContextInjector.loadOffloadSummariesTail` | 文件不存在则 return，不抛、不阻塞 | **正确短路** |
| 1.4 | 无 scene 不注入占位 | `ContextInjector.buildSceneContent` | `nav.isBlank()` → 返回 `""`，去掉「暂无主题场景」 | **减噪声**（对 LLM 无信息增益） |
| 1.5 | 请求内 stable 缓存 | `ContextInjector` 或 `CoreMemoryPipeline` | 同一 `build()` 调用链内复用 stable 字符串即可；**不必** Caffeine/TTL，除非 Phase 0 证明跨 think 重复读是瓶颈 | **按需** |
| 1.6 | 单测保效果 | `ContextInjectorCorePathTest` 等 | 有记忆 workspace snapshot；空 workspace 断言 recall 未调用 | **验收锚点** |

### 3.2 验收标准

- [ ] 空 workspace 首轮：inject 耗时明显下降（recall / 无意义 IO 不发生）
- [ ] 有记忆 workspace：注入文本与优化前 **字节级一致**（snapshot test）
- [ ] `buildStableBlock` 每轮 think 调用次数 = **1**
- [ ] **yml 零新增**（Phase 1 范围）

### 3.3 回滚

发版回滚（revert commit），不依赖配置开关。

---

## 4. Phase 2：SSE 与持久化异步（3–5 天）

### 4.1 任务清单

| # | 任务 | 文件 | 实现要点 |
|---|------|------|----------|
| 2.1 | Early typing 事件 | `GptProcessServiceImpl` 或 `MultiAgentServiceImpl` | SSE 建立后立即 push `{ messageType: "turn_started", status: RUNNING }` |
| 2.2 | persistFinal 异步化 | `BaseAgentResponseHandler` + 新 `MessagePersistenceExecutor` | `@Async` 或 bounded `ExecutorService`；SSE 线程只 enqueue |
| 2.3 | 持久化失败重试 | `MessagePersistenceServiceImpl` | 最多 2 次 + dead letter log |
| 2.4 | 保序 | `AgentRequest.requestId` | async persist 仍按 requestId 顺序写（单会话串行队列） |

### 4.2 Early typing 事件格式（建议）

```json
{
  "messageType": "turn_started",
  "isFinal": false,
  "resultMap": { "status": "thinking" }
}
```

前端：antd X reducer 显示 typing indicator，收到 `tool_thought` / `result` 后清除。

### 4.3 验收标准

- [ ] 用户发消息后 **< 200ms** 收到 `turn_started`（不含 Agent 执行）
- [ ] `persistFinal` 不再出现在 SSE 回调线程栈
- [ ] 最终消息入库成功率 ≥ 99.9%（与优化前一致）
- [ ] 并发 10 会话无消息乱序

---

## 5. Phase 2.5：SSE 异步化（断线续看）★

> **目标**：用户切走/刷新/关 tab 后 Agent **继续在后台跑**；回到页面能**重建 UI 并持续收到新进度**，而不是重开一轮 Agent。  
> **现状（已有）**：`SSEPrinter` 断线只 warn，Agent 不中断；`persistFinal` 与前端连接无关。  
> **缺口**：无 session 级 RUNNING 状态、无事件回放流、`tool_status` 不入库、`initStatus` 多轮误判。

### 5.0 架构（Poll + 事件日志，非 SSE 重连）

```
用户发消息
  → message_session.status = RUNNING, request_id = traceId
  → Agent 后台执行（与 SSE 连接解耦）
  → 每个 GptProcessResult append 到 agent_stream_event（seq 单调递增）
  → isFinal 事件仍走现有 message_* 业务表（不变）

用户回页面
  → GET /app/detail（修正 initStatus）
  → GET /stream/events?sessionId=&sinceSeq=0  全量回放
  → 若 status=RUNNING：每 2s poll sinceSeq=latestSeq
  → 禁止再次 POST queryAgentStreamIncr（会启动新 Agent 实例）
```

**不做**（本轮）：SSE `Last-Event-ID` 长连接 resume、WebSocket 双通道——复杂度高，Poll 足够覆盖「回来看进度」。

### 5.1 数据模型

#### message_session 扩展（DDL）

```sql
ALTER TABLE message_session
  ADD COLUMN request_id   VARCHAR(128) NULL COMMENT 'AgentRequest.requestId / traceId',
  ADD COLUMN run_status   VARCHAR(16)  NOT NULL DEFAULT 'RUNNING'
                          COMMENT 'RUNNING|COMPLETED|FAILED',
  ADD COLUMN completed_at DATETIME     NULL;
```

| run_status | 写入时机 |
|------------|----------|
| `RUNNING` | `GptProcessServiceImpl.createAndSaveMessageSession` |
| `COMPLETED` | `ReactHandlerImpl` / `PlanSolveHandlerImpl` finally（正常结束） |
| `FAILED` | Handler catch / `AutoAgent` 异常 |

#### agent_stream_event 新表（append-only 回放日志）

```sql
CREATE TABLE agent_stream_event (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id   VARCHAR(64)  NOT NULL,
  request_id   VARCHAR(128) NOT NULL,
  seq          INT          NOT NULL,
  payload_json MEDIUMTEXT   NOT NULL COMMENT 'GptProcessResult JSON',
  created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_session_seq (session_id, seq),
  KEY idx_request (request_id)
);
```

- **每条** `buildIncrResult` 产出后异步 append（与 Phase 2 persist 异步共用线程池）
- 含 `tool_status`、`tool_thought` 中间态——解决刷新丢 running 卡片
- 任务结束后保留 **7 天**（定时清理 job，硬编码即可，不必 yml）

### 5.2 后端任务

| # | 任务 | 文件 | 要点 |
|---|------|------|------|
| 2.5.1 | DDL + Entity | `sql/`, `AgentStreamEvent`, `MessageSession` | 上线前执行 migration |
| 2.5.2 | 写 RUNNING | `GptProcessServiceImpl` | 创建 session 时写 `request_id` + `run_status=RUNNING` |
| 2.5.3 | 写 COMPLETED/FAILED | `ReactHandlerImpl`, `PlanSolveHandlerImpl`, `GenieController.AutoAgent` | finally 块更新 session |
| 2.5.4 | 事件 append | `StreamEventWriter`（新）+ `BaseAgentResponseHandler` | 每包 `GptProcessResult` + seq 入库 |
| 2.5.5 | seq 生成 | `MultiAgentServiceImpl` 或 `EventResult` | 每 request 从 1 递增，写入 `resultMap.seq` |
| 2.5.6 | Poll API | `GenieController` 或 `AppController` | 见 5.3 |
| 2.5.7 | 修正 initStatus | `AppDetailServiceImpl.resolveInitStatus` | 看**最新** `message_session.run_status`，非 conversation 级 result 计数 |
| 2.5.8 | segmentStatus | `AppDetailVo.MessageSegments` | 每段 `{ sessionId, runStatus, latestSeq }` |

### 5.3 API 契约

#### `GET /web/api/v1/gpt/stream/events`

| 参数 | 说明 |
|------|------|
| `sessionId` | 必填，前端 UUID |
| `sinceSeq` | 可选，默认 0；返回 `seq > sinceSeq` 的事件 |

**响应**：

```json
{
  "sessionId": "uuid",
  "runStatus": "RUNNING",
  "latestSeq": 42,
  "events": [
    { "seq": 1, "payload": { /* GptProcessResult */ } },
    { "seq": 2, "payload": { /* ... */ } }
  ]
}
```

- `runStatus=COMPLETED` 且 `events` 为空增量 → 前端停止 poll
- 与现有 `GptProcessResult` **完全一致**，前端 reducer **复用** SSE 处理逻辑

#### `GET /app/detail` 增强

- `initStatus`：`最新 session.run_status === RUNNING` → `RUNNING`
- 每个 message segment 增加 `runStatus`、`latestSeq`（供前端决定要不要 poll）

### 5.4 前端（antd X）

| # | 任务 | 说明 |
|---|------|------|
| F1 | 进页重建 | `sinceSeq=0` 拉 events，按 seq 顺序喂给现有 reducer |
| F2 | RUNNING poll | `setInterval(2000)` 调 `/stream/events?sinceSeq=latestSeq` |
| F3 | 禁止重开 SSE | `runStatus=RUNNING` 时**不**调 `queryAgentStreamIncr` |
| F4 | 发新消息 | 仅 `runStatus!=RUNNING` 时允许 POST 新 query |
| F5 | UI 态 | RUNNING 显示「任务执行中…」+ 已回放内容 + 增量 poll |

### 5.5 与 Phase 3 的关系

- **seq** 在 Phase 2.5 实现（Poll 依赖），Phase 3 只做 messageType 映射修正
- **tool_status 不入业务表** 保持不变；回放走 `agent_stream_event`，最终产物仍走 `message_*`

### 5.6 验收标准

- [ ] 切 tab 30s 后回来：UI 显示已发生步骤 + 继续更新至 result
- [ ] 刷新页面：同上，不启动第二个 Agent（日志里 requestId 唯一）
- [ ] 多轮对话：第二轮 RUNNING 时 `initStatus=RUNNING`（不误判 FINISHED）
- [ ] `tool_status(running)` 回放后仍显示 loading 卡片，success 后正常关闭
- [ ] 任务完成后 poll 自动停止，`run_status=COMPLETED`

### 5.7 边界情况

| 场景 | 行为 |
|------|------|
| Agent 已跑完、用户才回来 | 一次 poll 拿全量 events + `COMPLETED`，无需 interval |
| 服务重启 mid-run | session 仍 RUNNING 但无 live Agent → **超时 job** 30min 标 FAILED（硬编码） |
| 同 session 重复 POST query | 若 RUNNING → 接口 **409** 拒绝，提示「任务进行中」 |
| 7 天后查历史 | events 表已清理，靠 `message_*` 业务表回放（无 tool_status 中间态） |

---

## 6. Phase 3：消息协议增量修（3–5 天，需前端配合）

> **不换 AgentResponse 结构**，只做字段增强与映射修正。

### 6.1 后端

| # | 任务 | 文件 | 说明 |
|---|------|------|------|
| 3.1 | ~~全局 seq~~ | — | **已在 Phase 2.5 实现** |
| 3.2 | 保留原始 messageType | `BaseAgentResponseHandler` default 分支 | `tool_thought` 等不再强制映射为 `task`；新增 `resultMap.originalMessageType` |
| 3.3 | transient 语义文档化 | `crispix_tool/FunctionCall工具状态展示方案.md` | 明确 `isFinal=false` ≡ Vercel transient part |
| 3.4 | Handler 单测 | `BaseAgentResponseHandlerTest`（新建） | plan/task/tool_thought/tool_status 映射快照 |

### 6.2 前端（antd X）

| # | 任务 | 说明 |
|---|------|------|
| 3.5 | 统一 reducer | 只读 `resultMap.eventData`，按 `originalMessageType ?? messageType` 分发 |
| 3.6 | tool_status 组件 | `isFinal=false` 更新同 callId 卡片，不入历史 |
| 3.7 | seq 断线续看 | — | **已在 Phase 2.5 Poll 实现** |

### 6.3 验收标准

- [ ] `tool_thought` 流式展示不再误进 task 列表
- [ ] 同一 callId 的 tool_status 增量更新正常
- [ ] seq 单调，乱序包可被前端丢弃

---

## 7. Phase 4：运维收尾（持续）

### 7.1 legacy fallback 下线

这是**迁移期**唯一合理的配置项（不是优化开关）：存量会话回填完成后应 **改默认值为 false，并删除 LegacySessionHydrator 相关代码**，而不是长期留在 yml 里让人手调。

**前置条件**（连续观察 7 天）：

```bash
grep "\[Memory\]\[Checkpoint\].*legacy_fallback" logs/*.log | wc -l
# 命中应为 0 或仅剩可解释的极少数存量
```

**操作顺序**：

1. 改 `GenieConfig` 默认 `legacy_fallback_enabled=false`
2. 跑回归：新会话 + 老会话各 10 轮 checkpoint hydrate 正常
3. **删代码**：`LegacySessionHydrator`、产品表 fallback 读路径、yml 中该键

### 7.2 监控看板（建议项）

| 指标 | 告警阈值 |
|------|----------|
| inject P95 | > 3s |
| recall timeout 率 | > 5% |
| legacy_fallback 命中 | > 0（关闭 flag 后） |
| persistFinal 失败 | > 0.1% |
| sse.first_event_ms P95 | > 2s |
| stream_event append 失败 | > 0.1% |
| RUNNING 超时未 COMPLETED | > 30min |

---

## 8. 暂缓项（记录但不排期）

### 8.1 HTTP 回环 → 进程内直调

**触发条件**：Phase 0–2 完成后，HTTP 回环仍占 P95 > 100ms，且确定短期不拆 Agent 独立部署。

**方案**（不新增 `mode` 配置）：

- 抽 `AgentExecutionService`（从 `GenieController.AutoAgent`）
- `MultiAgentServiceImpl` 直调 + 保留 `AgentResponseHandler`
- 需要远程 Agent 时再单独加 URL 配置，不做 local/http 双模式开关

### 8.2 LangGraph 适配层

**触发条件**：Python LangGraph 接管编排。

**方案**：`astream_events` → 映射现有 `AgentResponse` 字段（参考 Vercel `@ai-sdk/langchain`），前端协议不变。

### 8.3 SSE 长连接 Resume

Poll 满足「回页续看」后，若仍要 live 级延迟，可再加 `GET /stream/resume` 读同一 `agent_stream_event` tail + SSE push。**依赖 Phase 2.5 事件表，不另起炉灶。**

---

## 9. 风险与缓解

| 风险 | 概率 | 缓解 |
|------|------|------|
| skip recall 误伤有记忆用户 | 低 | workspace 空检测必须查 store 而非仅 turnIndex |
| async persist 丢消息 | 中 | 单会话串行队列 + 重试 + 失败告警 |
| 前端 reducer 改动回归 | 中 | Phase 3 前后端同发版、同回归用例 |
| 用户回页重复 POST 启动双 Agent | 中 | RUNNING 时 query 接口 409 |
| agent_stream_event 体积 | 中 | 7 天清理 + MEDIUMTEXT 单条上限（现有 GptProcessResult 大小可接受） |
| 服务重启 RUNNING 悬挂 | 低 | 30min 超时标 FAILED |

---

## 10. 排期建议（甘特）

| 周 | 后端 | 前端 |
|----|------|------|
| W1 | Phase 0 + Phase 1 | — |
| W2 | Phase 2 + Phase 2.5 DDL/Writer | — |
| W3 | Phase 2.5 API + initStatus | Poll + 进页重建 |
| W4 | Phase 3 + 联调 | reducer + 409 防重 |
| W5 | Phase 4 + bugfix | 回归 |

---

## 11. Definition of Done（整项完成）

- [ ] Phase 0 基线表格已填，有 before/after 对比
- [ ] Phase 1 无新增 yml，有记忆场景 snapshot test 通过
- [ ] Phase 2 首事件 < 200ms，persist 异步无回归
- [ ] Phase 2.5 切页/刷新后续看执行态，无双 Agent
- [ ] Phase 2.5 initStatus 多轮正确
- [ ] Phase 3 前后端同版本上线，tool 流展示稳定
- [ ] Phase 4 legacy fallback **代码已删除**（非长期 false 开关）
- [ ] `docs/plans/agent-optimization-execution-plan.md` 状态更新为 **已完成**

---

## 附录 A：关键代码路径

### A.1 实时 SSE（在线）

```
Frontend POST queryAgentStreamIncr
  → GptProcessServiceImpl（message_session.run_status=RUNNING）
  → MultiAgentServiceImpl → /AutoAgent
  → SSEPrinter → BaseAgentResponseHandler
      ├→ StreamEventWriter.append（agent_stream_event，异步）
      ├→ persistFinal（message_*，异步）
      └→ sseEmitter.send（在线客户端）
  → finally: run_status=COMPLETED
```

### A.2 断线续看（Poll）

```
Frontend 进页
  → GET /app/detail（initStatus + segment.runStatus）
  → GET /stream/events?sessionId=&sinceSeq=0
  → reducer 回放 GptProcessResult 列表
  → if RUNNING: poll every 2s sinceSeq=latestSeq
  → if COMPLETED: stop poll
```

**禁止**：RUNNING 时再次 POST queryAgentStreamIncr

## 附录 B：配置速查（仅运维/迁移相关）

| 配置键 | 用途 | Phase 1 是否动 |
|--------|------|----------------|
| `core.recall_timeout_ms` | AutoRecall 超时保护 | 不动 |
| `injection.tool_summary_max_count` | 工具摘要条数上限 | 不动 |
| `short_term.max_messages` | checkpoint 条数上限 | 不动 |
| `short_term.legacy_fallback_enabled` | **迁移期** fallback | Phase 4 删代码，非长期开关 |
| `memory.enabled` / `checkpoint_enabled` | 子系统总开关 | 不动 |

**Phase 1 不新增任何 yml 键。**
