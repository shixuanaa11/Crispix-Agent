# Memory 统一架构设计方案 · v4 滑动窗口纳入 MemoryPipeline

> 版本：2026-07-23  
> 状态：**Phase H0–H3 已完成（2026-07-23）** — v4 已纳入 `agent/memory/history/`，Handler 单入口  
> 配套：[memory-architecture-diagrams.md](./memory-architecture-diagrams.md) · [memory-refactor-change-plan.md](./memory-refactor-change-plan.md)

---

## 1. 背景与问题

### 1.1 迁移前现状（已解决）

2026-07-23 之前 v4 滑动窗口与 v5 结构化记忆**逻辑上已正交**，但**代码归属混乱**（下图为迁移前）：

```mermaid
flowchart TB
  subgraph HANDLER["Handler（编排层）"]
    RH["ReactHandlerImpl"]
  end

  subgraph SERVICE["service 包（v4 孤岛）"]
    CCM["ConversationContextMemoryServiceImpl<br/>≈1400 行 God Class"]
    ASM["AgentSessionMemoryServiceImpl<br/>hydrate + legacy fallback"]
  end

  subgraph MEMORY["agent/memory（v5 模块）"]
    MP["MemoryPipeline"]
    MR["MemoryReader → ContextInjector"]
    MW["MemoryWriter → LayerExtraction"]
  end

  RH -->|"hydrate"| ASM --> CCM
  RH -->|"appendTurn"| CCM
  RH -->|"open / finishTurn"| MP
  RA["ReactImplAgent"] --> MR

  classDef bad fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef ok fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class CCM,ASM bad;
  class MP,MR,MW ok;
```

| 问题 | 表现 | 影响 |
|------|------|------|
| **包归属错误** | v4 核心在 `service/impl/`，v5 在 `agent/memory/` | 记忆能力分裂，新人无法定位 |
| **God Class** | `ConversationContextMemoryServiceImpl` 1400+ 行，10+ 职责 | 难测、难改、与 v5 抽取逻辑耦合 |
| **Handler 三调用** | hydrate + appendTurn + MemoryPipeline 各管一段 | 编排泄漏到 Handler，易漏调/双调 |
| **Reader 不完整** | `MemoryReader` 只做 L1–L3，L4 History 在外部 | 「MemoryPipeline 是唯一门面」名不副实 |
| **Writer 不完整** | `finishTurn` 只管 v5，v4 写由 Handler 直调 | 回合收尾语义分裂 |
| **DTO 分散** | `ContextMemory` 在 `model/dto/`，记忆 DTO 在 `memory/dto/` | 领域模型不内聚 |
| **Legacy 重复** | `AgentSessionMemoryService` 与 history hydrate 职责重叠 | 两套 hydrate 路径难维护 |
| **遗留双份代码** | `memory/` 根目录与 `memory/impl/` 旧文件未清理 | 编译/认知噪音 |

### 1.2 设计目标

1. **单一门面**：Handler / Agent 只依赖 `MemoryPipeline`，不再直调 `ConversationContextMemoryService`
2. **History 是一等公民**：滑动窗口作为 `memory/history/` 子域，与 `injection/`（Prompt）、`layer/`（L1–L3）平级
3. **读写分离延续**：Prompt 读（每轮 think）与 History 读（回合开始 hydrate）职责清晰
4. **Writer 统一收尾**：`finishTurn()` 一次调用完成 History 追加 + v5 抽取 + offload
5. **可渐进迁移**：分 Phase 拆分 God Class，每步可编译可上线

---

## 2. 目标架构总览

### 2.1 统一 Memory 模块分层

