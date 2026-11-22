# Crispix Agent 上下文系统设计文档

> 文档版本：v1.1  
> 更新时间：2026-07-12  
> 范围：上下文记忆系统（Context Memory）+ 上下文窗口计量系统（Context Window Meter）

---

## 一、概述

Crispix Agent 的上下文能力由**两个独立但协作**的子系统构成：

| 子系统 | 核心服务（接口 → 实现） | 职责 |
|--------|----------|------|
| **上下文记忆系统** | `ConversationContextMemoryService` → `ConversationContextMemoryServiceImpl` | 跨 session 保存历史对话、决策、产出，供下一轮 Agent 恢复上下文 |
| **历史注入** | `AgentSessionMemoryService` → `AgentSessionMemoryServiceImpl` | 会话启动时将历史灌入 Agent Memory（context memory 优先，legacy 降级） |
| **上下文窗口计量系统** | `ContextWindowMeter` → `ContextWindowMeterImpl` | 在每轮 think() 后精准测量 context window 六组件分层占比，实时推送前端 |

> 自 2026-07-12 起，上述 Service 均为**接口 + Impl** 结构；接口层含完整 JavaDoc，详见 `memory-refactor-change-plan.md` §11。

两者**不是同一套 ratio**，分工明确：

```
记忆系统 ratio  →  内部压缩决策（全量/部分/强制压缩），永不对外暴露
窗口计量 ratio  →  用户可视化（SSE 推送 + DB 落库），六组件分层展示
```

---

## 二、上下文记忆系统

### 2.1 数据模型

```
conversation_context_memory（DB 真源）
├─ conversationId        对应 conversation 表主键
├─ memoryJson            序列化的 ContextMemory JSON（LONGTEXT）
├─ version               乐观锁版本号
├─ compressionCount      累计压缩次数（冗余监控）
└─ totalTurns            累计对话轮数（冗余监控）
```

`memoryJson` 反序列化后为 `ContextMemory` 对象：

```
ContextMemory
├─ summary              压缩摘要（旧轮次压缩产物）
│   ├─ userIntent       用户核心意图
│   ├─ decisions        已达成关键决策
│   ├─ artifacts        重要产出物（fileId / URL）
│   └─ pending          待处理事项
├─ userPreferences      用户长期偏好（语言、风格、格式）
├─ firstTurnPreamble    首轮原始请求（永不压缩，保护初始约束）
├─ recentTurns[]        最近 N 轮完整对话（滑动窗口）
│   ├─ userMessage
│   ├─ assistantSummary
│   ├─ userUploadedImages[]
│   ├─ producedImages[]
│   └─ turnTokens
├─ artifacts[]          本会话产出文件索引
└─ tokenStats           token 估算快照（供压缩决策用）
    ├─ summaryTokens
    ├─ preferencesTokens
    ├─ recentTurnsTokens
    ├─ estimatedSystemTokens
    └─ estimatedToolsTokens
```

### 2.2 缓存架构

```
读取路径：
  L1 Redis（TTL=3600s）── 命中 ──► 返回
          │
          └── 未命中 ──► L2 MySQL conversation_context_memory
                              │
                              └──► 回填 Redis

写入路径：
  MySQL 乐观锁 CAS（version 校验）──► 成功后同步刷新 Redis
  最大重试 3 次（contextMemoryCasMaxRetry）
```

### 2.3 写入链路（appendTurn）

每轮对话结束后，`PlanSolveHandlerImpl` / `ReactHandlerImpl` 异步调用 `appendTurn`：

```
appendTurn(conversationId, userQuery, assistantText, uploadFiles, productFiles)
    │
    ├─ 从 Redis/DB 加载 ContextMemory
    ├─ 提取产出物（productFiles → artifacts + Turn.producedImages）
    ├─ 提取上传图片（uploadFiles → Turn.userUploadedImages）
    ├─ [滑动窗口超限] 压缩最旧轮次进 summary（单轮压缩，LLM 调用）
    ├─ [可选] 提取 userPreferences（规则 + LLM）
    ├─ 重新计算 tokenStats
    └─ 乐观锁 CAS 写入 DB + 刷新 Redis
```

**滑动窗口配置**（`GenieConfig`）：

| 参数 | 默认值 | 含义 |
|------|--------|------|
| `contextMemoryMaxRecentTurns` | 10 | 保留的最大最近轮数 |
| `contextMemoryProtectFirstTurns` | 1 | 首轮不参与压缩 |
| `contextMemoryImageTokenEstimate` | 800 | 每张图片估算 token |

### 2.4 注入链路（injectContextMemory）

每次请求开始时，`AgentSessionMemoryService.hydrateMemoryFromPriorSessions` 调用 `injectContextMemory`：

