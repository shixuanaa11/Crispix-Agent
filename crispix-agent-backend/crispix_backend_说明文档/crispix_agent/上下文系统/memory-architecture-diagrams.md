# Crispix-Agent 记忆系统 · 架构图与流程图全集

> 版本：2026-07-23  
> 配套：[memory-architecture-implementation-v5.md](./memory-architecture-implementation-v5.md) · [memory-refactor-change-plan.md](./memory-refactor-change-plan.md)  
> 本文以**当前已实现代码**为准，聚焦 v4 滑动窗口 + v5 MemoryPipeline **双路径正交**架构。

---

## 目录

| # | 图名 | 类型 |
|---|------|------|
| [图 1](#图-1系统容器全景图) | 系统容器全景图 | 架构 |
| [图 2](#图-2存储分层与数据归属) | 存储分层与数据归属 | 架构 |
| [图 3](#图-3记忆金字塔-l0l4-与注入映射) | 记忆金字塔 L0–L4 与注入映射 | 架构 |
| [图 4](#图-4完整请求生命周期-sse--响应) | 完整请求生命周期 | 流程 |
| [图 5](#图-5双路径正交总览读写分离) | 双路径正交总览 | 架构 |
| [图 6](#图-6v4-读路径-hydrate--injectcontextmemory) | v4 读路径详图 | 流程 |
| [图 7](#图-7v4-ratio-三档注入决策树) | v4 ratio 三档注入决策 | 流程 |
| [图 8](#图-8v4-写路径-appendturn--滑动窗口) | v4 写路径详图 | 流程 |
| [图 9](#图-9v5-memorypipeline-组件图) | v5 MemoryPipeline 组件图 | 架构 |
| [图 10](#图-10v5-读路径-contextinjector-内部) | v5 读路径 ContextInjector | 流程 |
| [图 11](#图-11v5-写路径-memorywriter--offload) | v5 写路径 MemoryWriter | 流程 |
| [图 12](#图-12layerextractionpipeline-l1l2l3-触发链) | L1→L2→L3 抽取触发链 | 流程 |
| [图 13](#图-13llm-上下文最终拼装详细版) | LLM 上下文最终拼装 | 架构 |
| [图 14](#图-14react-模式完整时序图) | React 模式完整时序 | 时序 |
| [图 15](#图-15plan-模式完整时序图) | Plan 模式完整时序 | 时序 |
| [图 16](#图-16配置开关组合行为矩阵) | 配置开关组合 | 参考 |

---

## 图 1：系统容器全景图

从 HTTP/SSE 入口到 LLM 调用的**容器级**视图。

```mermaid
flowchart TB
  subgraph CLIENT["客户端"]
    FE["Web / API Client"]
  end

  subgraph API["API 层"]
    GC["GenieController<br/>SSE 入口 / 工具注册"]
    GPF["GptProcessServiceImpl<br/>AuthInterceptor → userId"]
  end

  subgraph HANDLER["Handler 层（按 agentType 路由）"]
    RH["ReactHandlerImpl<br/>ReAct 单 Agent"]
    PH["PlanSolveHandlerImpl<br/>Plan → Executor 多 Agent"]
  end

  subgraph AGENT["Agent 层"]
    RA["ReactImplAgent"]
    PA["PlanningAgent"]
    EA["ExecutorAgent"]
    SA["SummaryAgent"]
  end

  subgraph MEMORY_V4["v4 · 消息对记忆"]
    ASM["AgentSessionMemoryService"]
    CCM["ConversationContextMemoryService<br/>load / inject / appendTurn"]
  end

  subgraph MEMORY_V5["v5 · 结构化记忆"]
    MPF["MemoryPipelineFactory"]
    MP["MemoryPipeline<br/>reader / writer / flush / close"]
    CI["ContextInjector"]
    LEP["LayerExtractionPipeline"]
  end

  subgraph STORAGE["存储层"]
    MYSQL[("MySQL<br/>context_memory · fact_card · scene · user_persona")]
    REDIS[("Redis<br/>ctx_memory:{conversationId}")]
    SB["E2B Sandbox<br/>events · canvas · offload · scenes MD"]
  end

  subgraph LLM_LAYER["LLM 层"]
    LLM["LLM.ask / askTool<br/>TokenCounter · ContextWindowMeter"]
  end

  FE -->|SSE| GC
  GC --> GPF
  GC --> RH & PH
  RH --> RA & SA
  PH --> PA & EA & SA

  RH & PH --> ASM
  ASM --> CCM
  CCM --> MYSQL & REDIS

  RH & PH --> MPF --> MP
  MP --> CI & LEP
  CI --> MYSQL & SB
  LEP --> MYSQL

  RA & EA --> MP
  RA & EA & PA --> LLM

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class ASM,CCM v4;
  class MPF,MP,CI,LEP v5;
```

---

## 图 2：存储分层与数据归属

**什么数据存哪里、谁读写**。

```mermaid
flowchart TB
  subgraph MYSQL["MySQL · 主存储"]
    direction TB
    T1["conversation_context_memory<br/>━━━━━━━━━━━━━━━━<br/>memory_json 序列化 ContextMemory<br/>· recentTurns[] 滑动窗口<br/>· summary 压缩摘要<br/>· userPreferences · artifacts"]
    T2["fact_card<br/>━━━━━━━━━━━━━━━━<br/>L1 硬事实 / 约束 / 规格<br/>pinned · type · fact_key/value"]
    T3["scene<br/>━━━━━━━━━━━━━━━━<br/>L2 场景索引<br/>scene_name · summary · heat"]
    T4["user_persona<br/>━━━━━━━━━━━━━━━━<br/>L3 用户画像<br/>persona_text · custom_rules"]
  end

  subgraph REDIS["Redis · 热缓存"]
    R1["ctx_memory:{conversationId}<br/>ContextMemory JSON<br/>TTL = 3600s"]
  end

  subgraph SANDBOX["E2B Sandbox · 执行层文件"]
    S1["events.jsonl<br/>artifact / tool 事件流"]
    S2["canvas.mmd<br/>任务状态 Mermaid"]
    S3["offload.jsonl<br/>工具输出卸载"]
    S4["_system/scenes/*.md<br/>L2 场景正文（Phase 1）"]
    S5["turns/*.md<br/>MemoryTurnWriter 轮次"]
  end

  subgraph OWNERS["读写归属"]
    O4["v4 ConversationContextMemoryService<br/>读/写 T1 + R1"]
    O5R["v5 ContextInjector（读）<br/>读 T2 T3 T4 + S1 S2 S3"]
    O5W["v5 MemoryWriter + LayerExtraction<br/>写 T2 T3 T4 + S1 S2 S3 S5"]
  end

  T1 <-->|CAS + 回填| R1
  O4 --> T1 & R1
  O5R --> T2 & T3 & T4 & S1 & S2 & S3
  O5W --> T2 & T3 & T4 & S1 & S2 & S3 & S5

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class T1,R1,O4 v4;
  class T2,T3,T4,S1,S2,S3,S5,O5R,O5W v5;
```

---

## 图 3：记忆金字塔 L0–L4 与注入映射

对标 TencentDB 分层 + Crispix 扩展的 **History 层**。

```mermaid
flowchart BT
  subgraph L4["Layer 4 · HISTORY · v4"]
    H1["recentTurns 消息对"]
    H2["summary 叙事压缩"]
    H3["userPreferences"]
  end

  subgraph L3D["Layer 3 · DYNAMIC · v5 prepend"]
    D1["recalled_memory ← fact_card"]
    D2["session_context ← files + date"]
  end

  subgraph L2S["Layer 2 · STABLE · v5 append/占位符"]
    S1["user_persona ← user_persona 表"]
    S2["scene ← scene 表 + sandbox MD"]
    S3["task_state ← canvas + offload"]
  end

  subgraph L1["Layer 1 · STATIC · yml"]
    ST["role · behavior_rules · tools 说明 · {{files}}"]
  end

  L1 -->|"System Prompt 前缀<br/>KV Cache 友好"| LLM["LLM Context Window"]
  L2S -->|"{{user_persona}} {{scene}} {{task_state}}"| LLM
  H2 -->|"contextMemoryBlock 尾部<br/>（Executor 模式）"| LLM
  H1 -->|"Memory.messages"| LLM
  D1 & D2 -->|"prependBlock → 首条 user msg"| LLM

  classDef static fill:#f5f5f5,stroke:#9e9e9e,color:#616161;
  classDef v5s fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef v5d fill:#dbeafe,stroke:#2563eb,color:#1e40af;
  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class ST static;
  class S1,S2,S3 v5s;
  class D1,D2 v5d;
  class H1,H2,H3 v4;
```

---

## 图 4：完整请求生命周期（SSE → 响应）

从用户发消息到记忆落库的全链路。

```mermaid
flowchart TD
  START(["用户发送 query<br/>SSE 连接建立"]) --> AUTH["AuthInterceptor<br/>request.userId"]
  AUTH --> BUILD["GenieController 构建 AgentContext<br/>sessionId=appId · conversationId=appId"]
  BUILD --> ROUTE{"agentType?"}

  ROUTE -->|REACT| R_HANDLE["ReactHandlerImpl.handle()"]
  ROUTE -->|PLAN_SOLVE| P_HANDLE["PlanSolveHandlerImpl.handle()"]

  R_HANDLE --> OPEN{"memory.enabled?"}
  P_HANDLE --> OPEN

  OPEN -->|是| MP_OPEN["MemoryPipelineFactory.open()<br/>注入 AgentContext.memoryPipeline"]
  OPEN -->|否| SKIP_OPEN["跳过 v5 pipeline"]

  MP_OPEN --> CREATE_AGENT
  SKIP_OPEN --> CREATE_AGENT

  CREATE_AGENT["创建 Agent 实例<br/>React / Planning / Executor"] --> HYDRATE{"context_memory.enabled?"}

  HYDRATE -->|是| HYDRATE_V4["hydrateMemoryFromPriorSessions()<br/>loadMemory → injectContextMemory<br/>recentTurns → Memory.messages"]
  HYDRATE -->|否| HYDRATE_LEG["legacy MySQL 历史表 fallback"]

  HYDRATE_V4 --> RUN
  HYDRATE_LEG --> RUN

  RUN["Agent.run(query)<br/>循环 think → act"] --> THINK_LOOP

  subgraph THINK_LOOP["每步 think()"]
    T1{"memory.enabled?"}
    T1 -->|是| T2["memoryPipeline.reader().build()<br/>ContextInjector 组装 InjectionResult"]
    T2 --> T3["replace 占位符 → systemPrompt"]
    T1 -->|否| T4["使用 snapshot 原始 prompt"]
    T3 --> T5["LLM.askTool(messages, system, tools)"]
    T4 --> T5
    T5 --> T6["工具调用 / 流式 SSE"]
  end

  THINK_LOOP --> SUMMARY["SummaryAgent.summaryTaskResult()<br/>生成 assistantText"]

  SUMMARY --> WRITE_V5{"memory.enabled?"}
  WRITE_V5 -->|是| W5["writer().finishTurn()<br/>flush() · close()<br/>LayerExtractionPipeline.endTurn()"]
  WRITE_V5 -->|否| SKIP_W5

  W5 --> WRITE_V4
  SKIP_W5 --> WRITE_V4

  WRITE_V4{"context_memory.enabled?"}
  WRITE_V4 -->|是| W4["appendTurn() @Async<br/>滑动窗口 + 压缩 → MySQL/Redis"]
  WRITE_V4 -->|否| SKIP_W4

  W4 --> END(["SSE 结束 · 响应完成"])
  SKIP_W4 --> END

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class HYDRATE_V4,W4 v4;
  class MP_OPEN,T2,W5 v5;
```

---

## 图 5：双路径正交总览（读写分离）

**核心设计图**：v4 与 v5 职责边界。

```mermaid
flowchart LR
  subgraph V4_READ["v4 读 · 消息对"]
    direction TB
    VR1["AgentSessionMemoryService"]
    VR2["loadMemory(conversationId)"]
    VR3["injectContextMemory()"]
    VR4["Memory.messages"]
    VR1 --> VR2 --> VR3 --> VR4
  end

  subgraph V5_READ["v5 读 · 系统提示词"]
    direction TB
    V5R1["MemoryPipeline.reader()"]
    V5R2["ContextInjector.build()"]
    V5R3["InjectionResult"]
    V5R4["System Prompt 占位符"]
    V5R1 --> V5R2 --> V5R3 --> V5R4
  end

  subgraph V4_WRITE["v4 写 · 消息对"]
    direction TB
    VW1["appendTurn() @Async"]
    VW2["recentTurns 追加"]
    VW3["溢出 → LLM 压缩 → summary"]
    VW4["saveMemory CAS → MySQL + Redis"]
    VW1 --> VW2 --> VW3 --> VW4
  end

  subgraph V5_WRITE["v5 写 · 结构化记忆"]
    direction TB
    V5W1["MemoryPipeline.writer()"]
    V5W2["captureToolResult / captureArtifact"]
    V5W3["finishTurn()"]
    V5W4["LayerExtractionPipeline.endTurn()"]
    V5W5["fact_card / scene / user_persona"]
    V5W1 --> V5W2 --> V5W3 --> V5W4 --> V5W5
  end

  V4_READ -.->|"正交<br/>非互斥"| V5_READ
  V4_WRITE -.->|"并行写入"| V5_WRITE

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class VR1,VR2,VR3,VR4,VW1,VW2,VW3,VW4 v4;
  class V5R1,V5R2,V5R3,V5R4,V5W1,V5W2,V5W3,V5W4,V5W5 v5;
```

---

## 图 6：v4 读路径（hydrate + injectContextMemory）

```mermaid
flowchart TD
  ENTRY["hydrateMemoryFromPriorSessions(agent, conversationId, sessionId)"] --> CHECK{"context_memory.enabled?"}

  CHECK -->|否| LEG["legacy 路径<br/>查 message_session + chat_message<br/>逐条重建 Memory.messages"]
  CHECK -->|是| LOAD

  LOAD["loadMemory(conversationId)"] --> REDIS{"Redis 命中?"}
  REDIS -->|是| CTX["ContextMemory 对象"]
  REDIS -->|否| DB["MySQL conversation_context_memory<br/>SELECT memory_json"]
  DB --> FILL["回填 Redis TTL=3600s"]
  FILL --> CTX

  CTX --> INJ["injectContextMemory(agent, ctx, agentContext)"]

  subgraph INJ_DETAIL["injectContextMemory 内部"]
    I1["① 计算 runtimeUsage ratio<br/>分子=summary+preferences+recentTurns+sys+tools<br/>分母=maxInputTokens × runtimeBudgetRatio"]
    I2["② 三档策略选 turnsToInject"]
    I3["③ buildSystemPromptMemoryBlock()<br/>→ agent.contextMemoryBlock"]
    I4["④ 遍历 turnsToInject<br/>重建 user/assistant Message<br/>含图片 URL / fileId"]
    I5["⑤ 挂 contextMemorySnapshot<br/>+ contextWarning 到 agent"]
    I1 --> I2 --> I3 --> I4 --> I5
  end

  INJ --> INJ_DETAIL
  INJ_DETAIL --> OUT["Agent Memory 已含历史消息对<br/>（下轮 think 直接使用）"]

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class ENTRY,LOAD,CTX,INJ,INJ_DETAIL,OUT v4;
```

---

## 图 7：v4 ratio 三档注入决策树

`injectContextMemory` 根据 **runtimeUsage** 决定注入多少历史。

```mermaid
flowchart TD
  START["计算 ratio = numerator / effectiveMax"] --> FULL{"ratio < 0.80?<br/>ratio_full_threshold"}

  FULL -->|是| S1["strategy = full<br/>turnsToInject = 全部 recentTurns"]
  FULL -->|否| PARTIAL{"ratio < 0.90?<br/>ratio_partial_threshold"}

  PARTIAL -->|是| S2["strategy = partial<br/>contextWarning = partial<br/>turnsToInject = 最近 6 轮"]
  PARTIAL -->|否| S3["strategy = forced<br/>contextWarning = compressed"]

  S3 --> ASYNC{"force_compress_async?"}
  ASYNC -->|是| S3A["异步调度 forceCompress<br/>本轮先用 summary + 尾部 keepTail 轮"]
  ASYNC -->|否| S3B["同步 forceCompressMemory<br/>LLM 压缩 → saveMemory<br/>turnsToInject = 尾部 keepTail 轮"]

  S1 --> INJECT["注入 Message History + contextMemoryBlock"]
  S2 --> INJECT
  S3A --> INJECT
  S3B --> INJECT

  INJECT --> METER["ContextWindowMeter 读取 snapshot<br/>推送 SSE context_usage"]

  classDef ok fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef warn fill:#fff3e0,stroke:#f59e0b,color:#92400e;
  classDef danger fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class S1 ok;
  class S2 warn;
  class S3,S3A,S3B danger;
```

---

## 图 8：v4 写路径（appendTurn + 滑动窗口）

```mermaid
flowchart TD
  ENTRY["appendTurn(conversationId, userQuery, assistantText) @Async"] --> LOAD["loadMemory / buildEmptyMemory"]

  LOAD --> COLLECT["收集本轮元数据<br/>· userUploadedImages<br/>· producedImages / turnArtifacts<br/>· assistantFull 截断 maxAssistantChars"]

  COLLECT --> APPEND["recentTurns.add(newTurn)<br/>totalTurns++"]

  APPEND --> PREAMBLE{"首轮?"}
  PREAMBLE -->|是| P1["保存 firstTurnPreamble<br/>保护初始约束"]
  PREAMBLE -->|否| WINDOW
  P1 --> WINDOW

  WINDOW{"recentTurns.size > maxRecentTurns?<br/>默认 10 轮"}
  WINDOW -->|是| COMPRESS["remove(0) 最老一轮<br/>compressOldestTurnIntoSummary()<br/>LLM 结构化压缩 → summary 子段"]
  COMPRESS --> WINDOW
  WINDOW -->|否| PREFS

  PREFS["extractPreferences()<br/>规则 + 可选 LLM"] --> STATS["recalcTokenStats()<br/>更新 peakUsagePercent"]

  STATS --> CLEAN["before_save：剥离 relevant-memories 标签"]
  CLEAN --> SAVE["saveMemory()<br/>乐观锁 CAS → MySQL<br/>成功后刷新 Redis"]

  SAVE --> EXTRACT{"memory.enabled?"}
  EXTRACT -->|否| LEP["LayerExtractionPipeline.endTurn()<br/>兜底触发 L1/L2/L3"]
  EXTRACT -->|是| SKIP["跳过抽取<br/>（由 v5 MemoryWriter 触发）"]

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class ENTRY,LOAD,APPEND,COMPRESS,SAVE v4;
```

---

## 图 9：v5 MemoryPipeline 组件图

```mermaid
flowchart TB
  subgraph Handler["Handler 层"]
    H["ReactHandlerImpl / PlanSolveHandlerImpl"]
  end

  subgraph Factory["memory/pipeline/"]
    MF["MemoryPipelineFactory<br/>@Component singleton"]
    MPI["MemoryPipelineImpl<br/>@Scope prototype"]
    MF -->|"open(sessionId, conversationId)"| MPI
  end

  subgraph Facade["MemoryPipeline 门面"]
    READER["reader() → MemoryReader"]
    WRITER["writer() → MemoryWriter"]
    FLUSH["flush()"]
    CLOSE["close()"]
  end

  subgraph ReadImpl["memory/read/impl/"]
    MRI["MemoryReaderImpl"]
    MRI --> CI["ContextInjectorImpl.build()"]
  end

  subgraph WriteImpl["memory/write/impl/"]
    MWI["MemoryWriterImpl"]
    MWI --> OFF["OffloadManager"]
    MWI --> MTW["MemoryTurnWriter"]
    MWI --> LEP["LayerExtractionPipeline"]
  end

  subgraph Injection["memory/injection/"]
    CI --> L3S["UserPersonaService"]
    CI --> L2S["SceneMapper"]
    CI --> L1S["FactCardService"]
    CI --> CV["MermaidCanvasRenderer"]
    CI --> BE["MemoryBackend"]
  end

  subgraph Extraction["memory/pipeline/extraction/"]
    LEPI["LayerExtractionPipelineImpl"]
    LEPI --> FE["FactExtractor"]
    LEPI --> SE["SceneExtractor"]
    LEPI --> PG["PersonaGenerator"]
  end

  subgraph AgentCtx["AgentContext"]
    AC["memoryPipeline 字段"]
  end

  H --> MF
  MPI --> Facade
  READER --> MRI
  WRITER --> MWI
  LEP --> LEPI
  AC --> MPI
  RA["ReactImplAgent"] --> READER & WRITER
  EA["ExecutorAgent"] --> READER & WRITER

  classDef facade fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class MF,MPI,Facade,ReadImpl,WriteImpl facade;
```

---

## 图 10：v5 读路径（ContextInjector 内部）

每轮 `think()` 实时组装 **InjectionResult** 五字段。

```mermaid
flowchart TD
  ENTRY["MemoryReader.build(agentContext)"] --> CI["ContextInjectorImpl.build()"]

  CI --> P1["buildUserProfileText(userId)<br/>━━━━━━━━━━━━━━━━<br/>UserPersonaService.load()<br/>→ persona_text ≤2000 字符<br/>→ 字段 {{user_persona}}"]

  CI --> P2["buildSceneContent(conversationId)<br/>━━━━━━━━━━━━━━━━<br/>SceneMapper.selectByConversationId()<br/>按 heat DESC，≤10 条<br/>→ 字段 {{scene}}"]

  CI --> P3["canvasRenderer.render(sessionId)<br/>━━━━━━━━━━━━━━━━<br/>读 sandbox events → Mermaid<br/>→ 字段 {{task_state}}"]

  CI --> P4["buildRecalledMemoryContent(conversationId)<br/>━━━━━━━━━━━━━━━━<br/>FactCardService.findByConversationId()<br/>pinned 优先，≤30 条<br/>→ 字段 {{recalled_memory}}"]

  CI --> P5["buildSessionContextContent(agentContext)<br/>━━━━━━━━━━━━━━━━<br/>date + FileCatalogRenderer<br/>→ 字段 {{session_context}}"]

  P1 & P2 & P3 & P4 & P5 --> RESULT["InjectionResult record<br/>userPersona · scene · taskState<br/>recalledMemory · sessionContext"]

  RESULT --> REACT["ReactImplAgent.think()<br/>applyReactSystemPlaceholders()<br/>replace {{user_persona}} 等"]
  RESULT --> EXEC["ExecutorAgent.think()<br/>append/prepend XML 块<br/>（待统一为占位符）"]

  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class ENTRY,CI,P1,P2,P3,P4,P5,RESULT v5;
```

---

## 图 11：v5 写路径（MemoryWriter + offload）

Agent 执行过程中的**增量写入** + 回合收尾。

```mermaid
flowchart TD
  subgraph ACT["Agent.act() 过程中"]
    TOOL["工具返回 ToolPair"] --> CAP1["writer().captureToolResult()"]
    CAP1 --> OFF1["OffloadManager.addToolPair()<br/>writeToolResult() → offload.jsonl"]
    ART["产物 ArtifactCapture"] --> CAP2["writer().captureArtifact()"]
    CAP2 --> EVT["MemoryBackend.appendEvent()<br/>events.jsonl"]
    CAP2 --> PF["MemoryService.addProductFile()"]
  end

  subgraph FINISH["Handler 回合收尾"]
    FT["writer().finishTurn(userQuery, assistantText, toolNames, turnIndex)"]
    FT --> MTW["MemoryTurnWriter.writeTurn()<br/>sandbox turns/*.md"]
    FT --> LEP["LayerExtractionPipeline.endTurn()"]
    FL["flush()"] --> OFF2["OffloadManager.flushPending()<br/>MemoryService 刷 memory.md / canvas.mmd"]
    CL["close()"] --> CLEAN["清理 pipeline 内部计数器"]
  end

  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class CAP1,CAP2,FT,MTW,LEP,FL,CL v5;
```

---

## 图 12：LayerExtractionPipeline L1→L2→L3 触发链

异步抽取的**阈值触发**逻辑。

```mermaid
flowchart TD
  ENTRY["endTurn(conversationId, userQuery, assistantText)"] --> CHECK{"memory.pipeline.enabled?"}
  CHECK -->|否| SKIP["跳过"]
  CHECK -->|是| BUF["conversationBuffers 追加本轮文本<br/>turnCount++ · l1Since++"]

  BUF --> L1COND{"l1Since ≥ l1Interval（默认 3）<br/>OR idleTimeout（默认 60s）?"}
  L1COND -->|否| WAIT["本轮不触发抽取"]
  L1COND -->|是| L1

  L1["triggerL1() @Async"] --> FE["FactExtractor.extract()<br/>LLM 结构化抽取"]
  FE --> SAVE["FactCardService.batchSave()<br/>→ fact_card 表"]
  SAVE --> L1CNT["l1CountSinceLastL2++"]

  L1CNT --> L2COND{"l1Count ≥ l2Interval（默认 5）?"}
  L2COND -->|是| L2["triggerL2() @Async<br/>SceneExtractor.extractAsync()<br/>→ scene 表 + sandbox MD"]
  L2COND -->|否| L3CHECK
  L2 --> L3CHECK

  SAVE --> L3CHECK{"newFacts ≥ l3Interval（默认 20）?"}
  L3CHECK -->|是| L3["triggerL3() @Async<br/>PersonaGenerator.generateAsync()<br/>→ user_persona 表"]
  L3CHECK -->|否| DONE["等待下轮"]

  L3 --> DONE

  classDef l1 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef l2 fill:#fff3e0,stroke:#f59e0b,color:#92400e;
  classDef l3 fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class L1,FE,SAVE l1;
  class L2 l2;
  class L3 l3;
```

---

## 图 13：LLM 上下文最终拼装（详细版）

一次 `LLM.askTool()` 调用的**完整输入结构**。

```mermaid
flowchart TB
  subgraph SYS["System Message"]
    direction TB
    SY1["① STATIC 模板（yml snapshot）<br/>role · behavior_rules · 工具说明"]
    SY2["② STABLE 占位符（v5 每轮 replace）<br/>{{user_persona}} · {{scene}} · {{task_state}}"]
    SY3["③ Skills 快照（可选）<br/>skillSnapshotService.getOrBuild()"]
    SY4["④ contextMemoryBlock（v4 · Executor 模式）<br/>summary + userPreferences"]
    SY1 --> SY2 --> SY3 --> SY4
  end

  subgraph MSGS["Messages 数组"]
    direction TB
    M0["历史消息对（v4 hydrate）<br/>Turn1 user → Turn1 assistant → ... → TurnN"]
    M1["prependBlock（v5 · React 当前为空）<br/><recalled_memory> + <session_context>"]
    M2["当前轮 user message<br/>nextStepPrompt 或原始 query"]
    M3["assistant tool_calls / 工具结果<br/>（ReAct 循环累积）"]
    M0 --> M1 --> M2 --> M3
  end

  subgraph TOOLS["Tools 参数（API 侧）"]
    T1["availableTools JSON schema<br/>独立于 system prompt 计量"]
  end

  SYS --> CALL["LLM.askTool()"]
  MSGS --> CALL
  TOOLS --> CALL

  CALL --> SSE["流式 SSE tool_thought / tool_result"]
  CALL --> METER["ContextWindowMeter.reportContextWindow()<br/>六分量 breakdown → SSE context_usage"]

  classDef static fill:#f5f5f5,stroke:#9e9e9e,color:#616161;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class SY1 static;
  class SY2,M1 v5;
  class M0,SY4 v4;
```

---

## 图 14：React 模式完整时序图

```mermaid
sequenceDiagram
  autonumber
  box rgba(239,246,255,0.5) v5 结构化记忆
    participant MP as MemoryPipeline
    participant CI as ContextInjector
    participant LEP as LayerExtractionPipeline
  end
  box rgba(240,253,244,0.5) v4 消息对
    participant CCM as ConversationContextMemoryService
  end

  participant U as 用户
  participant GC as GenieController
  participant RH as ReactHandlerImpl
  participant ASM as AgentSessionMemoryService
  participant RA as ReactImplAgent
  participant LLM as LLM
  participant SA as SummaryAgent

  U->>GC: POST query (SSE)
  GC->>RH: handle(agentContext, request)

  Note over RH,MP: ─── 回合初始化 ───
  RH->>MP: factory.open(sessionId, appId)
  RH->>RH: agentContext.setMemoryPipeline(mp)
  RH->>RA: new ReactImplAgent(context)

  Note over RH,CCM: ─── v4 读：消息对 hydrate ───
  RH->>ASM: hydrateMemoryFromPriorSessions(executor, appId, sessionId)
  ASM->>CCM: loadMemory(appId)
  CCM-->>ASM: ContextMemory (Redis/MySQL)
  ASM->>CCM: injectContextMemory(executor, ctx)
  Note right of CCM: recentTurns → Memory.messages<br/>contextMemoryBlock → agent 字段

  RH->>RA: run(query)

  loop ReAct 循环 (maxSteps)
    Note over RA,CI: ─── v5 读：每步 think ───
    RA->>MP: reader().build(context)
    MP->>CI: build(agentContext, userId)
    CI-->>MP: InjectionResult
    MP-->>RA: 五字段占位符内容
    RA->>RA: applyReactSystemPlaceholders()
    RA->>LLM: askTool(messages, systemPrompt, tools)
    LLM-->>RA: tool_calls / content
    RA->>RA: 执行工具 → act()
    opt 工具/产物
      RA->>MP: writer().captureToolResult() / captureArtifact()
    end
  end

  RA-->>RH: FINISHED
  RH->>SA: summaryTaskResult(messages, query)
  SA-->>RH: assistantText

  Note over RH,LEP: ─── 回合收尾：双路径并行写 ───
  par v5 写
    RH->>MP: writer().finishTurn(query, assistantText)
    MP->>LEP: endTurn() → L1/L2/L3 异步抽取
    RH->>MP: flush() + close()
  and v4 写
    RH->>CCM: appendTurn(appId, query, assistantText) [async]
    Note right of CCM: 滑动窗口 + 溢出压缩<br/>CAS → MySQL + Redis
  end

  RH-->>GC: 完成
  GC-->>U: SSE 结束
```

---

## 图 15：Plan 模式完整时序图

Plan → Executor 多 Agent，**共享同一 MemoryPipeline**。

```mermaid
sequenceDiagram
  autonumber
  participant PH as PlanSolveHandlerImpl
  participant MP as MemoryPipeline
  participant ASM as AgentSessionMemoryService
  participant PA as PlanningAgent
  participant EA as ExecutorAgent
  participant LLM as LLM

  PH->>MP: factory.open(sessionId, appId)
  PH->>PH: agentContext.setMemoryPipeline(mp)

  Note over PH,PA: ─── Planning 阶段 ───
  PH->>PA: new PlanningAgent(context)
  PH->>ASM: hydrateMemoryFromPriorSessions(planningAgent, ...)
  Note right of ASM: v4 消息对注入 PlanningAgent
  PH->>PA: run(query)
  PA->>LLM: think() → planning tool
  PA-->>PH: TaskPlan (子任务列表)

  Note over PH,EA: ─── Executor 阶段（每个子任务）───
  loop 每个子任务
    PH->>EA: new ExecutorAgent(context)
    PH->>ASM: hydrateMemoryFromPriorSessions(executor, ...)
    PH->>EA: run(subTask)
    loop ReAct
      EA->>MP: reader().build()
      EA->>EA: appendContextMemoryBlock() + prepend
      EA->>LLM: askTool()
      EA->>MP: writer().captureToolResult()
    end
  end

  Note over PH,MP: ─── 回合收尾 ───
  par v5
    PH->>MP: writer().finishTurn() + flush() + close()
  and v4
    PH->>PH: appendTurn() [async]
  end
```

---

## 图 16：配置开关组合行为矩阵

```mermaid
flowchart TD
  subgraph CFG["application.yml"]
    CM["context_memory.enabled"]
    ME["agent.memory.enabled"]
  end

  CM --> M1
  ME --> M1

  M1{"组合?"}

  M1 -->|"false · true"| A["纯 v4<br/>读：hydrate 消息对<br/>写：appendTurn<br/>抽取：appendTurn 兜底 endTurn"]
  M1 -->|"true · false"| B["纯 v5<br/>读：占位符<br/>写：MemoryPipeline<br/>⚠ 无历史消息对"]
  M1 -->|"true · true"| C["★ 推荐生产 ★<br/>读：hydrate + reader.build<br/>写：appendTurn + finishTurn 并行"]
  M1 -->|"false · false"| D["legacy fallback<br/>无结构化记忆"]

  classDef rec fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a,stroke-width:3px;
  class C rec;
```

| 配置项 | 默认值 | 作用 |
|--------|--------|------|
| `context_memory.enabled` | `true` | v4 滑动窗口读写 |
| `context_memory.max_recent_turns` | `10` | 窗口大小 |
| `context_memory.ratio_full_threshold` | `0.80` | 全量注入阈值 |
| `context_memory.ratio_partial_threshold` | `0.90` | 部分注入阈值 |
| `agent.memory.enabled` | `true` | v5 MemoryPipeline |
| `agent.memory.dual_write` | `true` | 监控标识（非互斥） |
| `agent.memory.pipeline.enabled` | — | LayerExtraction 开关 |
| `agent.memory.pipeline.l1_interval` | `3` | L1 抽取间隔（轮） |

---

## 附录：关键类 → 文件路径速查

| 职责 | 类 | 路径 |
|------|-----|------|
| SSE 入口 | `GenieController` | `controller/GenieController.java` |
| React 编排 | `ReactHandlerImpl` | `service/impl/ReactHandlerImpl.java` |
| Plan 编排 | `PlanSolveHandlerImpl` | `service/impl/PlanSolveHandlerImpl.java` |
| v4 hydrate | `AgentSessionMemoryServiceImpl` | `service/impl/AgentSessionMemoryServiceImpl.java` |
| v4 读写核心 | `ConversationContextMemoryServiceImpl` | `service/impl/ConversationContextMemoryServiceImpl.java` |
| v5 门面 | `MemoryPipeline` | `agent/memory/pipeline/MemoryPipeline.java` |
| v5 读 | `ContextInjectorImpl` | `agent/memory/injection/impl/ContextInjectorImpl.java` |
| v5 写 | `MemoryWriterImpl` | `agent/memory/write/impl/MemoryWriterImpl.java` |
| L1/L2/L3 抽取 | `LayerExtractionPipelineImpl` | `agent/memory/pipeline/extraction/impl/` |
| React Agent | `ReactImplAgent` | `agent/agent/ReactImplAgent.java` |
| Executor Agent | `ExecutorAgent` | `agent/agent/ExecutorAgent.java` |

---

> 维护说明：代码变更涉及 Handler / inject / appendTurn / MemoryPipeline 时，请同步更新本文对应章节。