```mermaid
flowchart TB
  subgraph ENTRY["唯一入口"]
    MPF["MemoryPipelineFactory.open(conversationId)"]
    MP["MemoryPipeline"]
    MPF --> MP
  end

  subgraph READ["读路径"]
    direction LR
    PR["prompt()<br/>PromptReader<br/>L1–L3 占位符<br/>每轮 think"]
    HR["history()<br/>HistoryHydrator<br/>L4 消息对<br/>回合开始一次"]
  end

  subgraph WRITE["写路径"]
    MW["writer()<br/>MemoryWriter<br/>统一回合收尾"]
    MW --> HTW["HistoryTurnWriter<br/>滑动窗口 append"]
    MW --> V5W["StructuredTurnWriter<br/>offload + L1/L2/L3"]
  end

  subgraph HISTORY["memory/history/ · Layer 4"]
    REPO["ContextMemoryRepository"]
    SW["SlidingWindowEngine"]
    COMP["HistoryCompressor"]
    INJ["HistoryMessageInjector"]
    PREF["PreferenceExtractor"]
  end

  subgraph PROMPT["memory/injection/ · Layer 2–3"]
    CI["ContextInjector"]
  end

  subgraph LAYERS["memory/layer/ · 持久层"]
    L1["l1 FactCard"]
    L2["l2 Scene"]
    L3["l3 Persona"]
  end

  MP --> READ & WRITE
  HR --> REPO & INJ & COMP
  HTW --> REPO & SW & COMP & PREF
  PR --> CI --> LAYERS
  V5W --> LAYERS

  classDef entry fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef hist fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef prompt fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class MP,MPF entry;
  class HISTORY,HR,HTW hist;
  class PROMPT,PR,V5W prompt;
```

### 2.2 LLM 上下文四层与模块映射

| Prompt Layer | 职责 | 目标模块 | 读时机 |
|--------------|------|----------|--------|
| Layer 1 STATIC | yml 模板 | Agent 构造函数 | 一次 |
| Layer 2 STABLE | persona / scene / task_state | `prompt().build()` | 每轮 think |
| Layer 3 DYNAMIC | recalled_memory / session_context | `prompt().build()` | 每轮 think |
| **Layer 4 HISTORY** | **recentTurns 消息对 + summary 块** | **`history().hydrate()`** | **回合开始** |

---

## 3. 目标包结构

```
agent/memory/
├── pipeline/
│   ├── MemoryPipeline.java                 # 门面：prompt() / history() / writer() / flush() / close()
│   ├── MemoryPipelineFactory.java
│   ├── impl/MemoryPipelineImpl.java
│   └── extraction/                         # L1→L2→L3 抽取（已有）
│
├── read/
│   ├── PromptReader.java                   # 原 MemoryReader，重命名更清晰
│   ├── impl/PromptReaderImpl.java          # 委托 ContextInjector
│   └── dto/InjectionResult.java            # 已有
│
├── history/                                # ★ 新增：v4 滑动窗口子域
│   ├── HistoryHydrator.java                # 读：hydrate(agent) → HistoryHydrationResult
│   ├── HistoryTurnWriter.java              # 写：appendTurn(TurnAppendCommand)
│   ├── ContextMemoryRepository.java        # load / save / CAS / Redis 缓存
│   ├── SlidingWindowEngine.java            # 窗口溢出判定 + remove oldest
│   ├── HistoryCompressor.java              # 单轮压缩 + 批量 force 压缩
│   ├── HistoryMessageInjector.java         # ratio 三档 → Message 列表 + summaryBlock
│   ├── PreferenceExtractor.java            # userPreferences 规则 + LLM
│   ├── LegacySessionHydrator.java          # 原 AgentSessionMemoryService legacy 路径
│   ├── dto/
│   │   ├── ContextMemory.java              # 从 model/dto 迁入
│   │   ├── HistoryHydrationResult.java     # strategy / turnsInjected / contextWarning
│   │   └── TurnAppendCommand.java          # userQuery / assistantText / files / turnIndex
│   └── impl/
│       ├── HistoryHydratorImpl.java
│       ├── HistoryTurnWriterImpl.java
│       ├── ContextMemoryRepositoryImpl.java
│       ├── SlidingWindowEngineImpl.java
│       ├── HistoryCompressorImpl.java
│       ├── HistoryMessageInjectorImpl.java
│       ├── PreferenceExtractorImpl.java
│       └── LegacySessionHydratorImpl.java
│
├── write/
│   ├── MemoryWriter.java                   # 统一写门面
│   ├── impl/MemoryWriterImpl.java          # 编排 HistoryTurnWriter + StructuredTurnWriter
│   ├── StructuredTurnWriter.java           # 原 v5 写：offload / artifact / extraction
│   └── TurnFinishCommand.java              # 回合收尾入参
│
├── injection/                              # 已有
├── layer/l1|l2|l3/                         # 已有
├── infra/
│   ├── backend/                            # 已有
│   ├── cache/
│   │   └── ContextMemoryRedisCache.java    # 从 Repository 拆出 Redis 操作
│   └── persistence/
│       └── ContextMemoryMapperAdapter.java # 包装 ConversationContextMemoryMapper
└── support/
    └── MemorySystemStartupListener.java
```