```
injectContextMemory(agent, ctx)
    │
    ├─ 计算 ratio_A（内部决策用，不对外）
    │    numerator = summaryTokens + preferencesTokens
    │                + recentTurnsTokens（ContextMemory 估算值）
    │                + sysTokens（当前 systemPrompt，仅模板，无 files/skill）
    │                + toolSchemaTokens
    │    ratio_A = numerator / (maxInputTokens × 0.65)
    │
    ├─ 按三档策略决定注入范围
    │    ratio_A < 0.30  → full：注入全部 recentTurns
    │    ratio_A < 0.60  → partial：注入最近 3 轮
    │    ratio_A ≥ 0.60  → forced：触发压缩，保留 keepTail(2) 轮
    │
    ├─ [forced 且同步] 调用 forceCompressMemory → saveMemory
    ├─ [forced 且异步] asyncForceCompress（后台执行，下轮生效）
    │
    ├─ buildSystemPromptMemoryBlock(ctxToUse)
    │    → agent.setContextMemoryBlock(memBlock)  ← 缓存，不直接拼入 systemPrompt
    │
    └─ recentTurns → agent.memory.messages（真实 user/assistant 消息对）
```

> ⚠️ **ratio_A 是纯内部变量**，只用于决策压缩策略，不落库、不发 SSE，用户不可见。

### 2.5 Observation Masking（辅助减负）

在 message history 注入前，`ObservationMaskingService` 对旧的冗长工具输出做折叠：

```
规则：
  永不 mask → 最近 6 条消息（活跃推理链）
            → 含 error/exception/失败 等调试关键词时跳过
  mask 条件 → 消息超过 2000 字符
            → 折叠为 [工具输出已折叠 | 关键: {前200字} | 完整内容见历史记录]
```

---

## 三、上下文窗口计量系统

### 3.1 触发时机

每个 Agent 的 `think()` 方法在 **system prompt 完全重建后**调用 `reportContextWindow`：

```
think()
  ├─ setSystemPrompt(模板)
  ├─ 替换 {{files}} 占位符
  ├─ 追加 skillsPrompt
  ├─ appendContextMemoryBlock()  ← memBlock 在这里才进入 systemPrompt
  └─ reportContextWindow(filesStr, skillsText)  ← 此刻计量，包含所有组件
```

### 3.2 六组件计量公式

```
输入：
  agent.getSystemPrompt()    完整 system prompt（模板+files+skill+memoryBlock）
  agent.getContextMemoryBlock()  记忆块文本
  filesText                  <session_files> 注入文本
  skillsText                 skills catalog 注入文本
  agent.getAvailableTools()  工具集合（schema 估算）
  agent.getMemory().getMessages()  实际 LLM message history

计算：
  sysTotal     = countText(完整 systemPrompt)
  filesTokens  = countText(filesText)
  skillTokens  = countText(skillsText)
  memoryTokens = countText(memoryBlock)
  systemBase   = sysTotal - files - skill - memory   （角色指令 + 工具文本描述）
  toolSchema   = estimateToolsTokens(tools)           （工具 JSON schema 序列化）
  history      = countMessages(messages)              （实际 message history）

  total        = sysTotal + toolSchema + history
  ratio_B      = total / (maxInputTokens × 0.65)
  usagePercent = min(ratio_B × 100, 100.0)
```

**六组件（展示顺序）**：

| 组件 name | 展示名 | 含义 |
|-----------|--------|------|
| `systemBase` | 系统提示 | 角色设定 + 工具文本描述（去除 files/skill/memory 后的余量） |
| `tools` | 工具定义 | 工具 JSON schema（独立于 system prompt，askTool 额外传递） |
| `files` | 文件清单 | `<session_files>` 文件 manifest 块 |
| `skill` | 技能 | skills catalog 注入文本（SKILL.md 描述列表） |
| `memory` | 上下文记忆 | 跨 session 记忆块（summary + preferences） |
| `history` | 对话历史 | 实际注入的 user/assistant message 列表 |

### 3.3 输出链路

```
ContextWindowMeter.measureAndReport()
    │
    ├─ ① SSE 推送（每次 think() 都发，前端实时刷新）
    │    messageType = "context_usage"
    │    payload = ContextBreakdown（含 components 六分量）
    │
    └─ ② 节流落库（变化 ≥ 0.5% 才写入）
         → conversation_context_metric（时序表，追加 INSERT）
```

### 3.4 数据库表