**删除 / 废弃（迁移完成后）**：

| 路径 | 处置 |
|------|------|
| `service/ConversationContextMemoryService.java` | 改为 `@Deprecated` 薄委托 → `HistoryHydrator` / `HistoryTurnWriter` |
| `service/impl/ConversationContextMemoryServiceImpl.java` | 拆入 `memory/history/impl/*` 后删除 |
| `service/AgentSessionMemoryService.java` | 合并入 `HistoryHydrator` + `MemoryPipeline.resolveTurnIndex()` |
| `model/dto/ContextMemory.java` | 迁至 `memory/history/dto/` |
| `memory/` 根目录重复接口 | 清理 |

---

## 4. 核心接口设计

### 4.1 MemoryPipeline（统一门面）

```java
/**
 * 记忆模块唯一对外门面（per-conversation/session）。
 * Handler 与 Agent 只依赖本接口。
 */
public interface MemoryPipeline {

    /** L1–L3 系统提示词注入（每轮 think 调用） */
    PromptReader prompt();

    /** L4 滑动窗口历史（回合开始 hydrate 一次） */
    HistoryHydrator history();

    /** 统一写路径（工具 capture + 回合收尾） */
    MemoryWriter writer();

    /** 解析当前轮次序号（1-based） */
    int resolveTurnIndex(BaseAgent agent);

    void flush();

    void close();
}
```

> **变更**：`reader()` 重命名为 `prompt()`，避免与「整个 Memory 读」混淆；兼容期可保留 `reader()` 为 `@Deprecated` 别名。

### 4.2 HistoryHydrator（L4 读）

```java
public interface HistoryHydrator {

    /**
     * 回合开始：加载 ContextMemory，按 ratio 策略注入 Agent Memory.messages。
     * 未命中或关闭时 fallback LegacySessionHydrator。
     */
    HistoryHydrationResult hydrate(BaseAgent agent, AgentContext agentContext);

    /** 供 ContextWindowMeter 读取快照（替代 agent.contextMemorySnapshot） */
    Optional<ContextMemory> loadedSnapshot();
}
```

```java
public record HistoryHydrationResult(
    String strategy,           // full | partial | forced
    int turnsInjected,
    String contextWarning,     // null | partial | compressed
    boolean legacyFallback
) {}
```

### 4.3 HistoryTurnWriter（L4 写）

```java
public interface HistoryTurnWriter {

    /** 异步追加一轮，含滑动窗口压缩 + preferences（原 appendTurn） */
    void appendTurn(TurnAppendCommand command);
}
```

```java
public record TurnAppendCommand(
    String conversationId,
    String userQuery,
    String assistantText,
    List<File> productFiles,
    LLM llm,
    AgentContext agentContext
) {}
```

### 4.4 MemoryWriter（统一写）

```java
public interface MemoryWriter {

    void captureToolResult(ToolPair pair);

    void captureArtifact(ArtifactCapture capture);

    /**
     * 回合统一收尾：
     * 1. HistoryTurnWriter.appendTurn（若 context_memory.enabled）
     * 2. StructuredTurnWriter.finishTurn（若 memory.enabled）
     * 3. 不在此处触发双份 LayerExtractionPipeline
     */
    void finishTurn(TurnFinishCommand command);

    void flushOffloadPending();
}
```

```java
public record TurnFinishCommand(
    String userQuery,
    String assistantText,
    List<String> toolNames,
    List<File> productFiles,
    int turnIndex,
    LLM llm,
    AgentContext agentContext
) {}
```

### 4.5 ContextMemoryRepository（持久化）

```java
public interface ContextMemoryRepository {

    ContextMemory load(String conversationId);

    void save(ContextMemory memory);  // 内部 CAS + Redis 刷新

    ContextMemory createEmpty(String conversationId);
}
```

**从 God Class 拆出的职责边界**：

| 类 | 职责 | 来源方法（旧 Impl） |
|----|------|---------------------|
| `ContextMemoryRepositoryImpl` | Redis L1 + MySQL CAS | `loadMemory`, `saveMemory`, `doSave`, `redisSet` |
| `SlidingWindowEngineImpl` | 窗口大小、remove oldest | `doAppendTurn` 中 while 循环 |
| `HistoryCompressorImpl` | LLM 单轮/批量压缩 | `compressOldestTurnIntoSummary`, `forceCompressMemory`, prompts |
| `PreferenceExtractorImpl` | 偏好检测 + 合并 | `extractPreferences`, `mergePreferences` |
| `HistoryMessageInjectorImpl` | ratio 三档 + Message 重建 | `injectContextMemory`, `buildSystemPromptMemoryBlock` |
| `HistoryTurnWriterImpl` | 编排 append 流程 | `doAppendTurn` |
| `HistoryHydratorImpl` | load + inject + fallback | `injectContextMemory` 入口 + ASM 逻辑 |

---

## 5. 调用链改造

### 5.1 Handler 改造（目标态）

```java
// ReactHandlerImpl.handle() — 目标代码

MemoryPipeline pipeline = memoryPipelineFactory.open(
        request.getAppId(),   // conversationId
        request.getAppId());  // sessionId：P0 统一用 appId
agentContext.setMemoryPipeline(pipeline);

ReactImplAgent executor = new ReactImplAgent(agentContext);

// ① L4 hydrate（一次）
pipeline.history().hydrate(executor, agentContext);

agentContext.setTurnIndex(pipeline.resolveTurnIndex(executor));

executor.run(request.getQuery());
TaskSummaryResult result = summary.summaryTaskResult(...);

// ② 统一收尾（一次）
pipeline.writer().finishTurn(TurnFinishCommand.builder()
        .userQuery(request.getQuery())
        .assistantText(result.getTaskSummary())
        .productFiles(productFiles)
        .turnIndex(agentContext.getTurnIndex())
        .llm(executor.getLlm())
        .agentContext(agentContext)
        .build());

if (genieConfig.isMemoryFlushPerTurn()) {
    pipeline.flush();
}
pipeline.close();
```

**删除 Handler 依赖**：

- ~~`ConversationContextMemoryService`~~
- ~~`AgentSessionMemoryService.hydrateMemoryFromPriorSessions`~~
- ~~分支判断 `context_memory.enabled` / `memory.enabled` 写两套~~

### 5.2 Agent 改造（目标态）

```java
// ReactImplAgent.think()

InjectionResult injection = memoryPipeline.prompt().build(context);
setSystemPrompt(applyReactSystemPlaceholders(snapshot, files, injection));

// 可选：统一 append summary 块
HistoryHydrationResult hist = memoryPipeline.history().lastHydration();
if (hist.summaryBlockPresent()) {
    appendContextMemoryBlock();  // 从 pipeline 取 block，不再用 agent 字段
}
```

**BaseAgent 字段收敛**：

| 现有字段 | 目标 |
|----------|------|
| `contextMemoryBlock` | 移入 `HistoryHydrationResult` 或 Pipeline 会话态 |
| `contextMemorySnapshot` | `pipeline.history().loadedSnapshot()` |
| `contextWarning` | `HistoryHydrationResult.contextWarning()` |

### 5.3 MemoryWriterImpl.finishTurn 内部编排

```mermaid
flowchart TD
  ENTRY["writer().finishTurn(command)"] --> H{"context_memory.enabled?"}

  H -->|是| HTW["HistoryTurnWriter.appendTurn()"]
  HTW --> REPO["ContextMemoryRepository.save()"]

  H -->|否| V5
  REPO --> V5{"memory.enabled?"}

  V5 -->|是| STW["StructuredTurnWriter.finishTurn()"]
  STW --> MTW["MemoryTurnWriter → sandbox"]
  STW --> LEP["LayerExtractionPipeline.endTurn()"]

  V5 -->|否| DONE
  LEP --> DONE["完成"]

  classDef hist fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class HTW,REPO hist;
  class STW,MTW,LEP v5;
```

---

## 6. 完整流程图（目标态）

### 6.1 回合生命周期