```
conversation_context_metric
├─ id                    自增主键
├─ conversation_id       关联 conversation 表
├─ request_id            一次 SSE 请求 ID
├─ session_id            消息段 ID（待修：应对齐 message_session.session_id）
├─ agent_name            计量阶段（planning/executor/react）
├─ step                  think() 步序号
├─ max_input_tokens      模型标称最大 token
├─ effective_max_tokens  有效上限（× 0.65）
├─ total_tokens          窗口总占用
├─ ratio                 总占用 / 有效上限
├─ usage_percent         占用百分比（0-100）
├─ system_base_tokens    系统提示 token
├─ tool_tokens           工具 schema token
├─ files_tokens          文件清单 token
├─ skill_tokens          技能注入 token
├─ memory_tokens         上下文记忆块 token
├─ history_tokens        对话历史 token
└─ breakdown_json        ContextBreakdown 完整 JSON 快照
```

---

## 四、两套 Ratio 对比

### 4.1 并排对比

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                         ratio_A（injectContextMemory）                       │
├─────────────────────────────────────────────────────────────────────────────┤
│ 计算时机  │ injectContextMemory()，think() 之前                               │
│ system   │ 只有模板（无 files / skill / memoryBlock，它们还没追加）              │
│ history  │ ContextMemory.tokenStats.recentTurnsTokens（存档估算值）             │
│ 分层     │ 无，只有一个总数                                                     │
│ 用途     │ 决定注入策略：全量 / 部分 / 触发压缩                                   │
│ 对外     │ 不发 SSE，不落库，不展示给用户                                         │
│ 精确度   │ 偏低、偏早（宁可提早压缩，不能溢出）                                    │
└─────────────────────────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────────────────────────┐
│                         ratio_B（ContextWindowMeter）                        │
├─────────────────────────────────────────────────────────────────────────────┤
│ 计算时机  │ reportContextWindow()，think() 最后一步                             │
│ system   │ 完整 systemPrompt（含 files + skill + memoryBlock，全部已追加）       │
│ history  │ agent.memory.getMessages()（实际注入 LLM 的 Message 对象）            │
│ 分层     │ 六组件（systemBase/tools/files/skill/memory/history）               │
│ 用途     │ 用户可视化：进度条、分层占比、历史回显                                  │
│ 对外     │ SSE 实时推送 + conversation_context_metric 落库                      │
│ 精确度   │ 精准（计量实际注入 LLM 的全部内容）                                    │
└─────────────────────────────────────────────────────────────────────────────┘
```

### 4.2 数值差异示例

假设一个会话进行到第 5 轮，触发了部分注入（partial 策略）：

```
时刻 T：injectContextMemory 执行

  ratio_A 分子：
    summaryTokens        = 800    （压缩摘要）
    preferencesTokens    = 50     （用户偏好）
    recentTurnsTokens    = 3000   （最近 3 轮估算，来自 tokenStats）
    sysTokens            = 2000   （只有模板，无 files/skill/memory）
    toolSchemaTokens     = 1500
    ─────────────────────────────
    numerator_A          = 7350
    ratio_A              = 7350 / (128000 × 0.65) ≈ 0.088  → full 策略

时刻 T+δ（同一 think()）：reportContextWindow 执行

  ratio_B 分子：
    sysTotal（含files+skill+memory）= 2000+500+300+850 = 3650
    toolSchemaTokens                = 1500
    historyTokens（实际 messages）   = 3200   （比 tokenStats 估算略高）
    ─────────────────────────────
    total_B                         = 8350
    ratio_B                         = 8350 / 83200 ≈ 0.100  → 展示 10.0%

  六组件：
    systemBase  2000  (23.9%)
    tools       1500  (17.9%)
    files        500  (6.0%)
    skill        300  (3.6%)
    memory       850  (10.2%)
    history     3200  (38.3%)
```

ratio_A 偏低（0.088），ratio_B 更真实（0.100）。这是设计意图：**宁可让压缩策略偏保守，也不让用户看到不准确的数字**。

---

## 五、完整执行时序

```
用户发起一次请求
│
├─ GptProcessServiceImpl
│   ├─ 加载 conversation（获取 initialSkill / initialToolIds）
│   ├─ 创建 MessageSession（写 message_session.skill）
│   └─ 发起 SSE 连接 → MultiAgentServiceImpl → AgentRequest（含 skillIds）
│
├─ GenieController
│   └─ 构建 AgentContext（conversationId / skillIds / ...）
│
├─ AgentHandlerService（PlanSolve 或 React）
│   └─ hydrateMemoryFromPriorSessions()
│         └─ contextMemoryService.injectContextMemory()
│               ├─ 算 ratio_A（内部）
│               ├─ 注入策略分档
│               ├─ agent.setContextMemoryBlock(memBlock)
│               └─ agent.memory.messages ← 历史消息对
│
├─ Agent.run() 循环（多 think-act step）
│   └─ think()
│         ├─ setSystemPrompt(模板)
│         ├─ 注入 files（{{files}} 替换）
│         ├─ 注入 skillsPrompt（SkillSnapshotService）
│         ├─ appendContextMemoryBlock()
│         │
│         └─ reportContextWindow(filesStr, skillsText)
│               ├─ 计算 ratio_B + 六组件
│               ├─ SSE "context_usage" → 前端实时
│               └─ [节流 ≥0.5%] INSERT conversation_context_metric
│
└─ 请求结束
      └─ appendTurn()（异步）
            ├─ 写入本轮对话到 ContextMemory
            ├─ [超出滑动窗口] 压缩旧轮次
            └─ 乐观锁 CAS 写 DB + 刷新 Redis