```mermaid
sequenceDiagram
  autonumber
  participant H as Handler
  participant MP as MemoryPipeline
  participant HH as HistoryHydrator
  participant PR as PromptReader
  participant MW as MemoryWriter
  participant A as Agent
  participant LLM as LLM

  H->>MP: factory.open(conversationId)
  H->>A: new Agent(context)

  Note over H,HH: ─── L4 读（一次）───
  H->>MP: history().hydrate(agent, ctx)
  MP->>HH: load → ratio 策略 → inject messages
  HH-->>H: HistoryHydrationResult

  H->>A: run(query)

  loop think()
    A->>MP: prompt().build(ctx)
    MP->>PR: ContextInjector
    PR-->>A: InjectionResult
    A->>LLM: askTool
    A->>MP: writer().captureToolResult()
  end

  Note over H,MW: ─── 统一写（一次）───
  H->>MP: writer().finishTurn(cmd)
  MP->>MW: HistoryTurnWriter.append [async]
  MP->>MW: StructuredTurnWriter.finish
  H->>MP: flush() + close()
```

### 6.2 History 子域内部（appendTurn 拆分）

```mermaid
flowchart TD
  CMD["TurnAppendCommand"] --> HTW["HistoryTurnWriterImpl"]

  HTW --> L["Repository.load()"]
  L --> META["收集 Turn 元数据<br/>images · artifacts · tokens"]
  META --> ADD["recentTurns.add(turn)"]

  ADD --> SW["SlidingWindowEngine.enforce()"]
  SW -->|溢出| COMP["HistoryCompressor.compressOldest()"]
  COMP --> SW

  SW --> PREF["PreferenceExtractor.extract()"]
  PREF --> STATS["recalcTokenStats()"]
  STATS --> CLEAN["strip relevant-memories 标签"]
  CLEAN --> SAVE["Repository.save() CAS"]

  classDef hist fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class HTW,SW,COMP,PREF,SAVE hist;
```

---

## 7. 配置收敛

### 7.1 配置项归属

| 配置键 | 控制模块 | 默认 |
|--------|----------|------|
| `context_memory.enabled` | `HistoryHydrator` + `HistoryTurnWriter` | `true` |
| `context_memory.max_recent_turns` | `SlidingWindowEngine` | `10` |
| `context_memory.ratio_*` | `HistoryMessageInjector` | — |
| `agent.memory.enabled` | `StructuredTurnWriter` + `PromptReader` | `true` |
| `agent.memory.pipeline.enabled` | `LayerExtractionPipeline` | — |

### 7.2 MemoryPipeline 打开策略

```mermaid
flowchart TD
  START["factory.open()"] --> CHECK{"任一 memory 能力开启?"}
  CHECK -->|"context_memory OR memory.enabled"| OPEN["创建 MemoryPipelineImpl"]
  CHECK -->|两者都 false| NULL["返回 NoOpMemoryPipeline<br/>或 null + Handler 降级"]

  OPEN --> INIT["init history + prompt + writer 子组件"]
```

> **建议**：`MemoryPipelineFactory.open()` **始终可调用**；内部按配置装配 NoOp 子组件，Handler 不再写 if/else。

---

## 8. 迁移计划（分 Phase）

### Phase H0：接口壳 + 委托（✅ 已完成）

| 任务 | 状态 |
|------|------|
| 新增 `HistoryHydrator` / `HistoryTurnWriter` 接口 + Impl | ✅ 委托旧 Service |
| `MemoryPipeline` 增加 `history()` / `prompt()` / `resolveTurnIndex()` | ✅ |
| `MemoryWriter.finishTurn(TurnFinishCommand)` 统一 History + Structured | ✅ |
| Handler 改用 `pipeline.history().hydrate()` + 单点 `finishTurn` | ✅ |
| `MemoryPipelineFactory.open(appId, appId, sessionId)` 修复沙箱键 | ✅ |
| Handler 不再直调 `ConversationContextMemoryService` | ✅ |

### Phase H1：God Class 拆分（✅ 已完成）

| 任务 | 状态 |
|------|------|
| 提取 `ContextMemoryRepositoryImpl` | ✅ |
| 提取 `HistoryCompressorImpl` | ✅ |
| 提取 `HistoryMessageInjectorImpl` | ✅ |
| 提取 `PreferenceExtractorImpl` | ✅ |
| `HistoryTurnWriterImpl` 编排上述组件 | ✅ |
| `ConversationContextMemoryServiceImpl` 降至 <100 行 | ✅（Phase H3 已删除） |

### Phase H2：Legacy 合并 + Agent 字段收敛（✅ 已完成）