```

---

## 六、压缩机制详解

### 6.1 触发条件

| ratio_A 范围 | 策略 | 历史注入量 |
|---|---|---|
| < 0.30 | **full** | 全部 recentTurns |
| 0.30 ~ 0.60 | **partial** | 最近 3 轮 |
| ≥ 0.60 | **forced** | 压缩后保留 keepTail(2) 轮 |

### 6.2 强制压缩的两种模式

```
同步模式（force_compress_async=false）
  本轮 ──► forceCompressMemory() ──► 压缩后的 summary 进 memBlock
         ──► 保留 keepTail 轮注入 messages
         → 本轮 ratio_B 计量到的是压缩后的实际值（较小）

异步模式（force_compress_async=true，默认）
  本轮 ──► 先用旧 summary 注入（不压缩）
         ──► asyncForceCompress() 后台执行
         → 本轮 ratio_B 计量到的是未压缩值（偏大）
  下轮 ──► 加载到压缩后的 ContextMemory，ratio_B 下降
```

### 6.3 压缩后 ratio_B 的表现

**压缩前后对比**（前端可见）：

```
轮次 4（触发强制压缩，异步模式）：
  ratio_B = 0.62  → 进度条 62%（当轮实际注入值，未压缩）

轮次 5（下轮，压缩已生效）：
  ratio_B = 0.38  → 进度条 38%（压缩后摘要代替历史，history 组件大幅下降）
```

这个下降是正常现象，说明压缩生效，前端可以据此展示"记忆已优化"。

---

## 七、数据库表关系

```
conversation（会话主表）
├─ conversation_id  PK
├─ initial_skill    用户创建时选择的 skill（JSON 数组）
└─ initial_tool_ids 用户创建时选择的工具（JSON 数组）
│
├─── message_session（每轮用户消息段）
│     ├─ session_id     PK
│     ├─ conversation_id
│     └─ skill          本条消息选择的 skill（JSON 数组）
│
├─── conversation_context_memory（记忆层，唯一一行）
│     ├─ conversation_id  UNIQUE
│     ├─ memory_json      ContextMemory 完整 JSON
│     └─ version          乐观锁
│
└─── conversation_context_metric（窗口计量时序，多行）
      ├─ conversation_id
      ├─ session_id       （待与 message_session 对齐）
      ├─ agent_name + step
      ├─ usage_percent
      ├─ six_component_tokens（六列）
      └─ breakdown_json
```

---

## 八、当前已知问题与待改项

| # | 问题 | 影响 | 建议改法 |
|---|------|------|----------|
| P0 | `GenieController` 中 `AgentContext.sessionId = request.getRequestId()`（traceId），而非前端的 sessionId | `conversation_context_metric.session_id` 无法关联 `message_session`，历史 API 按 session 聚合失效 | 改为 `request.getSessionId()` |
| P1 | `ConversationContextMemoryService.injectContextMemory` 末尾仍调用 `updateContextUsagePercent`，与 Meter 双写 | 数值不一致（ratio_A 偏低）；读历史时 conversation 表字段语义不清 | 删掉该调用；percent 统一由 Meter 维护 |
| P2 | `conversation_context_metric` 无 `session_id` 唯一约束，每次 think() 都 INSERT | 查询历史需 `GROUP BY + MAX(id)`，且每段 session 可能有多行 | 加 `uk_session(session_id)` + 改为 UPSERT（ON DUPLICATE KEY UPDATE） |
| P3 | `AppDetailVo` / `AppDetailServiceImpl` 未查 metric 表 | 用户查看历史时看不到上下文窗口数据 | `MessageSegments` 增加 `contextUsage` 字段，按 sessionId JOIN metric 表 |
| P4 | `MultiAgentServiceImpl.buildAgentRequest` 未透传 `skillIds` | 前端选的 skill 不进 AgentContext，投影注入无效 | `request.setSkillIds(req.getSkillIds())` |