| 任务 | 状态 |
|------|------|
| `LegacySessionHydratorImpl` 吸收 ASM legacy 路径 | ✅ |
| `TurnIndexResolver` 移入 Pipeline | ✅ |
| BaseAgent `contextMemory*` 字段改为 Pipeline 会话态 | ✅ |
| React / Executor / Planning 统一 `appendHistorySummaryBlock()` | ✅ |

### Phase H3：清理（✅ 已完成）

| 任务 | 状态 |
|------|------|
| 删除 `ConversationContextMemoryService` + `AgentSessionMemoryService` | ✅ |
| `reader()` → `prompt()`（保留 deprecated 别名） | ✅ |
| 更新 diagram / change-plan 文档 | ✅ |

---

## 9. 迁移前后对比

```mermaid
flowchart LR
  subgraph BEFORE["迁移前"]
    direction TB
    B1["Handler 3 入口"]
    B2["service/ 1400 行 God Class"]
    B3["MemoryReader 只管 L1–L3"]
    B4["Agent 字段存 snapshot"]
  end

  subgraph AFTER["迁移后"]
    direction TB
    A1["Handler 1 入口<br/>MemoryPipeline"]
    A2["memory/history/ 6 个聚焦类"]
    A3["prompt() + history() 分工"]
    A4["Pipeline 会话态"]
  end

  BEFORE --> AFTER
```

| 维度 | 迁移前 | 迁移后 |
|------|--------|--------|
| Handler 依赖 | 3 个 Service | 1 个 `MemoryPipelineFactory` |
| v4 代码位置 | `service/impl/` | `agent/memory/history/` |
| 回合读 | ASM + CCM | `pipeline.history().hydrate()` |
| 回合写 | CCM.appendTurn + MW.finishTurn | `pipeline.writer().finishTurn()` |
| 每轮 Prompt 读 | `pipeline.reader()` | `pipeline.prompt()` |
| 最大单类行数 | ~1400 | <300（目标） |

---

## 10. 风险与决策点

### 10.1 需评审的决策

| # | 问题 | 建议 | 备选 |
|---|------|------|------|
| D1 | `reader()` 是否重命名为 `prompt()` | **是**，语义更清晰 | 保留 reader 别名 |
| D2 | `MemoryPipeline` 是否在 `memory.enabled=false` 时仍创建 | **是**，装配 NoOp | 仅 memory.enabled 时 open |
| D3 | `appendTurn` 是否保持 `@Async` | **是**，在 `HistoryTurnWriter` 层保持 | 改同步（影响 SSE 尾延迟） |
| D4 | `ContextMemory` 迁移包路径 | **`memory/history/dto/`** | 保留 model/dto 做 type alias |
| D5 | sessionId 键 | **统一 conversationId/appId** | 维持现状 |

### 10.2 不在本次范围

- L2 scene MySQL 迁移（change-plan §3）
- ContextInjector bug 修复（change-plan §7）
- Prompt 占位符统一（change-plan §10）
- 向量检索 / memory_search 工具回归

---

## 11. 附录：类迁移对照表

| 旧类 / 方法 | 新类 |
|-------------|------|
| `ConversationContextMemoryService.loadMemory` | `ContextMemoryRepository.load` |
| `ConversationContextMemoryService.saveMemory` | `ContextMemoryRepository.save` |
| `ConversationContextMemoryService.appendTurn` | `HistoryTurnWriter.appendTurn` |
| `ConversationContextMemoryService.injectContextMemory` | `HistoryHydrator.hydrate` |
| `ConversationContextMemoryService.forceCompressMemory` | `HistoryCompressor.forceCompress` |
| `ConversationContextMemoryService.buildSystemPromptMemoryBlock` | `HistoryMessageInjector.buildSummaryBlock` |
| `AgentSessionMemoryService.hydrate*` | `HistoryHydrator.hydrate` + `LegacySessionHydrator` |
| `AgentSessionMemoryService.resolveCurrentTurnIndex` | `MemoryPipeline.resolveTurnIndex` |
| `MemoryReader.build` | `PromptReader.build` |
| `MemoryWriter.finishTurn`（仅 v5） | `MemoryWriter.finishTurn`（编排 History + Structured） |

---

> **下一步**：评审通过后，从 **Phase H0** 开始实施（接口壳 + 委托，零行为变更）。
