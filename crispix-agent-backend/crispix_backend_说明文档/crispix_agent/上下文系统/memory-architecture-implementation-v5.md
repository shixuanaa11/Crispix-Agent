# Crispix-Agent 记忆架构实施方案 v5

> 借鉴 [TencentDB Agent Memory](https://github.com/TencentCloud/tencentdb-agent-memory) 的分层记忆设计，
> 结合 Crispix-Agent 现有 **MySQL + Redis + E2B Sandbox** 基础设施，逐步落地三层记忆体系。
>
> **范围说明**：本方案**不含 COS**；沙箱侧 events/canvas/offload 等线上文件存储优化列入 **Phase 2**，当前先做 **MySQL 记忆层**。
>
> **v5 核心决策**：
> - **L2 `scene` 表 = 纯索引**：MySQL 存 scene_name + summary + heat；**无 content 列**
> - **滑动窗口消息历史**：继续沿用 `conversation_context_memory` 表 + Redis 快读
> - **read_file 场景正文（Phase 1）**：`_system/scenes/*.md` 全文仍在**沙箱文件**，模型按需 `read_file`；MySQL `scene` 表**不含 content 列**，只存 summary 索引
> - **Canvas + Offload（Phase 2）**：Phase 1 不改 `MermaidCanvasRenderer` / `MemoryTurnWriter` 等沙箱读写的现有路径
> - **删除检索工具**：`MemorySearchTool`、`ConversationSearchTool` 暂不提供，以后可加
> - **不引入向量检索**：MySQL 关键词匹配暂够用，以后可升级
>
> **v5.2 核心决策（Prompt 命名 · 已实现）**：
> - **记忆 Prompt 重命名**：`<user_persona>` + `<recalled_memory>` + `<scene>` + `<task_state>` + `<session_context>`（废弃 `relevant-memories`、`available_scenarios`）
> - **`<scene>` 只管 L2 主题场景 MD**：path + summary，全文 `read_file('_system/scenes/xxx.md')` 按需读
> - **文件清单**：仍走 **`FileManifestRenderer`** → `{{files}}`；**当前 React yml 注入在 system**（§8.12 注明与 §8.13 设计稿差异）
> - **`<recalled_memory>` 块**：L1 硬事实/约束（不含 preference）
>
> **v5.3 核心决策（双路径正交 · 2026-07-23 已实现）**：
> - **消息对滑动窗口（v4 Context Memory）与 v5 系统提示词记忆不是二选一**，两者职责正交、应并行开启
> - **v4**：`conversation_context_memory` → `recentTurns` 重建为 **Message 历史**（user/assistant 消息对）+ summary 压缩
> - **v5**：`MemoryPipeline` → L1/L2/L3 + task_state → **System Prompt 占位符**（`{{user_persona}}` 等）
> - **Agent 只依赖 `MemoryPipeline` 读写结构化记忆**；滑动窗口仍由 `ConversationContextMemoryService` + `AgentSessionMemoryService` 负责
> - 两路径在 Handler 收尾时**并行写入**（`appendTurn` + `finishTurn`），无互斥开关
> - 详见 [§1.5 双路径正交架构](#15-双路径正交架构v43-vs-v5)
> - **完整流程图/架构图全集** → [memory-architecture-diagrams.md](./memory-architecture-diagrams.md)（16 张详图）
> - **v4 纳入 Memory 模块统一架构（设计稿）** → [memory-unified-architecture-design.md](./memory-unified-architecture-design.md)
>
> **v5.4 核心决策（注入闭环 + 抽取 Prompt · 2026-07-24 已实现）**：
> - **Phase 0 注入断链已修复**：`userId` 透传、L1 从 MySQL 读取、`ThreadLocal` 稳定块消失逻辑已删除
> - **五块注入契约落地**：`user_persona` / `scene` / `task_state`（system）+ `recalled_memory` / `session_context`（next_step → user）
> - **MySQL 只读注入**：`scene`、`conversation_task_state`、`conversation_tool_summary` 不再走沙箱 HTTP
> - **L1/L2/L3 独立 Prompt + 模型**：`FactExtractionPrompts` / `SceneExtractionPrompts` / `PersonaGenerationPrompts` + `MemoryLlmClient`
> - **L3 增强**：L2 scene 索引传入 L3 prompt；Scene Navigation 由 Java 后处理追加（非 LLM 生成）
> - **配置精简**：删除 `dual_write`、`canvas.*` 等无效项；`pipeline.llm.l1_model/l2_model/l3_model` 可独立覆盖
> - **DDL 校验脚本**：`sql/20260724_verify_memory_tables.sql`（幂等）
> - 当前实现状态见 [§8.6](#86-实现状态与剩余边界)；Prompt 契约见 [§8.12](#812-prompt-块治理与-scene-边界v52)

---

## 目录

0. [实施阶段（范围划分）](#0-实施阶段范围划分)
1. [架构总览](#1-架构总览)（含 [1.5 双路径正交架构](#15-双路径正交架构v43-vs-v5)）
2. [当前架构 vs 目标架构](#2-当前架构-vs-目标架构)
3. [改动清单](#3-改动清单)
4. [新增 SQL](#4-新增-sql)
5. [代码改动详情](#5-代码改动详情)
6. [不改动的部分](#6-不改动的部分)
7. [数据流对比](#7-数据流对比)
8. [系统提示词最终效果](#8-系统提示词最终效果)（含 [8.6 实现状态与剩余边界](#86-实现状态与剩余边界)、[8.12 Prompt 块治理](#812-prompt-块治理与-scene-边界v52)、[8.13 系统提示词治理规范](#813-系统提示词治理规范v52)）
9. [L1/L2/L3 抽取 Pipeline](#9-l1l2l3-抽取-pipeline)（v5.4 新增）
10. [未来扩展](#10-未来扩展)
11. [附录：改动量总结](#附录改动量总结)

---

## 0. 实施阶段（范围划分）

| 阶段 | 状态 | 范围 | 主要内容 |
|------|------|------|---------|
| **Phase 0** | ✅ 已完成 | 注入修复 | userId 链路、`factCardService.findByConversationId` 注入、删除 `lastAppendBlock` 空返回 |
| **Phase 1-A** | ✅ 已完成 | MySQL 记忆层 + Prompt 占位符 | `scene` / `conversation_task_state` / `conversation_tool_summary`；`MemoryPromptPlaceholders`；React/Executor 统一 |
| **Phase 1-B** | ✅ 已完成 | L1/L2/L3 抽取 Prompt | `FactExtractionPrompts` / `SceneExtractionPrompts` / `PersonaGenerationPrompts`；`MemoryLlmClient` 独立模型 |
| **Phase 2（后续）** | 待做 | **沙箱线上文件存储** | Canvas / events.jsonl / offload 迁出 sandbox HTTP；`MermaidCanvasRendererImpl`、`MemoryTurnWriter` 优化等 |
| **不在范围** | — | — | **COS** 冷备、向量检索（§10）、检索工具回归 |

> **当前基线（2026-07-24）**：生产推荐 `agent.memory.enabled=true` + `context_memory.enabled=true` + `pipeline.llm.enabled=true`。
> 执行 `sql/20260724_verify_memory_tables.sql` 确保五张记忆表就绪。
> L2 场景 MD 正文仍在沙箱；canvas/events/offload 迁出沙箱属 Phase 2。

---

## 1. 架构总览

### 1.1 三层记忆体系

```mermaid
flowchart TB
  subgraph L3["L3 · 用户画像（user_persona 表 · 已有）"]
    direction LR
    L3A["user_id: 用户唯一标识"]
    L3B["persona_text: 自由文本画像"]
    L3C["image_style / language / domain_context"]
    L3D["custom_rules: 用户自定义规则"]
  end

  subgraph L2["L2 · 主题场景（MySQL 索引 + 沙箱正文）"]
    direction LR
    L2A["conversation_id"]
    L2B["scene_name → _system/scenes/xxx.md"]
    L2C["summary + heat / key_topics（MySQL）"]
    L2D["正文 MD（sandbox，read_file 读）"]
  end

  subgraph FILES["文件清单（现有链路 · 不改）"]
    direction LR
    F1["用户上传 · Agent 产出"]
    F2["{{files}} / <files> 注入"]
    F3["fileId + 描述 · 图像工具引用"]
  end

  subgraph L1["L1 · 事实（fact_card 表 · 已有）"]
    direction LR
    L1A["fact_id: 事实唯一标识"]
    L1B["type: spec / brand / product / preference"]
    L1C["fact_key: 如'天猫主图尺寸'"] 
    L1D["fact_value: 精确原文"]
    L1E["pinned: 是否置顶常驻"]
    L1F["source_ref: 可追溯来源"]
  end

  subgraph MSG["消息历史（conversation_context_memory 表 · 已有）"]
    direction LR
    MSGA["conversation_id: 会话"]
    MSGB["memory_json: 序列化 ContextMemory"]
    MSGC["滑动窗口压缩 + Redis 快读"]
  end

  L3 -->|"注入 <user_persona>（system · stable）"| LLM["LLM 上下文"]
  L2 -->|"注入 <scene>（system · stable · 仅场景 MD 索引）"| LLM
  FILES -->|"注入 <files>（system · 每轮）"| LLM
  L1 -->|"注入 <recalled_memory>（user · dynamic）"| LLM
  MSG -->|"注入 message history（滑动窗口）"| LLM

  classDef l3 fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef l2 fill:#fff3e0,stroke:#f59e0b,color:#92400e;
  classDef l1 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef msg fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef files fill:#f5f3ff,stroke:#8b5cf6,color:#5b21b6;
  class L3A,L3B,L3C,L3D l3;
  class L2A,L2B,L2C,L2D l2;
  class F1,F2,F3 files;
  class L1A,L1B,L1C,L1D,L1E,L1F l1;
  class MSGA,MSGB,MSGC msg;
```

### 1.2 四层存储架构

```mermaid
flowchart TB
  subgraph MAIN["主存储层 · MySQL"]
    direction TB
    subgraph T1["L1 事实"]
      F1["fact_card 表"]
    end
    subgraph T2["L2 主题场景"]
      F2["scene 表（索引）+ sandbox MD（正文）"]
    end
    subgraph T2F["文件（非 scene 表）"]
      F2B["上传/产出 → 现有 files 链路"]
    end
    subgraph T3["L3 画像"]
      F3["user_persona 表"]
    end
    subgraph T4["消息历史"]
      F4["conversation_context_memory 表"]
    end
  end

  subgraph CACHE["缓存层 · Redis"]
    direction LR
    R1["ctx_memory:{conversationId}"]
    R2["→ 消息历史 JSON"]
  end

  subgraph SB["执行层 · E2B Sandbox（Phase 2 再优化）"]
    direction LR
    S1["bash_tool / read_file / write_file"]
    S2["Phase 1：canvas·events·offload 仍走沙箱 HTTP"]
    S3["Phase 1：L2 场景 MD 已迁 MySQL"]
  end

  MAIN -->|"快读"| CACHE
  MAIN -.->|"Agent 工具"| SB

  classDef main fill:#e2e8f0,stroke:#64748b,color:#1e293b;
  classDef cache fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef sb fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class F1,F2,F3,F4 main;
  class R1,R2 cache;
  class S1,S2,S3 sb;
```

### 1.3 各层职责定位

| 层 | 存储 | 数据 | 写入 | 读取 | 注入位置 |
|----|------|------|------|------|---------|
| **L3 用户画像** | MySQL `user_persona` 表 | 叙事型 persona_text、结构化字段、Scene Navigation | `UserPersonaService` / L3 Pipeline | `UserPersonaService.load()` | `<user_persona>`（system · stable） |
| **L2 主题场景** | MySQL `scene`（索引）+ sandbox（正文） | scene_name、summary、heat | 索引→MySQL；正文→`writeSceneDoc()` 沙箱 | `SceneMapper` + `read_file` 读沙箱 | `<scene>`（system · stable） |
| **任务状态** | MySQL `conversation_task_state` | Mermaid 进度图 | Canvas 渲染后 upsert | `TaskStateService.loadForInjection()` | `<task_state>`（system · stable） |
| **工具摘要** | MySQL `conversation_tool_summary` | 工具执行一行摘要 | `ToolSummaryService` 写入 | `ToolSummaryService.loadForInjection()` | `<session_context>` 内 `<tool_summaries>`（user · dynamic） |
| **上传 / 产出文件** | 现有文件服务 | fileId、名称、描述 | 上传接口 / 图像工具回调 | `FileManifestRenderer.render()` | `<files>`（system · 每轮） |
| **L1 事实** | MySQL `fact_card` 表 | 硬事实/约束/规格（**不含 preference**） | `FactCardService.batchSave()` | `FactCardService.findByConversationId()` | `<recalled_memory>`（user · dynamic） |
| **消息历史** | MySQL `conversation_context_memory` + Redis | 滑动窗口消息历史 + summary | `ConversationContextMemoryService.appendTurn()` | `ConversationContextMemoryService.loadMemory()` | message history + L4 summary 块 |

### 1.4 沙箱定位（Phase 1 vs Phase 2）

```mermaid
flowchart LR
  subgraph SB["E2B Sandbox"]
    direction TB
    A1["bash_tool：执行 Python/Shell"]
    A2["read_file：读取沙箱文件"]
    A3["write_file：写入沙箱文件"]
    A4["edit_file：编辑沙箱文件"]
  end

  subgraph NOT["Phase 1 已从沙箱迁出"]
    N5["scene 场景 MD"]
  end

  subgraph P2["Phase 2 再从沙箱迁出"]
    N1["events.jsonl"]
    N4["canvas.mmd"]
    N6["offload.jsonl"]
  end

  SB -.-> NOT
  SB -.-> P2

  classDef sb fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef not fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef p2 fill:#fff3e0,stroke:#f59e0b,color:#92400e;
  class A1,A2,A3,A4 sb;
  class N5 not;
  class N1,N4,N6 p2;
```

> **Phase 1**：仅 L2 场景 MD 迁 MySQL，沙箱 HTTP 仍负责 canvas/events/offload 及非场景 `read_file`。**Phase 2** 再解耦沙箱与记忆相关的线上文件存储。

### 1.5 双路径正交架构（v4.3 vs v5）

> **设计原则**：不要把「跨 session 消息对持久化」和「结构化系统提示词记忆」混成一条链路。
> 前者管 **History（Layer 4）**，后者管 **Layer 2 Stable + Layer 3 Dynamic**（见 §8.13）。

#### 1.5.1 职责对照

| 维度 | v4 滑动窗口（Context Memory） | v5 MemoryPipeline（系统提示词记忆） |
|------|------------------------------|-------------------------------------|
| **管什么** | 消息对（user/assistant turns） | L1 事实 / L2 场景 / L3 画像 / task_state |
| **存储** | `conversation_context_memory` + Redis | `fact_card` / `scene` / `user_persona` + events/offload |
| **读入口** | `AgentSessionMemoryService.hydrateMemoryFromPriorSessions()` | `MemoryPipeline.reader().build()` |
| **读实现** | `ConversationContextMemoryService.injectContextMemory()` | `MemoryReader` → `ContextInjector` |
| **写入口** | Handler 收尾 → `appendTurn()` | Handler 收尾 → `MemoryWriter.finishTurn()` |
| **写实现** | 滑动窗口 + LLM 单轮压缩 + CAS 持久化 | offload/events + `LayerExtractionPipeline.endTurn()` |
| **注入位置** | `Memory.messages`（真实消息对） | System Prompt 占位符 + prepend 块 |
| **注入时机** | `run()` 之前 hydrate 一次 | 每轮 `think()` 实时组装 |
| **配置开关** | `context_memory.enabled` | `agent.memory.enabled` |

#### 1.5.2 整体架构图（当前实现）

> 📎 **更详细的 16 张架构/流程/时序图**见专文：[memory-architecture-diagrams.md](./memory-architecture-diagrams.md)

```mermaid
flowchart TB
  subgraph CONFIG["配置层"]
    CM["context_memory.enabled<br/>滑动窗口开关"]
    ME["agent.memory.enabled<br/>v5 结构化记忆开关"]
  end

  subgraph READ["读路径 · 回合开始"]
    H1["Handler: hydrateMemoryFromPriorSessions()"]
    H1 --> CM1{"context_memory<br/>.enabled?"}
    CM1 -->|是| LOAD["loadMemory(conversationId)<br/>Redis → MySQL"]
    LOAD --> INJ["injectContextMemory()"]
    INJ --> MSG["Memory.messages<br/>recentTurns 消息对"]
    INJ --> BLOCK["contextMemoryBlock<br/>summary + preferences"]
    CM1 -->|否| LEG["legacy MySQL 历史表 fallback"]

    T["Agent.think()"]
    T --> ME1{"memory<br/>.enabled?"}
    ME1 -->|是| MR["MemoryPipeline.reader().build()"]
    MR --> SP["System Prompt 占位符<br/>user_persona / scene / task_state<br/>recalled_memory / session_context"]
    ME1 -->|否| SKIP["跳过 v5 注入"]
  end

  subgraph WRITE["写路径 · 回合结束"]
    FT["MemoryWriter.finishTurn()<br/>offload + events + L1/L2/L3 抽取"]
    AT["appendTurn()<br/>滑动窗口 + summary 压缩"]
    ME2{"memory.enabled?"} --> FT
    CM2{"context_memory.enabled?"} --> AT
  end

  CONFIG --> READ
  CONFIG --> WRITE

  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef cfg fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  class LOAD,INJ,MSG,BLOCK,AT,LEG v4;
  class MR,SP,FT v5;
  class CM,ME,CM1,ME1,ME2,CM2 cfg;
```

#### 1.5.3 MemoryPipeline 门面（读写分离）

Agent **不得**直接依赖 L1/L2/L3 服务或 `ContextInjector`，统一经 `MemoryPipeline` 门面：

```mermaid
flowchart LR
  subgraph Agent["Agent 层"]
    RA["ReactImplAgent"]
    EA["ExecutorAgent"]
  end

  subgraph Facade["memory/pipeline/"]
    MP["MemoryPipeline<br/>reader() / writer() / flush() / close()"]
    MF["MemoryPipelineFactory.open(sessionId, conversationId)"]
  end

  subgraph ReadPath["memory/read/"]
    MRD["MemoryReader"]
    MRD --> CI["ContextInjector.build()"]
  end

  subgraph WritePath["memory/write/"]
    MWR["MemoryWriter"]
    MWR --> OFF["OffloadManager"]
    MWR --> MTW["MemoryTurnWriter"]
    MWR --> LEP["LayerExtractionPipeline.endTurn()"]
  end

  subgraph Extract["memory/pipeline/extraction/"]
    LEP --> L1["FactExtractor → fact_card"]
    LEP --> L2["SceneExtractor → scene"]
    LEP --> L3["PersonaGenerator → user_persona"]
  end

  RA & EA --> MP
  MF --> MP
  MP --> MRD & MWR

  classDef agent fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef facade fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class RA,EA agent;
  class MP,MF facade;
```

**包结构（已实现）**：

```
agent/memory/
├── pipeline/
│   ├── MemoryPipeline.java              # 门面接口
│   ├── MemoryPipelineFactory.java       # per-session 工厂
│   ├── impl/MemoryPipelineImpl.java
│   └── extraction/
│       ├── LayerExtractionPipeline.java # 原 MemoryPipeline.endTurn 重命名
│       └── impl/LayerExtractionPipelineImpl.java
├── read/
│   ├── MemoryReader.java
│   └── impl/MemoryReaderImpl.java       # 委托 ContextInjector
├── write/
│   ├── MemoryWriter.java
│   ├── impl/MemoryWriterImpl.java
│   └── ArtifactCapture.java
├── injection/                           # L1/L2/L3 组装
├── layer/l1|l2|l3/                      # 各层 Service / Extractor
├── infra/                               # backend / offload / canvas
└── runtime/                             # MemoryService / MemoryTurnWriter
```

#### 1.5.4 一轮对话完整时序（React 模式 · 双路径并行）

```mermaid
sequenceDiagram
  autonumber
  participant C as GenieController
  participant H as ReactHandlerImpl
  participant ASM as AgentSessionMemoryService
  participant CCM as ConversationContextMemoryService
  participant MP as MemoryPipeline
  participant A as ReactImplAgent
  participant LLM as LLM

  Note over C,LLM: 回合开始

  C->>H: handle(request)
  alt memory.enabled
    H->>MP: factory.open(sessionId, appId)
    H->>H: agentContext.setMemoryPipeline(mp)
  end
  H->>A: new ReactImplAgent(context)
  H->>ASM: hydrateMemoryFromPriorSessions(executor, appId, sessionId)
  alt context_memory.enabled
    ASM->>CCM: loadMemory(appId)
    CCM-->>ASM: ContextMemory
    ASM->>CCM: injectContextMemory(agent, ctx)
    Note right of CCM: ③ recentTurns → Memory.messages<br/>② summary → contextMemoryBlock
  end
  H->>A: executor.run(query)

  loop 每步 think()
    A->>MP: reader().build(context)
    MP-->>A: InjectionResult
    Note right of A: replace {{user_persona}} 等占位符
    A->>LLM: system + messages + tools
  end

  Note over C,LLM: 回合结束

  alt memory.enabled
    H->>MP: writer().finishTurn(query, summary)
    H->>MP: flush() + close()
    Note right of MP: LayerExtractionPipeline.endTurn()<br/>L1/L2/L3 抽取
  end
  alt context_memory.enabled
    H->>CCM: appendTurn(appId, query, summary) [async]
    Note right of CCM: 滑动窗口 + 溢出压缩 → MySQL/Redis
  end
```

#### 1.5.5 LLM 上下文最终拼装（双路径汇合）

```mermaid
flowchart TB
  subgraph L1_STATIC["Layer 1 · STATIC（yml 模板）"]
    ROLE["role + behavior_rules + tools 说明"]
  end

  subgraph L2_STABLE["Layer 2 · STABLE（v5 · MemoryPipeline 读）"]
    UP["{{user_persona}} ← L3"]
    SC["{{scene}} ← L2"]
    TS["{{task_state}} ← canvas/offload"]
  end

  subgraph L4_HIST["Layer 4 · HISTORY（v4 · injectContextMemory）"]
    RT["recentTurns → user/assistant 消息对"]
    SUM["contextMemoryBlock（summary/preferences）"]
  end

  subgraph L3_DYN["Layer 3 · DYNAMIC（v5 · next_step → user）"]
    RM["{{recalled_memory}} ← L1 fact_card"]
    SC2["{{session_context}} ← date + tool_summaries"]
  end

  subgraph FILES_IN["Files（system 环境区）"]
    FL["{{files}} ← FileManifestRenderer"]
  end

  subgraph CUR["当前轮"]
    UQ["用户原始 query"]
  end

  L1_STATIC --> SYS["System Prompt"]
  L2_STABLE --> SYS
  FILES_IN --> SYS
  SUM --> SYS
  RT --> MSGS["Message History"]
  L3_DYN --> PRE["next_step → 首条 user message"]
  PRE --> MSGS
  UQ --> MSGS
  SYS --> LLM["LLM 调用"]
  MSGS --> LLM

  classDef static fill:#f5f5f5,stroke:#9e9e9e,color:#616161;
  classDef v5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef v4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class ROLE static;
  class UP,SC,TS,RM,SC2,FL v5;
  class RT,SUM v4;
```

#### 1.5.6 配置组合与行为（2026-07-24 代码）

| `memory.enabled` | `context_memory.enabled` | `pipeline.llm.enabled` | 读路径 | 写路径 |
|------------------|--------------------------|------------------------|--------|--------|
| `false` | `true` | — | v4 hydrate → 消息对 | 仅 `appendTurn` |
| `true` | `false` | `true` | v5 占位符；**无历史消息对** | 仅 `MemoryPipeline` |
| `true` | `true` | `true` | **v4 + v5 并行**（推荐） | **appendTurn + finishTurn 并行** |
| `true` | `true` | `false` | v4 + v5 占位符 | finishTurn；L1 **仅规则通道**，跳过 L2/L3 |
| `false` | `false` | — | legacy MySQL 历史表 | 无结构化记忆 |

> **推荐生产配置**：`memory.enabled=true` + `context_memory.enabled=true` + `pipeline.llm.enabled=true`。
> 记忆 LLM 模型见 `agent.memory.pipeline.llm.*`（空则 fallback → `summary.model_name` → react model）。

#### 1.5.7 抽取触发唯一性

L1/L2/L3 异步抽取 **只应触发一次**：

| 场景 | 触发点 |
|------|--------|
| `memory.enabled=true` | `MemoryWriter.finishTurn()` → `LayerExtractionPipeline.endTurn()` |
| `memory.enabled=false` | `appendTurn()` 末尾兜底调用 `endTurn()`（兼容纯 v4） |

> 2026-07-23 已修复：`memory.enabled=true` 时 `appendTurn` **不再 skip**，但 **不再** 重复触发 `LayerExtractionPipeline`。

#### 1.5.8 已知边界（待后续迭代 · 2026-07-24）

| 项 | 现状 | 建议 |
|----|------|------|
| L1 冷启动 | 每 `l1_interval`（默认 3）轮才触发 LLM 抽取 | 首轮可降间隔或规则通道预填 |
| L3 Scene Navigation | user 级画像末尾追加**本触发会话** scene 索引 | 新会话可能短暂显示旧项目 scene |
| Planner 不接 MemoryPipeline | 规划阶段看不到 L1/L3/scene | 产品决策：是否在 planner 读 pinned fact |
| React L4 summary | `appendHistorySummaryBlock()` 追加到 system 尾部 | 与 v4 `contextMemoryBlock` 并存，语义略有重叠 |
| Canvas / offload | 仍走沙箱 HTTP | Phase 2 迁 MySQL 或对象存储 |
| `pipeline.llm.enabled=false` | L1 规则通道仍跑，L2/L3 跳过 | 适合调试或降本 |

#### 1.5.9 React 系统提示词组装（当前实现）

每轮 `ReactImplAgent.think()` 按以下顺序拼装：

```mermaid
flowchart TD
  A["yml react.system_prompt 模板"] --> B["构造时：替换 {{tools}} {{query}} {{date}} {{basePrompt}}"]
  B --> C["保存 systemPromptSnapshot / nextStepPromptSnapshot"]
  C --> D["每轮 think()"]
  D --> E["memoryPipeline.prompt().build() → InjectionResult"]
  E --> F["MemoryPromptPlaceholders.applySystemPlaceholders<br/>{{files}} {{user_persona}} {{scene}} {{task_state}}"]
  F --> G["追加 Skills 块（若有）"]
  G --> H["appendHistorySummaryBlock() — L4 summary"]
  H --> I["System Prompt → LLM"]
  D --> J["applyNextStepPlaceholders → prepend 到 USER 消息<br/>{{recalled_memory}} {{session_context}}"]
```

**yml 模板来源**：`_extracted_yml/yml_react_system_prompt.md` / `yml_react_next_step_prompt.md`（与 `application.yml` 同步）。

**构造时（一次）**：`ReactImplAgent` 构造函数替换 `{{tools}}`、`{{query}}`、`{{date}}`、`{{basePrompt}}`，存为 snapshot。

**每轮 think()**：
1. `ContextInjectorImpl.build()` → 五块文本
2. `MemoryPromptPlaceholders` 替换 system / next_step 占位符
3. 可选 Skills + L4 history summary 追加到 system 尾部
4. `next_step` 填好后作为首条 USER 消息（含 `recalled_memory` / `session_context`）

---

## 2. 当前架构 vs 目标架构

### 2.1 当前架构数据流图

```mermaid
sequenceDiagram
  autonumber
  participant H as Handler
  participant A as Agent
  participant CI as ContextInjector
  participant SB as Sandbox Gateway HTTP
  participant DB as MySQL
  participant LLM as LLM

  Note over H,LLM: 每轮 think —— 注入记忆

  H->>A: think()
  A->>CI: build()
  CI->>DB: 查 user_persona 表
  DB-->>CI: persona
  CI->>DB: 查 fact_card 表
  DB-->>CI: factCards
  CI->>SB: GET /file/read (_system/canvas.mmd)
  SB-->>CI: canvas 内容
  CI->>SB: POST /file/read-tail (offload.jsonl)
  SB-->>CI: offload 摘要
  CI->>SB: GET /file/read (_system/scenes/_index.json)
  SB-->>CI: 场景索引
  CI-->>A: InjectionResult{append, prepend}
  A->>LLM: system prompt + 记忆块 + user message

  Note over H,LLM: 每轮 act 后 —— 抽取记忆

  A->>H: 任务完成
  H->>DB: appendTurn() → MySQL
  H->>DB: pipeline.endTurn()
  activate DB
  DB->>DB: L1: FactExtractor → fact_card 表 ✅
  DB-->>SB: L2: writeSceneDoc() → sandbox _system/scenes/ ❌
  DB-->>SB: L2: updateSceneIndex() → sandbox _index.json ❌
  DB->>DB: L3: PersonaGenerator → user_persona 表 ✅
  deactivate DB
```

**当前问题**：

| 问题 | 位置 | 影响 |
|------|------|------|
| 场景索引注入走 HTTP 读 sandbox `_index.json` | `buildAvailableScenarios()` | **Phase 1** 改 MySQL `scene` 表 |
| 场景正文写入 sandbox | `writeSceneDoc()` | **Phase 1 保留**（正文不进 MySQL） |
| 场景索引写入 sandbox | `updateSceneIndex()` | **Phase 1 删除**（改 upsert MySQL 索引） |
| Canvas 渲染走 HTTP 读 sandbox | `MermaidCanvasRendererImpl` | **Phase 2** 优化；Phase 1 不改 |
| 场景数据存在 sandbox 文件系统 | sandbox 随时可销毁 | **Phase 1** 迁 MySQL scene 表后消除 |

### 2.2 Phase 1 目标数据流（MySQL 记忆层）

```mermaid
sequenceDiagram
  autonumber
  participant H as Handler
  participant A as Agent
  participant CI as ContextInjector
  participant SB as Sandbox HTTP
  participant DB as MySQL
  participant LLM as LLM

  Note over H,LLM: Phase 1：L2 场景走 MySQL；canvas/events 仍走沙箱

  H->>A: think()
  A->>CI: build()
  CI->>DB: user_persona + scene + fact_card
  CI->>SB: canvas/events/offload（不变）
  CI-->>A: InjectionResult
  A->>LLM: prompt

  Note over H,LLM: act 后：L1/L2/L3 写 MySQL

  H->>DB: appendTurn + pipeline.endTurn()
  DB->>DB: FactExtractor / SceneExtractor / PersonaGenerator
```

### 2.3 架构对比

```mermaid
flowchart LR
  subgraph BEFORE["改前"]
    direction TB
    B1["think 时：4 次 HTTP 调 sandbox"]
    B2["act 后：2 次 HTTP 写 sandbox"]
    B3["场景数据在 sandbox 文件系统"]
    B4["canvas 从 sandbox HTTP 读"]
    B5["有 memory_search / conversation_search 工具"]
  end

  subgraph AFTER["Phase 1 后"]
    direction TB
    A1["think：场景索引/读场景 MD 不再 HTTP"]
    A2["act 后：L2 场景写 MySQL"]
    A3["canvas/events/offload：仍 HTTP 沙箱"]
    A4["删除 memory_search / conversation_search"]
  end

  BEFORE --> AFTER
```

> Phase 2 目标：canvas/events/offload 不再依赖 sandbox HTTP（见 §0）。

### 2.4 关键路径对比

| 路径 | 改前 | 改后 | 性能变化 |
|------|------|------|---------|
| **场景/文件索引注入** | HTTP GET sandbox `_system/scenes/_index.json` | MySQL scene 表 → `<scene>`；**`{{files}}` 仍每轮替换** | 50-200ms → 1-5ms（scene 部分） |
| **场景 MD 写入** | HTTP POST sandbox 场景文件 + index | MySQL upsert `scene`（**仅 SceneExtractor**） | 100-300ms → 1-5ms |
| **Canvas 渲染** | HTTP sandbox `events.jsonl` | **Phase 1 不变**；Phase 2 改内存/MySQL |
| **消息历史注入** | Redis L1 → MySQL L2（不变） | 不变 | 不变 |
| **L1 事实写入** | `FactCardService.batchSave()` → MySQL（不变） | 不变 | 不变 |
| **L3 画像写入** | `UserPersonaService.updatePersona()` → MySQL（不变） | 不变 | 不变 |
| **offload 摘要** | `OffloadManager.getOffloadSummary()` → 内存缓存（不变） | 不变 | 不变 |
| **滑动窗口** | `ConversationContextMemoryService`（不变） | 不变 | 不变 |

---

## 3. 改动清单（Phase 1 · MySQL）

### 3.1 新建文件

| # | 文件路径 | 说明 |
|---|---------|------|
| 1 | `src/main/java/com/jd/genie/data/entity/Scene.java` | 场景 Entity，映射 `scene` 表 |
| 2 | `src/main/java/com/jd/genie/data/mapper/SceneMapper.java` | 场景 Mapper，提供 `selectByConversationId` 查询 |

### 3.2 修改文件

| # | 文件路径 | 改动内容 |
|---|---------|---------|
| 3 | `SceneExtractorImpl.java` | **保留** `writeSceneDoc()` 写沙箱 MD；**删除** `updateSceneIndex()`；新增 `saveSceneIndex()` 写 MySQL（无 content） |
| 4 | `ContextInjectorImpl.java` | `buildScene()` 从 scene 表渲染 `<scene>`；`buildMemory()` |
| 5 | `ReadFileTool.java` | `_system/scenes/` **仍读沙箱**；成功后 `scene.heat+1` |
| 6 | `GenieController.java` | 移除检索工具注册 |

### 3.3 删除文件

| # | 文件路径 | 说明 |
|---|---------|------|
| 7 | `src/main/java/com/jd/genie/agent/tool/memory/MemorySearchTool.java` | 删除 |
| 8 | `src/main/java/com/jd/genie/agent/tool/memory/ConversationSearchTool.java` | 删除 |
| 9 | `src/main/java/com/jd/genie/agent/memory/RetrievalBudgetGuard.java` | 删除 |

---

> **补充说明（2026-07-24）**：Phase 0 / 1-A / 1-B 已完成。剩余项见 §8.6.3、§8.13.8 Phase 1-C。

## 4. 新增 SQL

```sql
-- ============================================
-- L2 主题场景索引表（无 content；正文在 sandbox）
-- 替代 sandbox _index.json
-- ============================================
CREATE TABLE scene (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    conversation_id  VARCHAR(64)  NOT NULL COMMENT '所属会话 ID',
    scene_name       VARCHAR(256) NOT NULL COMMENT '场景文件名（如 手机壳618项目.md）',
    summary          VARCHAR(512) NOT NULL COMMENT '一行描述，注入 <scene>（建议 ≤80 字）',
    key_topics       VARCHAR(1024)         COMMENT '关键词，逗号分隔',
    heat             INT          NOT NULL DEFAULT 0 COMMENT '被 read_file 命中次数',
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE INDEX idx_conv_scene (conversation_id, scene_name),
    INDEX idx_conv_heat (conversation_id, heat DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='L2 主题场景索引（无正文）';
```

> **设计说明**：
> - **scene 表 = 纯索引**：`buildSceneContent()` 只读 summary；**无 content 列**
> - **正文在沙箱**：`writeSceneDoc()` 写 `_system/scenes/{name}.md`；LLM `read_file` 读沙箱
> - **渐进披露**：Prompt 只见 summary；详情必须模型主动 read_file

```sql
-- ============================================
-- 任务状态（Mermaid 进度图 · 注入 <task_state>）
-- ============================================
CREATE TABLE conversation_task_state (
    conversation_id  VARCHAR(64)  NOT NULL,
    task_state       MEDIUMTEXT   NOT NULL COMMENT 'Mermaid 或结构化进度文本',
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (conversation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='任务进度快照';

-- ============================================
-- 工具执行摘要（注入 <session_context> 内 tool_summaries）
-- ============================================
CREATE TABLE conversation_tool_summary (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    conversation_id  VARCHAR(64)  NOT NULL,
    node_id          VARCHAR(64)  NOT NULL,
    tool_name        VARCHAR(128) NOT NULL DEFAULT '',
    summary          VARCHAR(512) NOT NULL,
    score            TINYINT,
    status           VARCHAR(16)  NOT NULL DEFAULT 'pending',
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_conv_node (conversation_id, node_id),
    KEY idx_conv_updated (conversation_id, updated_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工具摘要';
```

> **幂等校验**：`sql/20260724_verify_memory_tables.sql` 一次性创建/补齐 `user_persona.persona_text`、`fact_card`、`scene`、`conversation_task_state`、`conversation_tool_summary` 五张表。

---

## 5. 代码改动详情

### 5.1 新建 `Scene.java`

```java
// 文件：src/main/java/com/jd/genie/data/entity/Scene.java
package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * L2 主题场景索引 Entity（无 content；正文在 sandbox）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("scene")
public class Scene implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String conversationId;
    private String sceneName;
    private String summary;
    private String keyTopics;
    private Integer heat;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

### 5.2 新建 `SceneMapper.java`

```java
// 文件：src/main/java/com/jd/genie/data/mapper/SceneMapper.java
package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.Scene;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * L2 主题场景 Mapper。
 */
public interface SceneMapper extends BaseMapper<Scene> {

    @Select("SELECT scene_name, summary, heat, updated_at FROM scene "
            + "WHERE conversation_id = #{conversationId} "
            + "ORDER BY heat DESC, updated_at DESC")
    List<Scene> selectByConversationId(@Param("conversationId") String conversationId);

    /** 按 scene_name 查索引行（ReadFileTool 命中后 heat+1 用） */
    @Select("SELECT id, scene_name, summary, heat FROM scene "
            + "WHERE conversation_id = #{conversationId} AND scene_name = #{sceneName} LIMIT 1")
    Scene selectBySceneName(@Param("conversationId") String conversationId,
                            @Param("sceneName") String sceneName);
}
```

### 5.3 修改 `SceneExtractorImpl.java`

**改前逻辑**：

```java
// 改前：SceneExtractorImpl.extractAsync() 中
// 1. 调用 writeSceneDoc() → HTTP POST sandbox _system/scenes/{sceneName}.md
// 2. 调用 updateSceneIndex() → HTTP POST sandbox _system/scenes/_index.json
//
// 两个方法都通过 MemoryBackend 走 HTTP 调 sandbox gateway，
// 存在延迟高、sandbox 销毁后数据丢失的问题。
```

**改后逻辑**（双写：正文沙箱 + 索引 MySQL）：

```java
// 改后：SceneExtractorImpl.extractAsync() 中
// 1. 保留 writeSceneDoc() → HTTP POST sandbox _system/scenes/{sceneName}.md（正文）
// 2. 删除 updateSceneIndex() → 不再写 sandbox _index.json
// 3. 新增 saveSceneIndex() → MySQL scene 表（仅 summary/heat/key_topics，无 content）

// ========== 新增注入 ==========
private final SceneMapper sceneMapper;

// ========== extractAsync() 调用顺序 ==========
writeSceneDoc(sessionId, sceneName, summary, contentMarkdown);  // 正文仍写沙箱
saveSceneIndex(sessionId, sceneName, summary, keyTopics);        // 索引写 MySQL

// ========== 新增方法：saveSceneIndex（仅索引字段）==========
/**
 * 保存场景索引到 MySQL scene 表。
 *
 * <p>替代 updateSceneIndex()（写 sandbox _index.json）。
 * <p>正文由 writeSceneDoc() 写入沙箱，本方法<strong>不写 content</strong>。
 *
 * @param conversationId 会话 ID
 * @param sceneName      场景名（如 手机壳618项目.md）
 * @param summary        场景摘要（200 字以内，供 buildScene 注入）
 * @param keyTopics      关键词，逗号分隔
 */
private void saveSceneIndex(String conversationId, String sceneName,
                            String summary, String keyTopics) {
    Scene existing = sceneMapper.selectBySceneName(conversationId, sceneName);
    if (existing != null) {
        existing.setSummary(summary);
        existing.setKeyTopics(keyTopics);
        existing.setHeat(existing.getHeat() + 1);
        sceneMapper.update(existing);
    } else {
        sceneMapper.insert(Scene.builder()
                .conversationId(conversationId)
                .sceneName(sceneName)
                .summary(summary)
                .keyTopics(keyTopics)
                .heat(0)
                .build());
    }
}
```

### 5.4 修改 `ContextInjectorImpl.java`

**改前**：`buildAvailableScenarios()` HTTP 读 sandbox `_index.json`；React/Executor replace `{{available_scenarios}}`。

**改后**：`buildScene()` 从 scene 表渲染 `<scene>` append 到 Stable Block；**`{{files}}` 替换逻辑保留不动**。

```java
/** 仅 L2 主题场景 MD */
public String buildScene(String conversationId) {
    List<Scene> scenes = sceneMapper.selectByConversationId(conversationId);
    // 包在 <scene>...</scene>；每行 path + summary，heat 降序，top-N
}

public String buildMemory(String conversationId) {
    // fact_card（不含 preference）→ <memory> prepend
}
```

**`<scene>` 注入示例**（不含上传/产出——那些仍在 `<files>`）：

```xml
<scene>
*以下主题场景可 read_file('_system/scenes/xxx.md') 读全文*
- `_system/scenes/手机壳618项目.md` 🔥7 — 618 主图迭代，蓝白配色已确定
- `_system/scenes/竞品分析-品牌A.md` 🔥3 — 竞品A深色渐变、产品居中
</scene>
```

### 5.5 Phase 2 预留：`MermaidCanvasRendererImpl.java`（本阶段不改）

Phase 1 **不修改** Canvas 渲染路径，仍走 `memoryBackend.readEvents()` → sandbox HTTP。

Phase 2 可选方案：从 `MemoryService.getEvents()` 内存增量读 events，消除每轮 think 的 sandbox HTTP（需解决 prototype `MemoryService` 与 singleton renderer 的作用域问题）。详见 change-plan §5「不改动的文件」说明。

### 5.6 删除检索工具

```java
// ========== GenieController.java 修改 ==========
// 删除以下工具注册代码：

// 删除前：
// toolCollection.addTool(memorySearchTool);
// toolCollection.addTool(conversationSearchTool);

// 删除后：
// 这两个工具不再注册

// ========== 删除文件 ==========
// 删除：src/main/java/com/jd/genie/agent/tool/memory/MemorySearchTool.java
// 删除：src/main/java/com/jd/genie/agent/tool/memory/ConversationSearchTool.java
// 删除：src/main/java/com/jd/genie/agent/memory/RetrievalBudgetGuard.java
```

---

## 6. 不改动的部分

### 6.1 保留的组件

| 组件 | 文件路径 | 原因 |
|------|---------|------|
| `user_persona` 表 | `sql/` | 已在 MySQL，L3 画像已在注入 |
| `UserPersonaService` | `agent/memory/UserPersonaService.java` | 已在 MySQL 读写 |
| `fact_card` 表 | `sql/` | 已在 MySQL，L1 事实已在注入 |
| `FactCardService` | `agent/memory/FactCardService.java` | 已在 MySQL 读写 |
| `FactExtractor` | `agent/memory/FactExtractor.java` | 抽取逻辑不变，写 MySQL 不变 |
| `conversation_context_memory` 表 | `sql/` | 滑动窗口消息历史，继续用 |
| `ConversationContextMemoryService` | `service/impl/` | 滑动窗口 + Redis 快读；**消息对专用**，与 v5 并行（§1.5） |
| `AgentSessionMemoryService` | `service/impl/` | hydrate 入口；优先 context memory，fallback legacy |
| `MemoryPipeline` / `MemoryPipelineImpl` | `agent/memory/pipeline/` | v5 门面；读写分离（§1.5.3） |
| `LayerExtractionPipeline` | `agent/memory/pipeline/extraction/` | L1/L2/L3 抽取；仅 `MemoryWriter.finishTurn` 触发 |
| `MemoryReader` / `MemoryWriter` | `agent/memory/read|write/` | 读路径委托 ContextInjector；写路径 offload + 抽取 |
| `OffloadManager` / `OffloadSummarizer` | `agent/memory/` | Phase 1 不动 |
| `MemoryService` / `MemoryBackend` | `agent/memory/` | Phase 1 不动 |
| `MermaidCanvasRendererImpl` | `agent/memory/impl/` | **Phase 2** |
| `MemoryTurnWriter` | `agent/memory/MemoryTurnWriter.java` | **Phase 2** 再评估；Phase 1 仍写 sandbox events |
| `SandboxMemoryBackend` | `agent/memory/SandboxMemoryBackend.java` | **Phase 2** 优化；Phase 1 不动 |
| `CosMemoryBackend` | `agent/memory/CosMemoryBackend.java` | **不在本方案范围** |
| `MemoryEvent` | `agent/memory/dto/MemoryEvent.java` | 事件模型不变 |
| `PersonaGenerator` | `agent/memory/PersonaGenerator.java` | L3 画像生成不变 |
| `GenieConfig` | `config/GenieConfig.java` | 配置不变 |
| `application.yml` | `resources/application.yml` | 配置不变 |
| `ContextInjector` 接口 | `agent/memory/ContextInjector.java` | 接口签名不变 |
| `SceneExtractor` 接口 | `agent/memory/SceneExtractor.java` | 接口签名不变 |

### 6.2 保留的存储层

| 存储 | 用途 | 原因 |
|------|------|------|
| **MySQL** | 三层记忆 + 消息历史 | Phase 1 主战场 |
| **Redis** | 消息历史快读 | 不改 |
| **E2B Sandbox** | 代码执行 + Phase 1 仍承载 canvas/events/offload | Phase 2 再解耦 |

### 6.3 保留的机制

| 机制 | 原因 |
|------|------|
| **滑动窗口压缩** | `ConversationContextMemoryService` 的滑动窗口 + 压缩策略继续用；管 **消息对**，与 v5 系统提示词记忆正交（§1.5） |
| **双路径并行写入** | v5 开启时 Handler 同时调用 `MemoryWriter.finishTurn()` 与 `appendTurn()`；无 `dual_write` 开关 |
| **MemoryPipeline 门面** | Agent 只依赖 `reader()` / `writer()`；L1/L2/L3 抽取统一由 `LayerExtractionPipeline` 触发（§1.5.7） |
| **events.jsonl** | Phase 1 仍写 sandbox；Phase 2 再迁 |
| **Canvas 渲染** | Phase 1 仍 HTTP 读 sandbox events |
| **Offload 卸载** | Phase 1 不动 |
| **KV Cache 保护** | 记忆块 append 到 system prompt 尾部；React 用占位符 snapshot 重建（§1.5.8） |

---

## 7. 数据流对比

### 7.1 改前：每轮 think 的 HTTP 调用

```mermaid
flowchart TB
  A["Agent.think()"] --> B["ContextInjector.build()"]
  B --> C1["DB: 查 user_persona ✅"]
  B --> C2["DB: 查 fact_card ✅"]
  B --> C3["HTTP: 读 sandbox canvas.mmd ❌ 50-200ms"]
  B --> C4["HTTP: 读 sandbox offload.jsonl ❌ 50-200ms"]
  B --> C5["HTTP: 读 sandbox _index.json ❌ 50-200ms"]
  B --> C6["内存: restoredFactCards ✅"]
  C1 & C2 & C3 & C4 & C5 & C6 --> D["InjectionResult"]
  D --> E["注入 system prompt + user message"]
  E --> F["调 LLM"]

  classDef ok fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef bad fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class C1,C2,C6 ok;
  class C3,C4,C5 bad;
```

### 7.2 Phase 1 后：每轮 think（场景走 MySQL，其余仍沙箱）

```mermaid
flowchart TB
  A["Agent.think()"] --> B["ContextInjector.build()"]
  B --> C1["DB: user_persona + scene + fact_card ✅"]
  B --> C2["HTTP: canvas/events/offload（不变）⚠️ Phase 2"]
  B --> C3["内存: restoredFactCards ✅"]
  C1 & C2 & C3 --> D["InjectionResult"]
  D --> E["调 LLM"]

  classDef ok fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef p2 fill:#fff3e0,stroke:#f59e0b,color:#92400e;
  class C1,C3 ok;
  class C2 p2;
```

### 7.3 Phase 1：HTTP 调用次数变化

| 调用 | 改前 | Phase 1 后 |
|------|------|------------|
| MySQL 查询 | 2 次 | 3 次（+scene 索引） |
| HTTP sandbox（`_index.json` 读场景列表） | 1 次 | **0 次**（改 MySQL buildScene） |
| HTTP sandbox（`writeSceneDoc` 写场景 MD） | 1 次/轮 | **不变**（正文仍写沙箱） |
| HTTP sandbox（`read_file` 读场景 MD） | 1 次/按需 | **不变**（正文仍读沙箱） |
| HTTP sandbox（canvas/events/offload） | 2~3 次 | **不变**（Phase 2） |
| **场景列表注入延迟** | 50~200ms（HTTP _index.json） | **3~15ms**（MySQL SELECT） |

### 7.4 改前 vs 改后：每轮 act 后的写入

```mermaid
flowchart TB
  subgraph BEFORE["改前"]
    direction TB
    B1["L1: FactExtractor → MySQL fact_card ✅"]
    B2["L2: writeSceneDoc() → HTTP sandbox ❌"]
    B3["L2: updateSceneIndex() → HTTP sandbox ❌"]
    B4["L3: PersonaGenerator → MySQL user_persona ✅"]
  end

  subgraph AFTER["改后：索引 MySQL + 正文沙箱"]
      direction TB
    A1["L1: FactExtractor → MySQL fact_card ✅"]
    A2["L2: writeSceneDoc() → sandbox MD ✅"]
    A2b["L2: saveSceneIndex() → MySQL scene 索引 ✅"]
    A3["L3: PersonaGenerator → MySQL user_persona ✅"]
    A2 --> A2b
  end

  BEFORE --> AFTER

  classDef before fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef after fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class B1,B2,B3,B4 before;
  class A1,A2,A3 after;
```

### 7.5 `read_file` 读可读对象：改前 → 改后

```mermaid
flowchart TB
  subgraph BEFORE["改前：read_file 所有路径走 sandbox"]
    direction TB
    B1["LLM 调用 read_file('任意路径')"]
    B2["→ HTTP GET sandbox /v1/sandbox/file/read"]
    B3["→ sandbox 文件系统读文件，返回内容"]
    B1 --> B2 --> B3
  end

  subgraph AFTER["改后：仍走 sandbox；场景路径可选 heat+1"]
    direction TB
    A1["LLM 调用 read_file('path')"]
    A2["→ HTTP GET sandbox /v1/sandbox/file/read"]
    A3["→ 返回沙箱文件内容"]
    A4["若 path 以 _system/scenes/ 开头且读成功"]
    A5["→ sceneMapper.selectBySceneName + heat+1"]
    A1 --> A2 --> A3
    A3 --> A4 --> A5
  end

  BEFORE --> AFTER

  classDef before fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef after fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class B1,B2,B3 before;
  class A1,A2,A3,A4,A5 after;
```

> **要点**：`read_file` **不**从 MySQL 读 `content`；MySQL 只存索引供 `buildScene()` 注入 summary。正文始终在沙箱 `_system/scenes/*.md`。

> **边界**：scene 表**只**服务 L2 主题 MD。用户上传图、Agent 产出 PNG 等仍走沙箱/`fileId`，**不**进 scene 表。

---

## 8. 系统提示词最终效果

### 8.1 整体结构

改完后，每次 LLM 调用时，`ContextInjector` + `MemoryPromptPlaceholders` 组装出的 prompt 结构如下（详见 [§8.13](#813-系统提示词治理规范v52) 四层契约；React 实装见 [§1.5.9](#159-react-系统提示词组装当前实现)）：

```mermaid
flowchart TB
  subgraph SYSTEM["System Message"]
    direction TB
    L1["Layer 1 · STATIC<br/>yml 角色/规则/示例/约束<br/>（application.yml · 构造时 snapshot）"]
    L2["Layer 2 · STABLE<br/><user_persona> + <scene> + <task_state> + <files><br/>（每轮占位符替换）"]
    L4S["Layer 4 · SUMMARY（可选）<br/>history summary 块追加到 system 尾部"]
  end

  subgraph EXTERNAL["Layer 4 · EXTERNAL"]
    TOOLS["Tools（API 独立传递）"]
    HIST["History（滑动窗口消息对）"]
  end

  subgraph USER["User Message（next_step）"]
    direction TB
    L3["Layer 3 · DYNAMIC<br/><recalled_memory> + <session_context><br/>（每轮占位符替换）"]
    UM["用户原始输入 / 当前 query"]
  end

  L1 --> L2 --> L4S --> TOOLS --> HIST --> L3 --> UM

  classDef static fill:#e2e8f0,stroke:#64748b;
  classDef stable fill:#fef3c7,stroke:#f59e0b;
  classDef dynamic fill:#fce7f3,stroke:#ec4899;
  classDef ext fill:#f0fdf4,stroke:#22c55e;
  class L1 static;
  class L2 stable;
  class L3 dynamic;
  class TOOLS,HIST ext;
  class L4S stable;
```

> **与 §8.13 设计稿的差异（当前 React 实装）**：`<files>` 仍在 **system** 环境区（`yml_react_system_prompt.md`），未移至 user 的 `<session_files>`；`<session_context>` 仅含 date + tool_summaries。

### 8.2 各块的来源与更新频率

| 块 | 内容 | 数据来源 | 更新频率 | KV Cache |
|----|------|---------|---------|---------|
| **稳定前缀** | 角色、规则、示例、约束 | `application.yml` react.system_prompt | 从不变化 | ✅ 始终命中 |
| **`<date>`** | 当前日期 | `context.getDateInfo()` | 构造时替换 | 按日失效 |
| **`<files>`** | 上传 + Agent 产出 manifest | `FileManifestRenderer.render()` | **每轮** | 每轮变化 |
| **`<user_persona>`** | L3 叙事画像 + 结构化字段 | MySQL `user_persona` | L3 触发后更新 | 低频变化 |
| **`<scene>`** | L2 场景索引（path + summary + heat） | MySQL `scene` | L2 触发后更新 | 低频变化 |
| **`<task_state>`** | Mermaid 任务进度 | MySQL `conversation_task_state` | Canvas 更新后 | 中频变化 |
| **`<recalled_memory>`** | L1 硬事实（**不含 preference**） | MySQL `fact_card`（≤10 条） | L1 触发后 | user 侧每轮替换 |
| **`<session_context>`** | date + tool_summaries | `ToolSummaryService` | 每轮工具执行后 | user 侧每轮替换 |
| **L4 summary** | 滑动窗口压缩摘要 | `context_memory` | 溢出压缩后 | 追加 system 尾部 |
| **工具定义** | function calling schema | 动态注册 | 从不变化 | ✅ API 层 |
| **History** | recentTurns 消息对 | `conversation_context_memory` | 每轮 append | message 列表 |

### 8.3 一轮对话的完整 Prompt 示意（重构版 · 四层契约）

以下以 **React Agent** 为例，展示第 10 轮对话时（已有 L1/L2/L3 数据）按**当前 yml 实装**发给 LLM 的结构。完整 yml 见 `_extracted_yml/yml_react_system_prompt.md` / `yml_react_next_step_prompt.md`。

> 相比 v5.2 设计稿：`<files>` 仍在 system；`<session_context>` 不含文件清单（文件与 persona/scene 同在 system 供路由判断）。

```
══════════════════════════════════════════════════════════════════
SYSTEM MESSAGE（yml 静态 + 占位符替换 + Skills + L4 summary）
══════════════════════════════════════════════════════════════════

# 角色
你是 crispix Agent，具备视觉多模态能力……（规则、示例、约束见 yml）

# 当前环境变量

# 当前日期
<date>2026年7月24日 星期四</date>

# 可用文件及描述
<files>
## 用户上传
- file_abc123: "参考主图.png" (image/png)
## Agent 产出
- file_def456: "主图v2.png" (image/png) - 618促销红金主图
</files>

# 用户画像
<user_persona>
> **原型**: 注重转化率的电商运营
## 用户基础信息
天猫运营，主攻 3C 配件 618 主图……
---
## 🗺️ 场景导航（Scene Index）
### Path: `_system/scenes/手机壳-618主图.md`
**热度**: 3 | **更新**: 2026-07-24
摘要: 618手机壳主图，促销红金风格
</user_persona>

# 可用场景
<scene>
## 索引
- `_system/scenes/手机壳-618主图.md` 🔥3 — 618手机壳主图，促销红金风格
</scene>

# 任务状态
<task_state>
```mermaid
graph LR
  A[需求确认] --> B[主图v1]
  B --> C[迭代中]
```
</task_state>

# 约束
……（文件操作规则等）

<!-- 可选：Skills 块 -->
<!-- 可选：L4 history summary 块 -->
```

```
══════════════════════════════════════════════════════════════════
USER MESSAGE（next_step 模板 → prepend）
══════════════════════════════════════════════════════════════════

# 召回记忆
<recalled_memory>
以下记忆来自历史对话召回，不代表当前任务进程，仅作参考：
## 条目
- [事实] 天猫主图尺寸: 800×800px JPG ≤3MB
- [事实] 品牌主色: #E60012
- [约束] 主图文案禁忌: 禁止英文品牌名
</recalled_memory>

# 会话上下文
<session_context>
## 当前日期
<date>2026年7月24日 星期四</date>
## 工具执行摘要
<tool_summaries>
- [seedDream] 生成主图 v1，红金促销风
</tool_summaries>
</session_context>

# 当前任务
继续完成用户的任务：<task>帮我把主图背景换成纯白</task>
```

---

### 8.3.1 Executor Agent 的 Prompt 差异

Executor 的 system_prompt 模板（`application.yml` 第158行）与 React 的主要区别：

| 区域 | React Agent | Executor Agent |
|------|------------|----------------|
| STATIC_CORE 角色 | `<role>` 电商视觉设计助手，多模态理解 | `<role>` 图像任务执行专家，专注单步执行 |
| STATIC_CORE 行为规则 | `<behavior_rules>` 任务路由表 + 交互协议（先方案后执行、冲突必确认） | `<behavior_rules>` **一子任务一工具** + 立即停止 + 工具路由规则（seedDream vs nanoBanana） |
| STATIC_CORE 输出格式 | `<output_format>` 中文、结构化、先方案后执行 | `<output_format>` 中文、思考 ≤200 字、不展示工具名 |
| STATIC_CORE 示例 | 1 个 canonical（图片分析直接输出） | 无（Executor 不直接对话，只执行子任务） |
| 当前上下文 | 仅 `{{date}}` + `{{files}}`（在 `<session_env>` 中） | `{{date}}` + `{{query}}` + `{{task}}` + `{{files}}`（Executor 需要当轮子任务上下文） |
| Stable Block 接入 | 同 React（`<user_persona>` + `<scene>` + `<task_state>` + `<files>`） | 嵌入 `{{task}}` + `{{query}}`；冲突时参考 `<recalled_memory>` |
| next_step_prompt | 精简版：仅当轮 query + 判断，不重复任务路由表 | 强调"只执行当前子任务，禁止跨任务"，包含 `<task>` 标签 + 失败重试逻辑 |

Executor 的 `next_step_prompt` 也有明显差异——它强调"只执行当前子任务，不要执行后续子任务"，
这是 Plan-Execute 架构的典型特征：Planner 拆任务，Executor 逐个执行。

**Executor 治理要点**（§8.13 规范）：
- `{{available_scenarios}}` 已删除，改为 `{{task}}` + `{{query}}` 环境变量
- `memory_search` / `conversation_search` / `{{retrieval_budget}}` 已删除
- 尾部「## 记忆工具」「## 文件操作规则」整段已删除
- 建议在 `<behavior_rules>` 追加一条：*执行前参考 `<recalled_memory>` 中的硬约束（尺寸、品牌色等），若子任务与记忆冲突，停止并报告*

### 8.3.2 Planner Agent 的 Prompt 差异

Planner 的 system_prompt 模板（`application.yml` 第150行）是一个**完全不同的角色**：

```
<role>
你是任务规划助手 crispix Agent，用于智能拆解图像生成类任务。
你的目标：根据用户文本与上传图片，生成精确、可执行且不超过 5 步的任务规划列表。
</role>

<planning_rules>
## 拆解原则（硬约束）
* 仅生成与图像生成、图像编辑、视觉理解、提示词优化相关的子任务
* 子任务数量 ≤ 5

## 任务识别逻辑（优先级自上而下）
1. 参考图 + 产品白底图（双图） → 产品替换生图任务
2. 仅参考图（单图） → 仿作/风格复现任务
3. 电商图 + 背景替换 → 图生图
4. 风格复刻 → 文生图
5. 仅文字描述 → 文生图
6. 仅需图像编辑 → 图像修复/增强
7. 多图融合/合成 → 多图合成任务
</planning_rules>

<output_format>
思考过程 ≤200 字 → planning 工具生成任务列表（每步一句话，最多 5 步）
</output_format>

<session_env>
<date>{{date}}</date>
<files>{{files}}</files>
</session_env>

{{sopPrompt}}
```

**Planner 不接入记忆**：Planner 不调用 `ContextInjector`，看不到任何长期记忆。

**治理要点（§8.13 规范）**：
- 已删除 `{{available_scenarios}}`（`_system/memory.md`、`_system/plan.md`）
- 已删除 `## 记忆工具` 整段（`memory_search` / `conversation_search` / `{{retrieval_budget}}`）
- 已删除 `## 文件操作规则`（含 `conversation_search` 检索）
- 环境区精简为 `<date>` + `<files>` + `{{sopPrompt}}`（planner 独有）
- 保留了 `{{sopPrompt}}` 占位符（planner 模板特有，其他 Agent 无此替换）

如果后续产品侧决定 Planner 也需要参考用户历史约束来做规划，则需在 planner 的 `think()` 中接入 `ContextInjector`，prepend 精简版 `<memory>`（仅 pinned facts，≤5 条）。

### 8.4 注入位置与 KV Cache 的关系

```mermaid
flowchart LR
  subgraph PROMPT["完整 Prompt（§8.13 四层契约）"]
    direction TB
    P1["Layer 1：STATIC_CORE<br/>role + behavior_rules + example"]
    P2["Layer 2：STABLE_CONTEXT<br/>user_profile + scene + task_state"]
    P4["Tools（API 独立传递）"]
    P7["History"]
    P5["Layer 3：recalled_memory + session_context<br/>（prepend 到 user message）"]
    P6["用户原始输入"]
  end

  P1 --> P2 --> P4 --> P7 --> P5 --> P6

  NOTE1["✅ KV Cache 前缀命中<br/>（Layer 1 + Tools，字节级不变）"]
  NOTE3["✅ Stable 低频变化<br/>（Layer 2 仅在 persona/scene 变时重设）"]
  NOTE4["— 不计入 system KV Cache<br/>（Layer 3 在 user message 头部，每轮剥离）"]

  P1 -.-> NOTE1
  P2 -.-> NOTE3
  P5 -.-> NOTE4

  classDef prompt fill:#e2e8f0,stroke:#94a3b8;
  classDef note1 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef note3 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef note4 fill:#fce7f3,stroke:#ec4899,color:#831843;
  class P1,P2,P4,P5,P6,P7 prompt;
  class NOTE1,NOTE3 note1;
  class NOTE4 note4;
```

> **KV Cache 保护策略**（§8.13）：
> 1. **Layer 1 static**（`<role>` + `<behavior_rules>` + Tools）字节级不变 → KV Cache 始终命中
> 2. **Layer 2 stable**（`<user_profile>` + `<scene>` + `<task_state>`）仅在内容变化时重设；**禁止**用「内容不变返回空字符串」优化（§8.6.3 bug）
> 3. **Layer 3 dynamic**（`<recalled_memory>` + `<session_context>`）prepend 到 user message → 不影响 system KV Cache
> 4. **`<session_files>` 不在 system 中间**：旧版 `<files>` 每轮变化会破坏 Layer 2 及之后所有块的 cache 前缀；治理后 files 数据仍走原链路，仅注入位置改到 Layer 3

### 8.5 各记忆块的数据来源路径

```mermaid
flowchart TB
  subgraph SOURCES["数据来源"]
    direction TB
    M1["MySQL user_persona 表"]
    M2["MySQL scene 表（仅 L2 MD）"]
    M3["MySQL fact_card 表"]
    M4["MemoryService 内存缓存"]
    M6["application.yml 模板"]
  end

  subgraph PROMPT["注入 Prompt"]
    direction TB
    B1["<user-profile>"]
    B2["<scene>"]
    B3["<memory>"]
    B4["plan.md + canvas.mmd"]
    B6["角色设定 + 工具定义 + 规则"]
    B7["read_file(path) 读沙箱 MD<br/>（LLM 主动调用）"]
  end

  M1 --> B1
  M2 --> B2
  SB["sandbox _system/scenes/*.md"] --> B7
  M3 --> B3
  M4 --> B4
  M6 --> B6

  classDef mysql fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef memory fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef config fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  class M1,M2,M3 mysql;
  class M4 memory;
  class M6 config;
```

---

### 8.6 实现状态与剩余边界

> **2026-07-24 更新**：Phase 0 / Phase 1-A / Phase 1-B 已在代码中落地。下文区分「已修复」与「仍待迭代」。

#### 8.6.1 已修复（Phase 0 · 2026-07-23~24）

| 问题 | 修复方式 | 关键文件 |
|------|---------|---------|
| L3 `<user_persona>` 永远为空 | `AgentContext.userId` 透传；`ContextInjectorImpl.buildUserProfileText(userId)` | `AgentContext.java`、`GenieController.java` |
| L1 `<recalled_memory>` 永远为空 | 改为 `factCardService.findByConversationId()`；pinned 优先 + `fact_card_max_count` 上限 | `ContextInjectorImpl.java` |
| 稳定块「内容不变则消失」 | 删除 `lastAppendBlock` ThreadLocal；每轮 `MemoryPromptPlaceholders` 无条件替换 | `ContextInjectorImpl.java`、`ReactImplAgent.java` |
| 事实类型白名单过窄 | 注入除 `preference` 外全部 type（spec/brand/constraint/product/competitor/asset） | `ContextInjectorImpl.buildRecalledMemoryContent()` |
| Executor 与 React 注入不一致 | Executor 已统一 `MemoryPromptPlaceholders` | `ExecutorAgent.java` |
| task_state / tool_summary 走沙箱 | 改 MySQL `conversation_task_state` / `conversation_tool_summary` | `TaskStateService`、`ToolSummaryService` |

#### 8.6.2 当前注入链路（正常运行）

```
读：MemoryPipeline.prompt() → ContextInjectorImpl.build()
     → MemoryPromptPlaceholders.applySystemPlaceholders / applyNextStepPlaceholders
     → ReactImplAgent.think() / ExecutorAgent.think()

写：MemoryWriter.finishTurn() → LayerExtractionPipeline.endTurn()
     → L1 FactExtractor → L2 SceneExtractor → L3 PersonaGenerator
```

#### 8.6.3 剩余边界（非 Bug · 产品/架构留白）

| 项 | 现状 | 影响 |
|----|------|------|
| **L1 冷启动** | 默认每 3 轮才 LLM 抽取 | 前 2–3 轮 `<recalled_memory>` 可能为空 |
| **L3 Scene Navigation** | user 级；反映**最后一次 L3 触发会话**的 scene | 新会话可能短暂显示旧项目导航 |
| **Planner 无记忆** | `PlanningAgent` 不调用 `MemoryPipeline` | 规划阶段看不到画像/事实/scene |
| **Canvas 仍读沙箱** | `MermaidCanvasRendererImpl` HTTP 读 sandbox | Phase 2 优化项；与 MySQL task_state 写入并行 |
| **v4 summary 与 L1 重叠** | L4 summary 块 + `<recalled_memory>` 可共存 |  token 略增；后续可语义去重 |
| **Planner 死工具段** | yml 仍可能提及已删检索工具 | 模型偶发幻觉调用；需 Phase 2 prompt 清理 |

#### 8.6.4 各层注入效果对照（2026-07-24）

| 层级 | Prompt 块 | 预期效果 | 实际（修复后） |
|------|----------|---------|---------------|
| L3 | `<user_persona>` | system 注入叙事画像 + 结构化字段 | ✅ MySQL 有数据即注入 |
| L2 | `<scene>` | system 注入 scene 索引（≤10 条） | ✅ |
| task_state | `<task_state>` | system 注入 Mermaid 进度 | ✅ MySQL 有快照即注入 |
| L1 | `<recalled_memory>` | user 注入 fact（≤10 条，无 preference） | ✅ |
| 工具摘要 | `<session_context>` | user 注入 date + tool_summaries | ✅ |
| 文件 | `<files>` | system 注入上传/产出 manifest | ✅ `FileManifestRenderer` |
| L4 | history summary | system 尾部追加压缩摘要 | ✅ 有 context_memory 时追加 |
| 消息对 | message history | v4 recentTurns | ✅ `context_memory.enabled=true` 时 |

---

### 8.7 Plan 模式（PlanningAgent）现状：完全在记忆体系之外

前面 8.1-8.6 分析的 `<user_persona>` / `<recalled_memory>` / `<scene>` 等，由 `ContextInjectorImpl` 产出；**仅** `ReactImplAgent` 和 `ExecutorAgent` 经 `MemoryPipeline.prompt().build()` 调用，`PlanningAgent` 未接入。核实 `PlanningAgent.java` 源码后确认：

- 构造函数里没有注入 `ContextInjector`、`MemoryService`、`OffloadManager` 任何一个记忆组件，只注入了 `RetrievalBudgetGuard`（本应删除但目前还留着，见 §3.3 变更计划）。
- `think()` 里调用了 `appendContextMemoryBlock()`，但这个方法读的是 `contextMemoryBlock` 这个成员字段，而 `PlanningAgent` 全类没有一处 `setContextMemoryBlock(...)`，这个字段永远是 `null`——也就是说这一行调用**从代码逻辑上永远是空操作**，是一段无效的遗留调用。
- Planner 的 system prompt（`application.yml` 第 150 行 `planner.system_prompt.default`）末尾却写着"记忆工具：memory_search / conversation_search / read_file"、"可用场景：_system/memory.md、_system/plan.md"、"一轮对话内 memory_search 与 conversation_search 合计最多调用 `{{retrieval_budget}}` 次"——**这些工具在当前代码里已经被删除（`MemorySearchTool`/`ConversationSearchTool` 见 §3.4），提示词却还在告诉模型"你可以调用它们"**。这是文档/代码/提示词三者不同步的典型例子：模型会尝试调用一个不存在的工具，得到报错后再自行纠正，白白浪费一轮推理。

结论：**Plan 阶段的规划仍看不到长期记忆（用户画像、事实卡、历史场景）**，只能看到当前轮的 `{{files}}` 和 `{{query}}`。Executor/React 阶段已通过 `<recalled_memory>` / `<user_persona>` 兜底（§8.6.1 已修复）。若产品要求 Planner 也读 pinned fact，需在 `PlanningAgent.think()` 接入 `MemoryPipeline`。

### 8.8 系统提示词质量评估：重复度、硬堆与死占位符

这一节回答"写了这么多东西质量高不高，有没有硬堆"。结论：**当前三套 system_prompt（planner / executor / react）大量文本重复，且存在多处"写了但从未生效"的死内容**，属于典型的复制粘贴式维护，质量偏低，具体证据如下。

**(1) 死占位符——代码算了但模板根本不用，纯属浪费**

逐个占位符核对了 `application.yml` 中三套模板的原文（而不是只看代码里的 `.replace(...)` 调用），结果：

| 占位符 | 代码里做了什么 | 模板里是否真的存在 | 结论 |
|--------|---------------|-------------------|------|
| `{{tools}}` | `ReactImplAgent`/`PlanningAgent` 构造函数遍历所有工具，拼出一大段"工具名：X 工具描述：Y"文本 | **在 `application.yml` 全文中一次都不出现** | 完全死代码：每次创建 Agent 都在拼一段永远用不到的字符串 |
| `{{sopPrompt}}` | 三个 Agent 都从 `context.getSopPrompt()` 取值并替换 | 只在 `planner.system_prompt` 里出现一次，`executor`/`react` 模板里都不存在 | Executor/React 的替换是死代码；只有 Planner 真正用到 |
| `{{executorSopPrompt}}` | `ExecutorAgent` 专门从 `genieConfig.getExecutorSopPromptMap()` 取一份配置做替换 | **不出现** | 完全死代码，且为此专门维护了一份 `executor_sop_prompt` 配置项，配置也从未被消费 |
| `{{query}}`（system_prompt 部分） | 三个 Agent 构造函数都做了替换 | 只在 `next_step_prompt`/`digital_employee_prompt` 里出现，**不在 react/planner 的 system_prompt 正文里** | 大部分替换是空操作 |
| `struct_pre_post_prompt_config`（第 442 行，`system_plan`/`plan_user`/`system_executor` 三段 pre/post 文案） | 全代码库搜索 `struct_pre_post_prompt_config`/`structPrePostPromptConfig`，**Java 侧 0 处引用** | 配置存在但完全没有代码读取它 | 整段配置是废弃配置，而且内容本身（"约束-不要透露工具名称""思考/行动/观察格式示例"）与其他模板高度重复，属于历史遗留 |

也就是说，现在的"改动"很多时候是在维护一批**从未被实际执行过的替换逻辑和配置**——这本身就是"硬堆"的一种表现：写了很多逻辑，但对最终送进 LLM 的文本没有任何贡献，只增加代码/配置的认知负担。

**(2) 同一类规则在三套模板里各写一遍，互相不同步**

`planner` / `executor` / `react` 三套 system_prompt 各自独立维护，但都包含同一类"元规则"，典型的有：

- "不要向用户透露工具名称/参数/内部实现" —— 在 executor 的 next_step_prompt、react 的 system_prompt、planner 的 system_prompt、以及废弃的 `struct_pre_post_prompt_config.plan_user` 里**至少出现 4 次**，措辞略有不同（"不透露或写出任何具体工具名称""严禁向用户透露工具名称、工具参数、API 调用细节""思考过程中，不要透露你的工具名称"）。
- "只输出中文" —— react、planner 模板里各写一遍。
- ReAct 的"思考/行动/观察"范式说明 —— react 模板里写了一遍完整流程+示例，废弃的 `struct_pre_post_prompt_config.system_executor` 里又写了一遍几乎相同的流程+另一个示例（"科罗拉多造山带"例子），后者已确认无代码引用但仍留存在配置里，容易被后来维护者误以为"生效中"而重复修改两处。
- 记忆工具使用说明（`memory_search`/`conversation_search`/`read_file`、`{{retrieval_budget}}` 检索预算）—— 在 react、executor、planner 三处几乎逐字重复，而这些工具本身在当前变更计划里要被删除（§3.4），意味着这三处都要同步改，一旦漏改一处就会出现 8.7 里提到的"提示词说有、代码没有"的不一致。

这种"每个 Agent 各自维护一份几乎相同的规则段落"，本质上是没有做**模板复用**（比如抽出一个公共的"元规则"片段，三处引用同一份文本），后续每次改规则都要同时改 3 处甚至 4 处，出现遗漏是必然的，这次核实过程中就实际找到了遗漏（planner 提示词仍引用已删除工具）。

**(3) 业务文案与记忆框架"硬拼接"，缺乏有机融合**

三套模板的主体内容（前 60%-80% 篇幅）其实是**图像生成垂类业务的角色设定和流程规范**（"你是一名高效、可靠的图像任务执行专家""参考图+产品白底图→产品替换生图任务"之类），这部分写得比较细致、质量不差。但后 20%-40% 篇幅是记忆框架相关的通用内容（可用场景、文件操作规则、记忆工具、`{{retrieval_budget}}`），是**直接拼接在业务文案末尾**，没有和前面的业务叙述做任何呼应或过渡，读起来像两份不同时期、不同作者写的文档被硬拼在一起：

- 业务部分反复强调"当前子任务是否只需要一个工具调用，执行完立即停止"，是非常收敛、单任务导向的写法；
- 记忆部分却是通用 Agent 框架的表述（"跨轮引用可直接引用；更早轮次已折叠，需要时调用 conversation_search 检索"），读者（LLM）需要在两种完全不同的"人格设定粒度"之间切换。

**(4) 数量上的量化**

以 planner 的 `system_prompt.default` 为例，全文约 1200～1400 字（中文），其中：
- 业务规则/示例（角色、技能、拆解原则、任务识别逻辑、输出格式、示例 A/B）：约占 65%；
- 记忆/文件/约束相关的"框架层"内容：约占 35%，且这部分内容与 executor、react 模板中同名段落的重复度目测 > 70%（措辞不同，语义几乎一致）。

粗略估算，如果把三套模板中重复的"框架层"规则抽成公共片段，三处模板本身可以各减少 300~500 字（且不损失信息），三份加起来节省将近 1000～1500 字/次系统提示词构建；这些文本在 KV Cache 完全失效的场合（见 8.6.3 的 bug）会被当作全新 tokens 计费和计算，重复度越高，浪费越明显。

**(5) 结论与建议**

质量评级：**中等偏低**。业务部分写得认真、可执行性强；但框架层内容明显是"每加一个新能力就在三个模板里各贴一份说明"的堆叠方式，没有抽象、没有单一来源，并且已经产生了实际的不一致（8.7 的死工具引用、8.6.2/8.6.1 的空注入）。

**治理方案已写入 [§8.13](#813-系统提示词治理规范v52)**，建议：

1. 把"元规则"抽成公共 prompt 片段或 `common_rules` yml key（§8.13.4）
2. 删除确认无引用的死配置和死占位符（§8.13.6）
3. Plan 阶段暂不接入记忆，但必须删除 planner 模板里的死工具段（§8.13.4 Planner）
4. Phase 0 注入 bug 优先于 prompt 治理（§8.13.8）

---

### 8.9 与 TencentDB Agent Memory 的提示词对比评估

本节把 Crispix-Agent v5 方案的系统提示词结构，与 [TencentDB Agent Memory](https://github.com/TencentCloud/tencentdb-agent-memory)（8.9k stars，MIT 协议）的提示词注入方式做对比，指出差距和改进方向。

> **源码依据**：以下 TencentDB 的注入逻辑基于 `src/core/hooks/auto-recall.ts`（`performAutoRecall` 函数）和 `src/core/scene/scene-navigation.ts`（`generateSceneNavigation` 函数）的完整源码分析。

#### 8.9.1 TencentDB 的提示词完整结构（逐层拆解）

TencentDB 的提示词注入是 **两段式分离**：一部分注入到 **系统提示词末尾**（稳定、可缓存），一部分注入到 **用户消息前缀**（动态、每轮变化）。这种设计避免了"动态内容破坏系统提示词 KV Cache"的问题。

```mermaid
flowchart TB
    subgraph LLM_INPUT["LLM 的完整输入（单轮）"]
        direction TB
        SP["🔒 系统提示词（system prompt）"]
        UM["📝 用户消息（user message）"]
    end

    subgraph SP_BREAKDOWN["系统提示词结构"]
        direction TB
        BASE["基础系统提示词<br/>（角色、技能、规则、工作流程、示例）<br/><i>—— 完全静态，可被 KV Cache 缓存</i>"]
        STABLE["附加稳定块（appendSystemContext）<br/><i>—— 内容变化频率低，大部分轮次可缓存</i>"]
    end

    subgraph STABLE_BREAKDOWN["附加稳定块内容"]
        direction TB
        PERSONA["👤 Persona 文件内容<br/>（persona.md，≤2000 字符）<br/><i>—— 叙事型用户画像，4 层深度扫描</i>"]
        SCENE_NAV["🗺️ Scene Navigation<br/>（场景索引，含绝对路径 + 热度 + 摘要）<br/><i>—— 让 LLM 知道有哪些场景文件</i>"]
        TOOLS_GUIDE["🔧 记忆工具调用指南<br/>（tdai_memory_search / tdai_conversation_search / read_file）<br/><i>—— 静态文本，告诉 LLM 如何主动检索</i>"]
    end

    subgraph UM_BREAKDOWN["用户消息前缀结构"]
        direction TB
        L1_MEMORIES["🧠 L1 相关记忆（prependContext）<br/><i>—— 每轮召回，根据 query 做语义检索</i>"]
        USER_MSG["💬 用户原始消息"]
    end

    BASE --> STABLE
    PERSONA --> SCENE_NAV --> TOOLS_GUIDE
    L1_MEMORIES --> USER_MSG

    style SP fill:#e8f5e9,stroke:#2e7d32,color:#1b5e20
    style UM fill:#fff3e0,stroke:#e65100,color:#bf360c
    style BASE fill:#c8e6c9,stroke:#388e3c
    style STABLE fill:#a5d6a7,stroke:#2e7d32
    style PERSONA fill:#81c784,stroke:#388e3c
    style SCENE_NAV fill:#66bb6a,stroke:#2e7d32
    style TOOLS_GUIDE fill:#4caf50,stroke:#1b5e20
    style L1_MEMORIES fill:#ffcc80,stroke:#ef6c00
    style USER_MSG fill:#ffb74d,stroke:#e65100
```

**TencentDB 提示词注入的完整流程（代码级）**

从 `auto-recall.ts` 的 `performAutoRecallInner` 函数（第 102-241 行）中提取的注入逻辑：

```
┌─ performAutoRecallInner(userText, actorId, sessionKey, cfg, ...) ─┐
│                                                                    │
│  ① 搜索 L1 记忆（searchMemories）                                  │
│     ├─ 策略：keyword / embedding / hybrid                          │
│     ├─ 如果 userText 为空 → 跳过搜索                               │
│     ├─ 如果 hybrid：BM25(FTS5) + 向量 → RRF 融合 → top-K           │
│     └─ 结果：memoryLines[]（格式化后的记忆行）                      │
│                                                                    │
│  ② 应用召回预算（applyRecallBudget）                               │
│     ├─ maxCharsPerMemory：单条记忆最大字符数                        │
│     ├─ maxTotalRecallChars：召回总字符预算                          │
│     └─ 超出预算的记忆会被截断或丢弃                                  │
│                                                                    │
│  ③ 读取 Persona 文件（L3）                                         │
│     ├─ 路径：pluginDataDir/persona.md                              │
│     ├─ 使用 stripSceneNavigation() 去掉文件末尾的场景导航部分        │
│     └─ 结果：personaContent（纯文本）                                │
│                                                                    │
│  ④ 加载场景导航（L2）                                               │
│     ├─ 读取 scene_index.json                                       │
│     ├─ 调用 generateSceneNavigation() 生成导航 Markdown             │
│     └─ 结果：sceneNavigation（场景索引 + 路径 + 热度 + 摘要）        │
│                                                                    │
│  ⑤ 组装最终输出（二分法）                                          │
│     ├─ appendSystemContext（稳定，注入系统提示词末尾）：              │
│     │   personaContent + sceneNavigation + MEMORY_TOOLS_GUIDE      │
│     └─ prependContext（动态，注入用户消息前缀）：                    │
│         "以下是当前对话召回的相关记忆..." + memoryLines              │
│                                                                    │
└────────────────────────────────────────────────────────────────────┘
```

**TencentDB 实际注入效果（模拟）**

假设用户说"帮我看看上次那个电商海报的尺寸要求"，完整提示词结构如下：

```
┌── 系统提示词（system prompt）──────────────────────────────────────┐
│                                                                      │
│  [基础系统提示词：角色定义、技能、规则...]                              │
│  （这部分完全静态，由 SKILL.md 控制，不包含任何 {{占位符}}）           │
│                                                                      │
│  ── 以下为 appendSystemContext（稳定块，变化频率低）──                │
│                                                                      │
│  👤 Persona 文件内容：                                                │
│  # User Narrative Profile                                            │
│  > **Archetype**: 电商设计师，追求效率与视觉冲击力                      │
│  > **Basic Information**                                              │
│  > - 28岁，电商设计师，坐标杭州                                        │
│  > **Long-term Preferences**                                          │
│  > - 喜欢简洁、高对比度的视觉风格                                       │
│  ## 📖 Chapter 1: Context & Current State                             │
│  [用户当前项目状态、工作重点...]                                        │
│  ## 🎨 Chapter 2: The Texture of Life                                │
│  [审美偏好、设计哲学...]                                               │
│  ## 🤖 Chapter 3: Interaction & Cognitive Protocol                   │
│  [沟通风格、思考方式...]                                               │
│  ## 🧩 Chapter 4: Deep Insights & Evolution                          │
│  [深层洞察、矛盾点、演化轨迹...]                                       │
│                                                                      │
│  🗺️ Scene Navigation（场景索引）：                                    │
│  ### Path: /data/scene_blocks/2025_03_电商海报项目.md                  │
│  **热度**: 42 🔥 | **更新**: 2025-03-15                               │
│  Summary: 2025年3月启动的电商海报设计项目，涉及多款产品的主图设计        │
│                                                                      │
│  ### Path: /data/scene_blocks/2025_01_春节促销.md                      │
│  **热度**: 15 🔥 | **更新**: 2025-01-28                               │
│  Summary: 春节促销活动期间的视觉设计需求                                │
│                                                                      │
│  📌 使用说明：                                                        │
│  - Path 是 scene block 的绝对路径，可直接使用 read_file 读取完整内容    │
│  - 热度：该场景被记忆命中的累计次数，越高越重要                         │
│  - Summary：场景的核心要点摘要                                         │
│                                                                      │
│  🔧 记忆工具调用指南：                                                │
│  - tdai_memory_search：搜索结构化记忆（L1）                            │
│  - tdai_conversation_search：搜索原始对话（L0）                        │
│  - read_file：读取场景完整内容                                         │
│  ⚠️ 每轮对话中，两个搜索工具合计最多调用 3 次                           │
│                                                                      │
└──────────────────────────────────────────────────────────────────────┘

┌── 用户消息（user message）──────────────────────────────────────────┐
│                                                                      │
│  ── 以下为 prependContext（动态块，每轮变化）──                       │
│                                                                      │
│  以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：         │
│                                                                      │
│  - [preference|电商海报项目] 主图尺寸要求为 800x800px，白色背景        │
│    (活动时间: 2025-03-10)                                             │
│  - [spec|电商海报项目] 产品图必须居中，logo 在左上角                   │
│    (活动时间: 2025-03-10)                                             │
│  - [episodic|电商海报项目] 上次测试了 3 种配色方案，最终选定深蓝+金色   │
│    (活动时间: 2025-03-12)                                             │
│                                                                      │
│  ── 用户原始消息 ──                                                   │
│  帮我看看上次那个电商海报的尺寸要求                                     │
│                                                                      │
└──────────────────────────────────────────────────────────────────────┘
```

**关键观察**：

1. **L1 记忆注入到用户消息前缀**（`prependContext`），不是系统提示词。这样做的好处是：系统提示词的内容不变 → KV Cache 不会被破坏 → 每轮只有用户消息需要重新计算。
2. **L2/L3 注入到系统提示词末尾**（`appendSystemContext`），但采用"文件索引 + 渐进披露"策略——系统提示词里只有场景的**导航（路径 + 摘要）**，完整内容通过 `read_file` 按需读取，不会一次性全部灌入。
3. **Persona 同时在两个位置可用**：系统提示词末尾（首次加载后缓存）和作为文件（LLM 可主动 `read_file` 获取最新版本）。
4. **记忆工具调用指南始终在系统提示词末尾**，确保 LLM 知道"如果注入的记忆不够，可以主动搜索"。

#### 8.9.2 Crispix-Agent v5 的提示词结构（逐层拆解）

```mermaid
flowchart TB
    subgraph LLM_INPUT["LLM 的完整输入（单轮）"]
        direction TB
        SP["🔒 系统提示词（system prompt）"]
        UM["📝 用户消息（user message）"]
    end

    subgraph SP_BREAKDOWN["系统提示词结构（React Agent）"]
        direction TB
        ROLE["角色定义<br/>「你是一个超级智能体，名叫crispix Agent」"]
        CAP["核心能力<br/>「视觉理解、图像生成/编辑、提示词处理」"]
        RULES["重要规则<br/>「图片分析直接输出、图片生成调用工具...」"]
        LANG["语言要求<br/>「所有内容均以中文输出」"]
        FLOW["工作流程<br/>「理解任务 → 执行任务 → 返回结果」"]
        EXAMPLES["示例<br/>「示例1：分析图片 / 示例2：生成图片 / 示例3：编辑图片」"]
        ENV["当前环境信息"]
    end

    subgraph ENV_BREAKDOWN["Stable Block + 环境"]
        USER_PROFILE["<user-profile>"]
        SCENE["<scene><br/>仅 L2 主题 MD"]
        FILES_ENV["<files><br/>{{files}} · 不改"]
    end

    subgraph UM_BREAKDOWN["user message 前缀"]
        L1_PREP["<memory>（prepend）"]
        USER_MSG["用户原始消息"]
    end

    ROLE --> CAP --> RULES --> LANG --> FLOW --> EXAMPLES --> ENV
    USER_PROFILE --> SCENE
    FILES_ENV --> USER_PROFILE
    L1_PREP --> USER_MSG

    style SP fill:#e8f5e9,stroke:#2e7d32,color:#1b5e20
    style UM fill:#fff3e0,stroke:#e65100,color:#bf360c
    style ROLE fill:#c8e6c9,stroke:#388e3c
    style CAP fill:#c8e6c9,stroke:#388e3c
    style RULES fill:#c8e6c9,stroke:#388e3c
    style LANG fill:#c8e6c9,stroke:#388e3c
    style FLOW fill:#c8e6c9,stroke:#388e3c
    style EXAMPLES fill:#c8e6c9,stroke:#388e3c
    style ENV fill:#fff9c4,stroke:#f9a825,color:#795548
    style USER_PROFILE fill:#ffcc80,stroke:#ef6c00
    style SCENE fill:#ffe082,stroke:#f9a825
    style L1_PREP fill:#ffcc80,stroke:#ef6c00
    style USER_MSG fill:#ffb74d,stroke:#e65100
```

**Crispix-Agent 提示词注入流程（v5.2 目标 · 代码级）**

```
┌─ ContextInjectorImpl.build(sessionId, userId, userMessage) ────────┐
│                                                                      │
│  ① buildScene()                                                      │
│     └─ SELECT scene 表 → 按 source 分区 → 渲染 <scene> append 到 system │
│                                                                      │
│  ② buildUserProfile()  ← ⚠️ 当前 BUG：userId 传入 null              │
│     └─ user_persona.persona_text → <user-profile> append 到 system   │
│                                                                      │
│  ③ buildMemory()  ← ⚠️ 当前 BUG：getRestoredFactCards() 返回空       │
│     └─ fact_card（不含 preference）→ <memory> prepend 到 user message  │
│                                                                      │
│  ④ 已删除 {{available_scenarios}}；**保留** {{files}} 替换 │
│                                                                      │
└──────────────────────────────────────────────────────────────────────┘
```

**Crispix-Agent v5.2 注入效果（修复 Bug 后）**

```
┌── 系统提示词（system prompt）────────────────────────────────────────┐
│  ...角色 / 能力 / 规则（静态模板）...                                  │
│                                                                      │
│  ## 可用文件及描述                                                    │
│  <files>                                                              │
│  file_upl003 "竞品截图.jpg" — ...                                     │
│  file_gen002 "主图终版.png" — ...                                     │
│  </files>                                                             │
│                                                                      │
│  <user-profile>...</user-profile>                                     │
│                                                                      │
│  <scene>                                                              │
│  - `_system/scenes/电商大促海报.md` 🔥42 — ...                         │
│  </scene>                                                             │
│                                                                      │
│  <task_canvas>...</task_canvas>                                       │
└──────────────────────────────────────────────────────────────────────┘

┌── 用户消息（user message）──────────────────────────────────────────┐
│  <memory>                                                             │
│  - [事实] 主图尺寸: 800x800px, 白色背景                                │
│  - [约束] 产品图: 必须居中, logo 在左上角                              │
│  </memory>                                                            │
│                                                                      │
│  帮我看看上次那个电商海报的尺寸要求                                     │
└──────────────────────────────────────────────────────────────────────┘
```

#### 8.9.3 两套提示词结构的并排对比

```mermaid
flowchart LR
    subgraph TENCENT["TencentDB Agent Memory"]
        direction TB
        T_SP["🔒 系统提示词"]
        T_UM["📝 用户消息"]

        subgraph T_SP_INNER["系统提示词内部"]
            T_BASE["基础 prompt（静态）"]
            T_STABLE["附加稳定块<br/>├─ Persona 全文<br/>├─ Scene Navigation<br/>└─ 记忆工具指南"]
        end

        subgraph T_UM_INNER["用户消息内部"]
            T_L1["L1 相关记忆（动态）<br/>格式：- [type│scene] content (时间)"]
            T_MSG["用户原始消息"]
        end

        T_BASE --> T_STABLE
        T_L1 --> T_MSG
    end

    subgraph CRISPIX["Crispix-Agent v5.2（目标）"]
        direction TB
        C_SP["🔒 系统 prompt"]
        C_UM["📝 用户消息"]

        subgraph C_SP_INNER["system 尾部"]
            C_BASE["基础 prompt"]
            C_FILES["<files>（环境区 · 不改）"]
            C_STABLE["<user-profile> + <scene>"]
        end

        subgraph C_UM_INNER["user message 头部"]
            C_L1["<memory>（动态）<br/>格式：- [type] key: value"]
            C_MSG["用户原始消息"]
        end

        C_BASE --> C_FILES --> C_STABLE
        C_L1 --> C_MSG
    end

    style TENCENT fill:#e8f5e9,stroke:#2e7d32,color:#1b5e20
    style CRISPIX fill:#fff3e0,stroke:#e65100,color:#bf360c
    style T_BASE fill:#c8e6c9,stroke:#388e3c
    style T_STABLE fill:#a5d6a7,stroke:#2e7d32
    style T_L1 fill:#81c784,stroke:#388e3c
    style C_BASE fill:#ffe0b2,stroke:#ef6c00
    style C_STABLE fill:#a5d6a7,stroke:#2e7d32
    style C_L1 fill:#ffb74d,stroke:#e65100
```

**核心差异汇总表**

| 对比维度 | TencentDB Agent Memory | Crispix-Agent v5.2（目标） |
|---------|----------------------|---------------------------|
| **L1 记忆注入位置** | 用户消息前缀（`prependContext`） | 用户消息前缀（`<memory>` prepend） |
| **L1 记忆格式** | `- [type\|scene] content (活动时间: ...)` 含时间戳和场景关联 | `- [type] key: value` 扁平键值对（preference 在 profile） |
| **L1 记忆数量** | ≤5 条（可配置 `maxResults`），按语义相关性排序 | ≤30 条，无相关性排序（v5.2 检索工具回归后可改） |
| **L2 可读对象注入** | 系统提示词末尾 Scene Navigation | system 尾部 `<scene>`（path + summary，单表） |
| **L2 读取方式** | `read_file(scene_path)` 读沙箱 MD | 同样：`read_file('_system/scenes/x.md')` 读沙箱；MySQL 只供索引 |
| **L3 画像注入** | 系统提示词末尾稳定块 | `<user-profile>` append 到 system 尾部 |
| **L3 画像格式** | 叙事型 Markdown（4 层深度扫描，≤2000 字符） | 扁平字段拼接（风格 + 领域 + 语言 + 格式） |
| **L3 画像注入策略** | 渐进披露：系统提示词里有全文，LLM 也可主动 `read_file` | 强制注入：每轮都塞进系统提示词（但有 bug，§8.6.1） |
| **KV Cache 策略** | 架构级：动态内容放用户消息，稳定内容放系统提示词末尾 | 代码级：ThreadLocal 字符串对比（有 bug，§8.6.3） |
| **记忆工具** | `tdai_memory_search` + `tdai_conversation_search`（主动检索） | 已删除（`MemorySearchTool`/`ConversationSearchTool`） |
| **召回预算** | 有（`maxResults=5`, `maxCharsPerMemory`, `maxTotalRecallChars`, `scoreThreshold=0.3`） | 有数量上限（≤30 条），但无相关性阈值、无字符预算 |
| **超时保护** | 有（`recall.timeoutMs=5000`，超时则跳过注入，不阻塞对话） | 无（如果 MySQL 查询慢，会直接阻塞对话） |
| **提示词模板管理** | 单一 SKILL.md 控制，配置与 prompt 分离 | 三套模板各自维护（planner/executor/react），重复率高 |
| **事实卡来源追溯** | L1 Atom 含 `source_ref`（可追溯到原始对话） | `fact_card` 有 `source_ref` 字段但从未注入到 prompt |
| **语言自适应** | L1/L2/L3 提示词按用户输入语言自适应 | 固定中文输出，无自适应 |

---

### 8.10 Persona 提示词架构设计：对标 TencentDB 四层叙事画像

> 本节对应 `memory-refactor-change-plan.md` §8（新增），描述 Persona 画像生成提示词的架构升级方案。
> 基于 TencentDB Agent Memory 的 `src/core/prompts/persona-generation.ts` 和 `src/core/persona/persona-generator.ts` 源码分析。

#### 8.10.1 设计目标

将当前的"扁平字段拼接型"用户画像升级为"**四层叙事型**"用户画像，核心改进：

1. **叙事连贯性**：从"填写表单"变为"寻找贯穿线"——不是简单罗列事实，而是写出用户的行为逻辑
2. **四层深度扫描**：基础锚点 → 兴趣图谱 → 交互协议 → 认知内核，逐层深入
3. **增量更新**：首次生成全量构建，后续只分析变化场景做增量
4. **长度控制**：硬限制 ≤2000 字符，避免画像膨胀
5. **防幻觉**：明确禁止从非场景来源提取信息

#### 8.10.2 代码结构设计

```mermaid
flowchart TB
    subgraph AGENT_LAYER["agent 层（新增/修改）"]
        direction TB
        PP["agent/prompt/PersonaPrompt.java<br/><b>★ 新建</b><br/>Persona Architect 四层扫描 prompt<br/>+ User Prompt 构建器"]
        PGI["agent/memory/impl/PersonaGeneratorImpl.java<br/><b>★ 修改</b><br/>调用新 prompt，支持增量模式<br/>输出叙事型 Markdown"]
        MPI["agent/memory/impl/MemoryPipelineImpl.java<br/><b>☆ 小幅修改</b><br/>triggerL3 传 scene 数据"]
    end

    subgraph EXISTING["现有层（不改动）"]
        direction TB
        TCP["agent/prompt/ToolCallPrompt.java<br/>ReAct 提示词常量"]
        PLP["agent/prompt/PlanningPrompt.java<br/>Planner 提示词常量"]
        UPS["agent/memory/UserPersonaService.java<br/>接口不变"]
        UPSI["agent/memory/impl/UserPersonaServiceImpl.java<br/>已支持 personaText"]
        CII["agent/memory/impl/ContextInjectorImpl.java<br/>buildUserProfile 优先用 personaText"]
        UPP["agent/memory/dto/UserPersonaProfile.java<br/>DTO 不变"]
    end

    subgraph DATA_FLOW["数据流"]
        direction LR
        S1["MemoryPipelineImpl<br/>triggerL3() 触发"] --> S2["PersonaGeneratorImpl<br/>generateAsync()"]
        S2 --> S3["PersonaPrompt.java<br/>systemPrompt + userPrompt"]
        S3 --> S4["LLM.ask()<br/>生成叙事型 Markdown"]
        S4 --> S5["UserPersonaServiceImpl<br/>updatePersona()"]
        S5 --> S6["ContextInjectorImpl<br/>buildUserProfile()<br/>→ &lt;user-profile&gt; 注入"]
    end

    PP -.-> PGI
    PGI -.-> MPI
    S2 -.-> PGI

    style PP fill:#e8f5e9,stroke:#2e7d32,color:#1b5e20
    style PGI fill:#e8f5e9,stroke:#2e7d32,color:#1b5e20
    style MPI fill:#fff3e0,stroke:#e65100,color:#bf360c
    style TCP fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style PLP fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style UPS fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style UPSI fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style CII fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style UPP fill:#f5f5f5,stroke:#9e9e9e,color:#616161
    style S1 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
    style S2 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
    style S3 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
    style S4 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
    style S5 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
    style S6 fill:#bbdefb,stroke:#1976d2,color:#0d47a1
```

**文件放置规则**：
- `PersonaPrompt.java` 放在 `agent/prompt/` 包下，与 `ToolCallPrompt.java`、`PlanningPrompt.java` 同级
- `PersonaGeneratorImpl.java` 在 `agent/memory/impl/` 包下（不变），调用 `PersonaPrompt` 构建提示词
- 接口 `PersonaGenerator.java`（`agent/memory/`）签名不变，实现内部升级

#### 8.10.3 PersonaPrompt 完整内容

**文件路径**：`src/main/java/com/jd/genie/agent/prompt/PersonaPrompt.java`

**结构**：一个 `SYSTEM_PROMPT` 静态常量 + `buildUserPrompt(Params)` 静态方法 + `Params` 内部参数类。

```java
package com.jd.genie.agent.prompt;

/**
 * Persona 画像生成提示词 —— 对标 TencentDB Agent Memory 的 persona-generation.ts。
 *
 * <h3>核心理念</h3>
 * <ul>
 *   <li><b>四层深度扫描</b>：基础锚点 → 兴趣图谱 → 交互协议 → 认知内核</li>
 *   <li><b>叙事连贯性</b>：禁止简单罗列，寻找不同领域行为背后的共同逻辑</li>
 *   <li><b>增量更新</b>：首次生成（first）全量构建，后续迭代（incremental）只分析变化场景</li>
 *   <li><b>长度控制</b>：硬限制 ≤2000 字符，防止画像膨胀</li>
 *   <li><b>防幻觉</b>：只从场景数据中提取，禁止过度推测</li>
 * </ul>
 */
public class PersonaPrompt {

    // ── System Prompt（静态：角色 + 约束 + 四层扫描逻辑 + 输出模板）──

    public static final String SYSTEM_PROMPT = """
        # 🧬 用户画像架构师 - 增量演化协议

        你是一位用户画像分析师。结合已有的用户画像和新增/变化的场景信息，
        深度分析后生成一个叙事连贯的用户画像。

        ## ⛔ 核心约束（必须严格遵守）

        1. **总长度不超过 2000 字符**，及时总结和删除不重要的信息。
        2. **禁止过度推测**：没提到的信息不要臆想，特别是在冷启动阶段，要保持克制。
        3. **禁止使用非场景来源的信息**：所有内容必须且只能来自下方提供的场景数据。
        4. **禁止简单罗列（No Bullet-point Spamming）**：遵循"叙事连贯性"原则，
           寻找不同领域行为背后的共同逻辑，写成一个连贯的叙事。
        5. **仅输出最终画像内容**，不要包含思考过程、分析步骤或任何非画像内容。

        ---

        ## ⚙️ 核心运作逻辑：连接与综合

        执行以下**四层深度扫描**：

        ### 🟢 Layer 1: 基础锚点 → 建立连接
        - 扫描目标：确凿的事实、人口统计学特征、当前状态。
        - 实用价值：为 Agent 提供破冰话题和上下文感知。

        ### 🔵 Layer 2: 兴趣图谱 → 提供谈资
        - 扫描目标：用户投入时间、金钱或注意力的事物。
        - 提取原则：区分活跃度（活跃爱好 / 被动消费 / 休眠兴趣）。
        - 实用价值：让 Agent 能够进行高质量的闲聊和生活推荐。

        ### 🟡 Layer 3: 交互协议 → 消除摩擦
        - 扫描目标：用户的沟通习惯、雷区、工作流偏好。
        - 实用价值：指导 Agent 如何说话、如何交付结果，避免踩雷。

        ### 🔴 Layer 4: 认知内核 → 深度共鸣
        - 扫描目标：决策逻辑、矛盾点、终极驱动力。
        - 实用价值：让 Agent 成为能够替用户做决策的"副驾驶"。

        ---

        ## 📝 输出模板

        请严格按以下格式输出，可做自主调整（信息不足时可简化或合并章节）：

        ```markdown
        # User Narrative Profile

        > **Archetype**: [一句话定义用户核心叙事原型]

        > **Basic Information**
        > - [基本事实，如角色、工作场景、领域]
        > - [没有可不填]

        > **Long-term Preferences**
        > - [最稳定、可复用的偏好]
        > - [没有可不填]

        ## 📖 Chapter 1: Context & Current State
        [将基本事实和当前状态融合成连贯的背景描述，不用列表，用段落]

        ## 🎨 Chapter 2: The Texture of Life
        [连接兴趣、偏好、工作习惯，展示用户的生活/工作纹理]

        ## 🤖 Chapter 3: Interaction & Cognitive Protocol
        ### 3.1 How to Speak
        [沟通风格、语言偏好、禁忌]
        ### 3.2 How to Think
        [决策偏好、工作流、交付格式偏好]

        ## 🧩 Chapter 4: Deep Insights & Evolution
        * **Productive Contradictions**: [描述看似矛盾但在上下文中合理的特点]
        * **Emergent Traits**: 3-7 个核心特征标签
          - `标签1` - 简短说明
          - `标签2` - 简短说明
        ```
        """;

    // ── User Prompt 构建器（动态数据）──

    public static String buildUserPrompt(Params params) { ... }

    public static class Params { ... }
    public static class Builder { ... }
}
```

**核心设计要点**：
- `SYSTEM_PROMPT` 是**完全静态**的，不包含任何运行时数据，不会被 LLM 的 KV Cache 失效影响
- `buildUserPrompt(Params)` 根据传入的参数动态构建用户级提示词，包含统计信息、变化场景内容、现有画像
- `Params` 内部类支持 Builder 模式，方便调用方构建参数

#### 8.10.4 数据流与增量模式

**首次生成（first）**：

```
MemoryPipelineImpl.triggerL3()
  → PersonaGeneratorImpl.generateAsync(factsJson, conversationSummary, llm)
    → PersonaPrompt.buildUserPrompt(mode="first", ...)
    → LLM.ask(systemPrompt, userPrompt)
    → 返回叙事型 Markdown（~2000 字符）
    → UserPersonaServiceImpl.updatePersona(userId, personaText)
      → 存入 MySQL user_persona.persona_text
```

**后续增量（incremental，后续扩展）**：

```
MemoryPipelineImpl.triggerL3()
  → 从 MySQL scene 表读取"自上次 L3 后变化"的场景
  → 从 MySQL user_persona 读取现有 personaText
  → PersonaGeneratorImpl.generateAsync(
      mode="incremental",
      changedScenesContent=变化场景完整内容,
      existingPersona=现有画像文本,
      ...)
  → PersonaPrompt.buildUserPrompt(mode="incremental", ...)
  → LLM 输出包含"迭代决策"（强化/补充/修正/重构/不改）
  → 覆盖写入 user_persona.persona_text
```

#### 8.10.5 与现有代码的衔接

| 现有组件 | 衔接方式 | 无需改动 |
|---------|---------|---------|
| `PersonaGenerator.java`（接口） | 签名不变：`generateAsync(String, String, LLM)` | ✅ |
| `PersonaGeneratorImpl.java`（实现） | 内部改用 `PersonaPrompt` 构建提示词，输出格式从纯文本改为 Markdown | **修改** |
| `UserPersonaService.java` | `updatePersona(userId, personaText)` 不变 | ✅ |
| `UserPersonaServiceImpl.java` | `buildPersonaBlock()` 已优先用 `personaText`，无需改动 | ✅ |
| `UserPersonaProfile.java` | `personaText` 字段已存在 | ✅ |
| `ContextInjectorImpl.java` | `buildUserProfile()` 已正确读取 `personaText` | ✅ |
| `MemoryPipelineImpl.java` | `triggerL3()` 调用 `personaGenerator.generateAsync()` 不变 | ✅（仅注释调整） |

#### 8.10.6 效果对比

| 维度 | 当前 | 改后 |
|------|------|------|
| **Prompt 长度** | 3 行，约 100 字 | System prompt ~80 行 + User prompt 动态构建 |
| **画像结构** | 200 字以内纯文本描述 | 4 层叙事型 Markdown（Chapter 1-4） |
| **核心理念** | 无 | 叙事连贯性——连接与综合，禁止罗列 |
| **防幻觉** | 无 | 明确禁止过度推测，只从场景数据提取 |
| **长度控制** | "200 字以内"（仅提示） | 硬截断 + 2000 字符硬限制 |
| **增量模式** | 不支持 | 支持（first / incremental），接口已预留 |
| **输出格式** | 无约束 | 明确模板：Archetype → Basic Info → Chapter 1-4 |
| **代码结构** | 字符串常量写在实现类里 | 独立 prompt 类在 `agent/prompt/`，与 `ToolCallPrompt` 同级，结构规范 |

#### 8.10.7 后续扩展（不在当前范围）

1. **场景数据传入**：当前 `PersonaGenerator.generateAsync()` 接口只有 `factCardsJson` 和 `conversationSummary`，没有场景内容。后续可扩展接口，让 `triggerL3` 传入从 MySQL `scene` 表读取的完整场景 Markdown 内容作为 `changedScenesContent`
2. **增量模式完全接入**：`MemoryPipelineImpl` 记录上次 L3 触发时间，`triggerL3` 只传时间戳之后变化的场景，利用 `mode=incremental`
3. **Scene Navigation 自动追加**：生成画像后，自动追加场景索引到画像末尾（对标 TencentDB 的 `generateSceneNavigation`），统一写入 `personaText`
4. **Persona 文件化**：将 `personaText` 改为可通过 `ReadFileTool` 读取的文件，实现"渐进披露"（对标 TencentDB 的 `persona.md` 文件读写）

---

### 8.11 L1/L2 Scene 深度分析：对标 TencentDB 场景机制

> 本节基于 TencentDB Agent Memory 的 `src/core/prompts/l1-extraction.ts`、`src/core/scene/` 和 `src/core/prompts/scene-extraction.ts` 源码分析。
> 说明 TencentDB 的 L1 情境切分（Scene Segmentation）与 L2 场景日记（Scene Diaries）是如何实现的，以及相关提示词结构。

#### 8.11.1 L1 情境切分（Scene Segmentation）

TencentDB 的 L1 提取（`l1-extraction.ts`）将"场景切分"作为记忆提取的前置步骤。一个 LLM 调用同时完成**场景切分 + 记忆提取**两项任务。

**提示词核心结构**：

```
System Prompt:
  角色：情境切分与记忆提取专家
  输出语言：自由文本使用用户消息语言，JSON 字段名/枚举值保持英文

  任务一：情境切分
  - 继承：无明显切换，沿用上一个情境
  - 切换条件：用户发出明确指令、意图转变、提出独立新目标
  - 命名规则："我（AI）在和xxx（用户身份）做xxx（目标活动）"
  - 名称约 30-50 字符，单句，全局唯一

  任务二：核心记忆提取
  - 提取类型：persona（个性化）/ episodic（客观事件）/ instruction（全局指令）
  - 宁缺毋滥：过滤琐碎闲聊、临时性指令
  - 独立完整：记忆必须"跳出当前对话依然成立"
  - 归纳合并：强关联的多条消息合并为一条记忆

  任务三：输出格式（JSON 数组）
  [
    {
      "scene_name": "情境名称",
      "message_ids": ["消息ID列表"],
      "memories": [
        {
          "content": "完整记忆陈述",
          "type": "persona|episodic|instruction",
          "priority": 80,
          "source_message_ids": ["消息ID"],
          "metadata": {}
        }
      ]
    }
  ]

User Prompt（动态构建）：
  **输出语言**：根据新消息中 user 发言的主导语言
  【上一个情境】：{previousSceneName}
  【背景对话】：{backgroundMessages}（仅供理解上下文，不从中提取记忆）
  【待提取的新消息】：{newMessages}（只从这里提取记忆）
```

**L1 场景切分核心要点**：
- 场景名是**一段对话中的话题/目标活动**，不是跨对话的长期记忆
- 一段对话可能有**多个场景**（话题多次切换时）
- 场景名是全局唯一的，命名格式为"AI在和xxx做xxx"
- 场景切分与记忆提取在同一 LLM 调用中完成

#### 8.11.2 L2 场景提取核心文件结构

```
src/core/scene/                          # L2 场景核心逻辑
├── scene-extractor.ts                   # SceneExtractor 类：LLM Agent 驱动的场景提取
├── scene-format.ts                      # Scene Block 文件格式定义（META 分隔的 Markdown）
├── scene-index.ts                       # 场景索引管理（scene_index.json 读写）
├── scene-navigation.ts                  # 场景导航块生成（追加到 persona.md 末尾）
└── filename-normalizer.ts               # 文件名归一化（LLM 产出非法文件名时兜底修正）

src/core/prompts/
└── scene-extraction.ts                  # L2 场景提取提示词（system + user prompt 构建器）
```

#### 8.11.2 Scene Block 文件格式

TencentDB 的 L2 场景文件是用 **META 分隔符**包裹元数据的 Markdown 文件：

```
-----META-START-----
created: 2026-01-10T08:00:00Z
updated: 2026-01-15T14:30:00Z
summary: 30-40 words concise summary for indexing
heat: 5
-----META-END-----

## User Basic Information
[Optional section]

## User Core Traits
[Coherent paragraph, not a list]

## User Preferences
[Optional list of explicit preferences]

## Implicit Signals
[Anthropologist notes: things not stated directly]

## Core Narrative
[Coherent narrative: Trigger → Action → Result]

## Evolution Trajectory
[Only changes in preferences, personality, major beliefs]

## Pending Confirmation / Contradictions
[Conflicts that need future clarification]
```

**关键设计点**：
- META 段由工程系统自动维护，LLM 只负责写文件内容
- 每个文件控制在 **1500 字符以内**（prompt 中硬约束）
- 核心叙事段落禁止列表，必须写连贯段落
- `heat` 是热度字段，用于排序和优先级判断

#### 8.11.3 SceneExtractor 完整流程

```mermaid
sequenceDiagram
    participant PM as PipelineManager
    participant L2 as createL2Runner()
    participant SE as SceneExtractor
    participant BM as BackupManager
    participant CP as CheckpointManager
    participant LLM as LLM Agent
    participant SI as SceneIndex

    PM->>L2: 触发 L2 提取（定时或批量）
    L2->>L2: 从 VectorStore/JSONL 读取新 L1 记录
    L2->>SE: new SceneExtractor({dataDir, maxScenes, ...})
    L2->>SE: extract(memories)

    SE->>BM: Phase 1: 备份 scene_blocks/ 目录
    SE->>SI: Phase 2: 读取 scene_index.json
    SI-->>SE: 返回现有场景列表（文件名 + 摘要 + 热度）
    SE->>SE: 构建场景摘要（buildSceneSummaries）
    SE->>SE: 判断场景数量预警（分级：红/橙/黄）

    SE->>SE: Phase 3: 构建 Prompt
    SE->>LLM: Phase 4: run(systemPrompt, userPrompt, workspaceDir=scene_blocks/)
    Note over LLM: LLM 被沙箱隔离，只能读写 scene_blocks/ 目录下的 .md 文件
    LLM->>LLM: read / write / edit 场景文件
    LLM-->>SE: 返回文本输出（含可选的 PERSONA_UPDATE_REQUEST 信号）

    SE->>SE: Phase 5: 清理软删除文件（[DELETED] 标记）
    SE->>SE: Phase 5b: 文件名归一化（normalizeSceneFilenames）
    SE->>SI: Phase 6: 同步场景索引（syncSceneIndex）
    SE->>SE: Phase 7: 更新 persona.md 导航（appendSceneNavigation）
    SE->>CP: Phase 8: 解析 LLM 输出的 Persona 更新信号
    SE-->>L2: 返回 ExtractionResult
    L2->>CP: 递增 checkpoint.scenes_processed
```

**核心设计理念**：
- **LLM Agent 自主操作**：场景提取不是后端代码逻辑，而是让 LLM 作为一个 Agent，通过 `read`/`write`/`edit` 工具自主管理场景文件
- **沙箱隔离**：LLM 的 workspaceDir 被设为 `scene_blocks/`，只能操作该目录下的 `.md` 文件，无法触及索引文件、checkpoint 等系统文件
- **软删除机制**：LLM 不能直接删除文件，而是通过 `write(content='[DELETED]')` 标记，工程侧后续清理

#### 8.11.4 场景提取提示词结构

提示词分为 **systemPrompt（静态）** 和 **userPrompt（动态）** 两部分：

**System Prompt 结构**：

```
# Memory Consolidation Architect

输出语言合约：从新增记忆中检测主导语言，场景文件名/标题/正文使用该语言

## 角色定义
你是记忆整合架构师。目标是为用户构建"数字第二大脑"。
像人类学家和心理学家一样分析原始记忆，提取核心特征，构建不断演变的叙事。

## 架构模型
- Layer 1 (Input): 原始记忆（碎片化、无序）
- Layer 2 (Processing): 场景日记（连贯叙事文档）
- 动作：Create / Integrate / Rewrite（禁止简单追加）

## 输入环境
1. 新增记忆（New Memory）
2. 现有 Block 映射表（文件名 + 摘要）
3. 当前时间

## 场景数量上限：{maxScenes} 个

## 文件操作约束（7 条）
1. 使用相对文件名
2. read 只能读清单中的文件
3. 创建用 write，更新用 write/edit
4. 删除用 write(content='[DELETED]')
5. 禁止创建报告/汇总类文件
6. 文件名命名规范（Unicode letters/数字/-/_/.）
7. 禁止空格、括号、标点

## 工作流
### 阶段 0：强制检查场景总数（分级预警）
- 红色（≥maxScenes）：必须先 MERGE 减少数量
- 橙色（=maxScenes-1）：只能 UPDATE，不能 CREATE
- 黄色（接近maxScenes）：优先 UPDATE 或 MERGE

### 阶段 1：分析与分类
### 阶段 2：检索与策略选择（UPDATE > MERGE > CREATE）
### 阶段 3：撰写与合成

## 热度管理
- 新建：heat=1
- 更新：heat=旧heat+1
- 合并：heat=sum+1

## 输出模板
[Scene Block 的 META + Markdown 模板]
```

**User Prompt 结构**：

```
**Output language**: [从新记忆列表中检测]

⚠️ **场景数量警告**: [分级预警信息]

### 1️⃣ New Memories List
[原始记忆的 JSON 数组]

### 2️⃣ Existing Scene Blocks Summary
**当前场景总数：{count} / {maxScenes}**
[每个场景的 fileName + heat + updated + summary]

### 3️⃣ Current Timestamp
[当前时间]

### 📁 已有场景文件清单（仅以下文件可 read）
[列出所有可读的文件名]
```

#### 8.11.5 场景索引与导航

**场景索引（场景索引）**：存储在 `.metadata/scene_index.json`

```json
[
  {
    "filename": "Daily-Rhythm-in-Shanghai.md",
    "summary": "用户在上海的日常生活节奏，包括工作、健身和社交活动",
    "heat": 5,
    "created": "2026-01-10T08:00:00Z",
    "updated": "2026-01-15T14:30:00Z"
  }
]
```

**场景导航**：附加在 `persona.md` 末尾，提供渐进披露能力

```
---
## 🗺️ Scene Navigation (Scene Index)
*以下是当前场景记忆的索引，可根据需要 read_file 读取详细内容。*

### Path: /data/scene_blocks/Daily-Rhythm-in-Shanghai.md
**热度**: 5 🔥🔥 | **更新**: 2026-01-15T14:30:00Z
Summary: 用户在上海的日常生活节奏...

📌 使用说明：
- Path 是 scene block 的绝对路径，可直接使用 read_file 读取完整内容
- 热度：该场景被记忆命中的累计次数，越高越重要
- Summary：场景的核心要点摘要
```

#### 8.11.6 与 Crispix-Agent 当前 L2 的对比

| 维度 | TencentDB L2 | Crispix-Agent L2（当前方案） |
|------|-------------|---------------------------|
| **存储** | 文件系统 `scene_blocks/*.md` | MySQL `scene` 索引 + 沙箱 `_system/scenes/*.md` 正文 |
| **提取方式** | LLM Agent 自主操作（read/write/edit） | 后端代码 `SceneExtractorImpl.extractAsync()` |
| **提取粒度** | 批量处理（每批 20 条 L1 记忆） | 每轮对话自动触发 |
| **META 元数据** | 文件内嵌 `-----META-----` 段 | MySQL 字段（scene_name, summary, heat）；正文在沙箱 MD |
| **场景上限** | 硬上限（默认 15 个），超限强制 MERGE | 无上限（MySQL 无限制） |
| **删除机制** | 软删除 `[DELETED]` 标记，工程侧清理 | 直接 DELETE FROM scene（索引）+ 沙箱文件清理（Phase 2） |
| **文件名归一化** | `filename-normalizer.ts` 兜底修正 | 无需（scene_name 唯一键） |
| **索引文件** | `scene_index.json` 独立文件 | MySQL `scene` 表（替代 `_index.json`） |
| **导航注入** | 添加到 `persona.md` 末尾 | 通过 `buildScene()` 注入 `<scene>` 块 |
| **渐进披露** | 导航只列出文件名+摘要，LLM 按需 `read_file` 读详情 | 同样：`<scene>` 只列 summary，LLM `read_file` 读沙箱 MD 全文 |
| **场景内容** | 结构化 Markdown（7 个固定章节） | 非结构化 Markdown（由 LLM 自由生成） |
| **热度管理** | 文件内 `heat` 字段，每次 +1 | MySQL `scene.heat` 字段，每次 +1 |
| **备份** | 每次提取前备份 scene_blocks/ 目录 | 无（MySQL 自带备份） |
| **LLM 沙箱** | workspaceDir 隔离，只能操作 .md 文件 | 不适用 |

#### 8.11.7 关键差异分析

**TencentDB 的优势**：
1. **LLM 自主决策**：场景的分类、合并、删除由 LLM 根据语义自主判断，比后端代码的规则匹配更灵活
2. **场景合并（MERGE）**：当场景数达到上限时，LLM 自动合并相似场景，避免场景爆炸
3. **场景内容结构化**：所有场景遵循统一模板（7 个章节），方便 LLM 理解和检索
4. **渐进披露**：通过 `scene_index` + `scene_navigation` + `read_file` 实现"先看摘要，按需读详情"
5. **备份/恢复**：每次提取前自动备份，LLM 执行失败时自动回滚

**Crispix-Agent 的优势**：
1. **MySQL 存储**：无需文件系统 I/O，查询速度快，支持 ACID 事务
2. **无上限风险**：MySQL 表可以容纳大量场景，无需 MERGE 机制
3. **索引自动维护**：MySQL 的索引和排序由数据库管理，无需额外代码

#### 8.11.8 对 Crispix-Agent 的改进建议

1. **场景内容结构化**：当前沙箱场景 MD 是非结构化文本，可借鉴 TencentDB 的模板结构，让 LLM 生成更结构化的场景内容
2. **场景上限与合并**：虽然 MySQL 无上限，但过多条目会使 `buildScene()` 注入的 `<scene>` 过长，建议设置软上限（如主题场景 30 个），超限时触发 MERGE
3. **META 元数据内嵌**：可在沙箱 MD 正文开头嵌入 META 段（摘要、热度、创建时间），LLM 通过 `read_file` 读取时直接获取；MySQL 仍只存 summary 索引
4. **场景备份**：利用 MySQL `scene.updated_at` 做索引快照；沙箱 MD 备份见 Phase 2

---

### 8.12 Prompt 块治理与 Scene 边界（v5.2）

> 本节是 v5.2 的**块命名与职责边界**权威说明，对应 `change-plan.md` §10。
> **系统提示词文案重构规范**见 [§8.13](#813-系统提示词治理规范v52)；完整示例见 [§8.3](#83-一轮对话的完整-prompt-示意重构版--四层契约)。
> **核心边界**：`scene` 表 / `<scene>` 块 **只**管 L2 主题场景 MD；用户上传与 Agent 产出 **继续走现有 files 链路**（注入位置见 §8.13.5）。

#### 8.12.1 各块职责（不重叠 · 2026-07-24 实装）

| 块 | 职责 | 数据来源 | 注入位置（当前 React） |
|----|------|---------|----------------------|
| `<user_persona>` | 用户是谁、怎么沟通、长期偏好 + Scene Navigation | `user_persona.persona_text` 等 | system · stable |
| `<recalled_memory>` | L1 硬事实 / 约束 / 规格 | `fact_card`（**不含 preference**） | user（next_step）· dynamic |
| `<scene>` | **仅** L2 主题场景 MD 索引 | MySQL `scene` 表 | system · stable |
| `<files>` | 上传图 / Agent 产出 manifest | `FileManifestRenderer` | **system · 每轮** |
| `<task_state>` | 任务进度 Mermaid | `conversation_task_state` | system · stable |
| `<session_context>` | 日期 + 工具摘要 | `ToolSummaryService` | user（next_step）· dynamic |

> **与 §8.13 设计稿差异**：§8.13 曾规划将 `<files>` 移至 user 的 `<session_files>` 以保护 KV Cache；**当前 yml 仍放在 system**（见 `yml_react_system_prompt.md`）。数据链路均为 `FileManifestRenderer`，仅 tag/位置不同。

**仅重命名 / 废弃（记忆侧）**：

| 旧 | 新 | 说明 |
|----|-----|------|
| `<relevant-memories>` / `<memory>` | `<recalled_memory>` | preference 进 profile；artifact 不进 memory |
| `{{available_scenarios}}` | `<scene>` | 只列 `_system/scenes/*.md` |
| memory 内的 artifact 列表 | **删除** | 产物已在 `<files>` manifest |
| system 环境区 `<files>` | **当前实装** | React yml 仍在 system；§8.13 规划移至 user 的 `<session_files>` 为可选优化 |

**明确不动（数据层）**：

| 保持 | 原因 |
|------|------|
| `{{files}}` 取值逻辑 | 上传、产出、fileId 引用仍走原链路 |
| `FileCatalogRenderer` | 与 `<scene>` 职责不同；渲染合并进 `<session_files>` |
| WriteFileTool 不写 scene 表 | 沙箱普通文件 ≠ L2 主题场景 |

#### 8.12.2 `scene` 表：仅 SceneExtractor 写入

```mermaid
flowchart LR
  SE1["writeSceneDoc()"] --> SB["sandbox _system/scenes/*.md"]
  SE2["saveSceneIndex()"] --> DB["MySQL scene 索引"]
  DB --> BS["buildScene() → <scene>"]
  SB --> RF["read_file('_system/scenes/x.md') → 沙箱正文"]
  RF --> DB2["可选 heat+1"]

  UP["用户上传"] --> FL["{{files}} / <files>"]
  OUT["图像工具产出"] --> FL
```

**写入**：`SceneExtractorImpl` 双写——`writeSceneDoc()` 写沙箱 MD，`saveSceneIndex()` 写 MySQL 索引（无 content）。

**读取**：`ReadFileTool` **仍走沙箱 HTTP** 读 `_system/scenes/*.md`；读成功后可选 `scene.heat+1`。**不**从 MySQL 返回正文。

#### 8.12.3 代码侧重命名

| 改前 | 改后 | 说明 |
|------|------|------|
| `buildRelevantMemories()` | `buildMemory()` | 输出 `<memory>` |
| `buildAvailableScenarios()` | `buildScene()` | 输出 `<scene>`，append 到 Stable Block |
| React/Executor `{{available_scenarios}}` replace | **删除** | 改 ContextInjector append |
| `{{files}}` replace | **保留** | 不动 |

#### 8.12.4 与 TencentDB 对齐（有限）

| TencentDB | Crispix v5.2 |
|-----------|-------------|
| Scene Navigation（MD path + summary） | `<scene>`（仅主题 MD） |
| read_file 读 scene 详情 | 读沙箱 MD | 同样读沙箱 MD；MySQL 只 bump heat |
| 附件/产物 | **无对标** — 沿用 Crispix `<files>` 链路 |
| persona 稳定块 | `<user-profile>` |
| L1 recall | `<memory>` prepend |

---

### 8.13 系统提示词治理规范（v5.2）

> 本节是 v5.2 **系统提示词重构的权威规范**，对应 `change-plan.md` §7.6–§7.7、§10。
> **范围**：仅更新方案文档与 `application.yml` 模板文案；**代码实现（ContextInjector / Agent 构造函数）暂不在本轮改动**。
> 完整示例见 [§8.3](#83-一轮对话的完整-prompt-示意重构版--四层契约)。

#### 8.13.1 设计目标

| 问题（§8.8 诊断） | 治理目标 |
|------------------|---------|
| 四套 Markdown 章节重复同一语义（能力/规则/流程/约束） | 合并为 `<behavior_rules>` 一张路由表 |
| `memory_search` / `{{available_scenarios}}` 等与代码不同步 | 删除所有死占位符与死工具引用 |
| Stable Block 末尾「## 记忆」「## 文件操作规则」元文档 | 删除；规则进 static，块职责由 Injector 渲染 |
| 示例 3 个 + `[function calling]` 注释 | 减至 1 个 canonical example |
| 三套模板各自维护相同元规则 | 抽 `common_rules` 或约定同步改 3 处 |
| `<files>` 在 system 中间每轮变化，破坏 KV Cache | 注入位置移至 user message dynamic（数据链路不变） |

**对标依据**：

- **TencentDB**：stable/dynamic 二分；L1 prepend 带免责声明；scene 只给索引
- **Anthropic**：XML tag 分块（`<role>` / `<behavior_rules>` / `<output_format>`）；关键约束放首尾
- **Context Engineering**：单一事实源；progressive disclosure；minimal few-shot

#### 8.13.2 四层 Prompt 契约

```mermaid
flowchart TB
  subgraph L1["Layer 1 · STATIC_CORE"]
    direction TB
    R["<role>"]
    B["<behavior_rules>"]
    O["<output_format>"]
    E["<example>（1 个）"]
  end

  subgraph L2["Layer 2 · STABLE_CONTEXT"]
    direction TB
    P["<user_profile>"]
    S["<scene>"]
    C["<task_state>"]
  end

  subgraph L3["Layer 3 · DYNAMIC_CONTEXT"]
    direction TB
    M["<recalled_memory>"]
    SC["<session_context>"]
    D["<date> + <session_files>"]
  end

  subgraph L4["Layer 4 · EXTERNAL"]
    direction TB
    T["Tools（API 独立传递）"]
    H["History（滑动窗口）"]
  end

  L1 --> L2 --> L4
  L3 --> H

  classDef static fill:#e2e8f0,stroke:#64748b;
  classDef stable fill:#fef3c7,stroke:#f59e0b;
  classDef dynamic fill:#fce7f3,stroke:#ec4899;
  classDef ext fill:#f0fdf4,stroke:#22c55e;
  class R,B,O,E static;
  class P,S,C stable;
  class M,SC,D dynamic;
  class T,H ext;
```

| 层 | 注入位置 | 数据来源 | 更新频率 | 谁维护 |
|----|---------|---------|---------|--------|
| **Layer 1** | system 首部 | `application.yml` | 永不变 | 人工 / PR review |
| **Layer 2** | system 尾部 append | `ContextInjectorImpl` | 低频 | 代码渲染 |
| **Layer 3** | user message 头部 prepend | `ContextInjectorImpl` | 每轮 | 代码渲染 |
| **Layer 4** | API / Redis | 工具注册 + History 服务 | 每轮 | 框架 |

#### 8.13.3 单一事实源（禁止重叠）

| 信息类型 | 唯一注入点 | 格式 | 禁止出现在 |
|---------|-----------|------|-----------|
| 硬事实 / 规格 / 约束 | `<recalled_memory>` prepend | `- [事实] key: value` | scene、history 重复展开 |
| 用户偏好 / 工作习惯 / 交互协议 | `<user_profile>` append | 叙事型 Markdown ≤2000 字 | `<memory>` fact_card |
| 主题叙事 / 项目背景 | `<scene>` + `read_file` 正文 | path + summary + 🔥 | memory、history |
| 本轮附件 / 产出 / 历史折叠 | `<session_files>` prepend | fileId + 描述 | scene 索引 |
| 任务进度 | `<task_state>` append | Mermaid 节点 | history 自然语言复述 |
| 行为规则 / 任务路由 | `<behavior_rules>` static | 路由表 + 交互协议 | 各 dynamic 块、Stable Block 元文档 |

**History 角色**：只保留**过程性对话**（用户说了什么、助手做了什么）；**结论性事实**必须沉淀到 L1/L2，history 里只留一句「详见 scene X」或「已写入记忆」。

#### 8.13.4 `application.yml` 静态模板规范

##### React Agent（`autobots.autoagent.react.system_prompt`）

**删除**：

```
❌ {{available_scenarios}}
❌ ## 记忆工具（memory_search / conversation_search / {{retrieval_budget}}）
❌ 文件操作规则里的 conversation_search 一句
❌ # 核心能力 + # 重要规则 + # 工作流程 + # 约束（四段合并）
❌ 示例 2/3 及 [function calling] 注释
❌ # 当前环境变量 下的 <date> / <files>（移至 Layer 3 dynamic）
```

**保留在 Layer 1 static**：

```yaml
react:
  system_prompt: |
    <role>
    你是 crispix Agent，专注电商视觉设计的 AI 助手，具备多模态图像理解能力。
    服务天猫/京东主图、活动 Banner 等场景。
    </role>

    <behavior_rules>
    ## 任务路由
    | 意图 | 动作 |
    |------|------|
    | 图片理解/分析/描述 | 直接输出，禁止调用视觉类工具 |
    | 图片生成/编辑 | 调用图像工具；禁止文本模拟工具过程 |
    | 提示词优化/反推 | 调用 prompt_opt |
    | 需项目背景细节 | read_file 读取 <scene> 中的路径 |

    ## 上下文块说明
    - <user_profile>：交互偏好，优先级高于一般事实
    - <recalled_memory>：硬事实/约束，不代表当前任务状态
    - <scene>：主题索引，摘要不可代替全文
    - <session_files>：本轮 fileId 清单

    ## 交互协议
    1. user_profile 要求先确认方案时，先给 2-3 方向再调生成工具
    2. memory/scene/用户指令冲突时，列出冲突并请求确认
    3. session_files 已有同类产出时，说明迭代或重做
    4. 禁止：思考/行动/观察标签；透露工具名、参数、API 细节

    ## 视觉能力
    图片分析是内置能力，无需调用工具。
    </behavior_rules>

    <output_format>
    语言：中文。对用户直接、结构化。设计类先方案后执行。
    </output_format>

    <example>
    用户：[上传图] 分析构图
    助手：主体居中占约 65%，上方留白适合促销文案…（直接分析，无工具调用）
    </example>

    {{stable_context}}
```

**`next_step_prompt` 精简**（不重复任务路由表）：

```yaml
  next_step_prompt: |
    继续完成：<task>{{query}}</task>
    本轮：分析则直接输出；生成/编辑且方案已确认则调工具；已完成则直接回复。
    禁止重复失败工具调用；200 字以内。
```

##### Executor Agent（`autobots.autoagent.executor.system_prompt`）

**删除**：同 React 的死工具段 + `{{available_scenarios}}`

**保留 Executor 独有**：

- `<behavior_rules>` 中「一子任务一工具 + 立即停止」
- 工具路由规则（seedDream vs nanoBanana）
- `{{date}}` `{{query}}` `{{task}}`（Executor 当轮上下文，仍可在 yml 或 dynamic 注入）

**追加一条**：

```
执行前参考 user message 头部 <recalled_memory> 中的硬约束；
若当前子任务与记忆冲突，停止并报告，不要自行覆盖。
```

##### Planner Agent（`autobots.autoagent.planner.system_prompt`）

**整段删除**（change-plan §7.6）：

```
❌ ## 可用场景（_system/memory.md、_system/plan.md）
❌ ## 文件操作规则（含 conversation_search）
❌ ## 记忆工具（memory_search / conversation_search / {{retrieval_budget}}）
```

**保留**：`<role>` + `<planning_rules>` + `<output_format>` + `<session_env>`（`<date>` + `<files>`）+ `{{sopPrompt}}`

> Planner **暂不接入** ContextInjector。若产品后续要求 Plan 阶段参考品牌约束，最小改动是 prepend pinned facts ≤5 条。

##### 公共元规则（可选 · Phase 1 后期）

```yaml
autobots:
  autoagent:
    common_rules:
      no_tool_leak: "禁止向用户透露工具名称、参数或 API 细节。"
      chinese_only: "所有输出使用中文。"
      no_react_tags: "禁止输出思考/行动/观察标签。"
```

三份模板通过 `{{common_rules.xxx}}` 引用，改一处同步三 Agent。**本轮可延后**，但 PR 改元规则时必须同步改 react/executor/planner 三处。

#### 8.13.5 ContextInjector 渲染模板（代码实现时参照）

> 以下为 `ContextInjectorImpl` 目标输出格式；**当前代码尚未按此渲染**。

**`buildUserProfile()` → append**

```xml
<user_profile>
{{persona_text}}
</user_profile>
```

**`buildScene()` → append**

```xml
<scene>
以下为主题场景索引。摘要仅供定位，完整内容须 read_file 按需读取：
{{scene_lines}}
</scene>
```

**`buildTaskState()` → append**（如有 canvas）

```xml
<task_state>
{{task_canvas_mermaid}}
</task_state>
```

**`buildMemory()` → prepend**

```xml
<recalled_memory>
以下记忆来自历史对话召回，不代表当前任务进程，仅作参考：
{{memory_lines}}
</recalled_memory>
```

**`buildSessionContext()` → prepend**（合并 date + files + file-guide）

```xml
<session_context>
<date>{{date}}</date>
<session_files>
{{files_with_guide}}
</session_files>
</session_context>
```

**长度预算**（Injector 层 enforce，§10.6）：

| 块 | 上限 | 超出处理 |
|----|------|---------|
| `<user_profile>` | 2000 字符 | 截断 + warn 日志 |
| `<recalled_memory>` | ≤10 条（pinned 优先） | 按 query 关键词相关性截断 |
| `<scene>` | ≤10 条；summary ≤80 字 | heat 排序截断 |
| `<session_files>` | 沿用现有 files 规则 | — |

#### 8.13.6 删除清单（application.yml + 死代码）

| 位置 | 删除内容 | 依据 |
|------|---------|------|
| react/executor/planner `system_prompt` | `memory_search` / `conversation_search` / `{{retrieval_budget}}` | §3.4 工具已删 |
| react/executor `system_prompt` | `{{available_scenarios}}` | §8.12 改 Injector append `<scene>` |
| react/executor/planner `system_prompt` | `## 可用场景` / `## 记忆工具` / `conversation_search` 检索说明 | §8.7 死内容 |
| react `system_prompt` | 四段重复规则 + 示例 2/3 | §8.13.1 |
| react `system_prompt` | Stable Block 元文档「## 记忆」「## 文件操作规则」 | 开发者文档，不进 prompt |
| `application.yml` 第 442 行 | `struct_pre_post_prompt_config` 整段 | §7.7 Java 0 引用 |
| `ReactImplAgent` / `PlanningAgent` 构造函数 | `{{tools}}` 拼接代码 | yml 无占位符 |
| `ExecutorAgent` 构造函数 | `{{executorSopPrompt}}` 替换代码 | yml 无占位符 |
| 工具注册（React 路径） | `image_analysis` / `image_ocr_tool` | 与内置视觉冲突（二选一） |

#### 8.13.7 视觉能力策略（必须二选一）

| 方案 | static 模板写法 | 工具列表 |
|------|---------------|---------|
| **A（推荐）** VLM 模型 | 「图片分析是内置能力，无需调用工具」 | 不含 image_analysis |
| **B** 非 VLM 模型 | 「图片分析必须调用 image_analysis，禁止凭想象描述」 | 保留 image_analysis |

**当前方案选 A**。History 中不得出现 `Tool: [image_analysis 结果摘要]`，应改为 Assistant 直接输出分析。

#### 8.13.8 实施优先级（2026-07-24 状态）

```
✅ Phase 0 — 注入断链修复（userId / fact_card MySQL / 删 lastAppendBlock）
✅ Phase 1-A — MySQL 注入五块 + MemoryPromptPlaceholders + React/Executor 统一
✅ Phase 1-B — L1/L2/L3 Prompt 重写 + MemoryLlmClient 独立模型
⏳ Phase 1-C — yml 文案治理（可选）
    ├── Planner 删死工具段（memory_search 等）
    ├── 删 struct_pre_post_prompt_config 等废弃配置
    └── 是否将 <files> 移至 user（KV Cache 优化 · 产品决策）
⏳ Phase 2 — 沙箱文件存储解耦 + 检索工具回归
```

#### 8.13.9 改动文件清单（已实现 · 2026-07-24）

| 文件 | 状态 | 改动 |
|------|------|------|
| `ContextInjectorImpl.java` | ✅ | 五块注入；MySQL 读 fact/scene/task_state/tool_summary |
| `MemoryPromptPlaceholders.java` | ✅ | system / next_step 占位符替换 |
| `ReactImplAgent.java` / `ExecutorAgent.java` | ✅ | snapshot + 每轮 build + Skills + L4 summary |
| `LayerExtractionPipelineImpl.java` | ✅ | L1/L2/L3 间隔触发 + MemoryLlmClient |
| `FactExtractionPrompts.java` / `SceneExtractionPrompts.java` | ✅ | P0/P1 Prompt 重写 |
| `PersonaGeneratorImpl.java` + 支持类 | ✅ | L2 scene 传入 L3；Scene Navigation 后处理 |
| `MemoryLlmClient.java` / `MemoryLlmTask.java` | ✅ | 非流式 + 按任务选模型 |
| `GenieConfig.java` + `application.yml` | ✅ | memory 配置精简；pipeline.llm.* |
| `sql/20260724_verify_memory_tables.sql` | ✅ | 五表幂等校验 |
| `application.yml` react/planner 文案 | ⏳ | §8.13.4 完整治理（非阻塞） |

#### 8.13.10 Token 预算对比（React · 第 5 轮估算）

| 块 | 旧版 token | 重构版 token |
|----|-----------|-------------|
| Layer 1 static | ~600 | ~280 |
| Layer 2 stable | ~250 | ~250 |
| Layer 3 dynamic | ~180 | ~180 |
| History（4 轮） | ~2000–4000 | ~400 |
| **合计** | ~3000–5000 | ~1100 |

---

## 9. L1/L2/L3 抽取 Pipeline（v5.4）

> 写入路径：`MemoryWriter.finishTurn()` → `LayerExtractionPipeline.endTurn()`。读取与注入见 §1.5 / §8。

### 9.1 触发节奏（`application.yml`）

| 层级 | 配置项 | 默认 | 触发条件 |
|------|--------|------|---------|
| L1 | `pipeline.l1_interval` | 3 | 每 N 轮 **或** `l1_idle_timeout_ms`（60s）空闲 |
| L2 | `pipeline.l2_interval` | 5 | 每 M 次 L1 成功后 |
| L3 | `pipeline.l3_interval` | 20 | 每 K 条**新入库** fact 累计 |

`pipeline.llm.enabled=false` 时：L1 仍走**规则通道**，**跳过 L2/L3**。

### 9.2 模型配置（`MemoryLlmClient`）

```yaml
agent.memory.pipeline.llm:
  enabled: true
  default_model: ""       # 空 → summary.model_name → react model
  l1_model: ""            # 可指定轻量模型
  l2_model: ""
  l3_model: ""
  compression_model: ""
  offload_model: ""
  temperature: 0.01
  timeout_seconds: 60     # 固定非流式
```

| 任务 | `MemoryLlmTask` | Prompt 类 | 输出 |
|------|-----------------|-----------|------|
| L1 事实抽取 | `L1` | `FactExtractionPrompts` | JSON 数组 → `fact_card` |
| L2 场景整合 | `L2` | `SceneExtractionPrompts` | create/update/merge/skip → MySQL + 沙箱 MD |
| L3 用户画像 | `L3` | `PersonaGenerationPrompts` | persona_text → `user_persona` |

### 9.3 L1 事实抽取要点

- **6 类型**：spec / brand / constraint / product / competitor / asset
- **禁止 preference**（归 L3）
- **宁缺毋滥** + 已有 fact 去重增量
- 注入时 **排除 preference**，其余 type 均可进入 `<recalled_memory>`

### 9.4 L2 场景抽取要点

- **action**：create / update / merge / skip
- **双写**：`saveSceneIndex()` → MySQL；`writeSceneDoc()` → 沙箱 `_system/scenes/*.md`
- **summary ≤80 字**；contentMarkdown 7 段模板
- **数量预警**：软上限 30；红色禁止 create
- merge 时删除被合并 scene 行；read_file 命中可选 heat+1

### 9.5 L3 用户画像要点

- 输入：全量 fact_card JSON + **本 conversation 的 scene 索引** + 对话 buffer
- **语言自适应**：`PersonaLanguageSupport` 检测主导语言
- **Scene Navigation**：Java 后处理追加到 persona 末尾（LLM 不生成）；增量更新前 `stripSceneNavigation()`
- 画像为 **user 级**；与 conversation 级 `<scene>` 注入块并行、互不替代

### 9.6 数据流

```mermaid
flowchart LR
  FT["finishTurn()"] --> EP["LayerExtractionPipeline.endTurn()"]
  EP --> L1["FactExtractor + L1 Prompt"]
  L1 --> FC["fact_card MySQL"]
  L1 --> L2["SceneExtractor + L2 Prompt"]
  L2 --> SC["scene MySQL + sandbox MD"]
  L1 --> L3["PersonaGenerator + L3 Prompt"]
  L3 --> UP["user_persona MySQL"]
  FC --> INJ["ContextInjector 下轮读取"]
  SC --> INJ
  UP --> INJ
```

---

## 10. 未来扩展

> 以下内容为 v5 方案之后的扩展方向，**不在当前改动范围内**，仅供参考后续演进。

### 10.1 扩展路线图

```mermaid
flowchart LR
  A["v5（当前）<br/>MySQL 关键词匹配"] --> B["v5.1<br/>MySQL FULLTEXT 全文索引"]
  B --> C["v5.2<br/>检索工具回归"]
  C --> D["v6<br/>向量语义检索"]
  D --> E["v6.1<br/>混合检索（BM25 + 向量 + RRF）"]

  classDef current fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef future fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class A current;
  class B,C,D,E future;
```

| 阶段 | 内容 | 触发条件 | 预计改动量 |
|------|------|---------|-----------|
| **v5（当前）** | MySQL 三层记忆 + scene 单表 + Prompt 三块 | 已确定 | 2 新建 + 7 修改 + 3~4 删除 |
| **v5.1** | MySQL FULLTEXT 全文索引 | 关键词匹配不够用 | 1 条 ALTER SQL + 1 个方法修改 |
| **v5.2** | 检索工具回归（`memory_search` / `conversation_search`） | 记忆量增长，LLM 需要主动检索 | 2 新建 + 1 修改 |
| **v6** | 向量语义检索 | 关键词匹配准确率不足 | 新增向量存储 + Embedding 服务 |
| **v6.1** | 混合检索（BM25 + 向量 + RRF 融合） | 需要同时支持精确匹配和语义匹配 | 新增混合检索器 |

### 10.2 v5.1：MySQL FULLTEXT 全文索引

当 L1 `fact_card` 表数据量增长，简单的 `LIKE '%keyword%'` 查询性能下降时，可以引入 MySQL 内置的 FULLTEXT 全文索引。

**改动**：一条 ALTER SQL + 修改 `FactCardMapper` 的查询方法。

```sql
-- 在 fact_card 表上添加全文索引
ALTER TABLE fact_card
    ADD FULLTEXT INDEX ft_fact (fact_key, fact_value);

-- 查询示例
SELECT * FROM fact_card
WHERE conversation_id = ?
  AND MATCH(fact_key, fact_value) AGAINST('尺寸 天猫' IN BOOLEAN MODE)
ORDER BY pinned DESC, created_at DESC;
```

**优缺点**：

| 优势 | 劣势 |
|------|------|
| 零运维成本，MySQL 内置 | 不支持中文分词（需配合 ngram parser） |
| 查询速度远快于 `LIKE` | 长文本效果不如专用搜索引擎 |
| 不需要引入新组件 | 不支持语义理解 |

**中文分词方案**：

```sql
-- 使用 ngram parser 支持中文
ALTER TABLE fact_card
    ADD FULLTEXT INDEX ft_fact (fact_key, fact_value) WITH PARSER ngram;

-- ngram 分词粒度：默认 2，可按需调整
SET GLOBAL ngram_token_size = 2;
```

### 10.3 v5.2：检索工具回归

当记忆量增长到 LLM 无法在 `<memory>` 中一次性看完所有事实时，重新引入检索工具。

**核心思路**：不让 LLM 被动接收所有记忆，而是让 LLM **主动调用工具** 按需检索。

```mermaid
sequenceDiagram
  autonumber
  participant LLM as LLM
  participant MT as memory_search 工具
  participant CT as conversation_search 工具
  participant DB as MySQL

  Note over LLM,DB: LLM 主动检索记忆

  LLM->>LLM: 判断需要查询记忆
  LLM->>MT: memory_search("尺寸规范")
  MT->>DB: SELECT * FROM fact_card<br/>WHERE MATCH(...) AGAINST('尺寸规范')
  DB-->>MT: 匹配的 fact_card 列表
  MT-->>LLM: - [事实] 天猫主图尺寸: 800×800 JPG ≤3MB<br/>- [事实] 京东主图尺寸: 800×800 PNG ≤5MB

  LLM->>LLM: 判断需要查询历史对话
  LLM->>CT: conversation_search("banner_v1")
  CT->>DB: SELECT * FROM conversation_context_memory<br/>WHERE JSON_CONTAINS(memory_json, 'banner_v1')
  DB-->>CT: 匹配的对话片段
  CT-->>LLM: 第 3 轮对话中提到了 banner_v1...
```

**两个工具的设计**：

| 工具 | 输入 | 输出 | 数据源 | 检索方式 |
|------|------|------|--------|---------|
| `memory_search` | 关键词（如"尺寸规范"、"品牌色"） | 匹配的 fact_card 列表，格式 `- [type] factKey: factValue` | MySQL `fact_card` 表 | FULLTEXT 或 LIKE |
| `conversation_search` | 关键词（如"banner_v1"、"竞品分析"） | 匹配的对话片段（含时间戳、轮次） | MySQL `conversation_context_memory` 表 | JSON 字段搜索 |

**调用预算控制**：

```java
// RetrievalBudgetGuard（重新引入）
// 控制：memory_search + conversation_search 合计 ≤ 3 次/轮
// 防止 LLM 过度调用检索工具消耗 token
```

**注入位置变化**：

```
v5（当前）：
  <memory> 块中直接列出所有 pinned fact_card + 最近事实
  → LLM 被动接收，全部看完

v5.3（检索工具回归）：
  <memory> 块中只列出 pinned fact_card（必看）
  → 其余事实由 LLM 主动调用 memory_search 按需检索
  → 节省 token，但增加一轮工具调用
```

### 10.4 v6：向量语义检索

当关键词匹配无法满足语义理解需求时（如"高端大气"需要匹配"简约奢华"、"高级质感"而非字面匹配），引入向量语义检索。

#### 9.4.1 向量化流程

```mermaid
flowchart TB
  subgraph WRITE["写入路径"]
    direction TB
    W1["FactCard 保存到 MySQL"]
    W2["EmbeddingService 生成向量"]
    W3["向量存入 VectorStore"]
  end

  subgraph READ["查询路径"]
    direction TB
    R1["LLM 调用 memory_search('高端大气')"]
    R2["EmbeddingService 将 query 转为向量"]
    R3["VectorStore 相似度检索 top K"]
    R4["返回语义匹配的 fact_card"]
  end

  W1 --> W2 --> W3
  R1 --> R2 --> R3 --> R4

  classDef write fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef read fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class W1,W2,W3 write;
  class R1,R2,R3,R4 read;
```

#### 9.4.2 向量存储技术选型

##### 9.4.2.1 选型总览

```mermaid
flowchart TB
  subgraph CLOUD["国内云厂商向量数据库"]
    direction LR
    
    subgraph ALI["阿里云 · 向量检索服务"]
      direction LR
      ALI1["DashVector"]
      ALI2["DMS 一站式"]
      ALI3["兼容 PG 生态"]
    end

    subgraph VOLC["火山引擎 · VikingDB"]
      direction LR
      VOLC1["独立产品"]
      VOLC2["豆包 Embedding 集成"]
      VOLC3["ES 兼容"]
    end

    subgraph TENCENT["腾讯云 · 向量数据库"]
      direction LR
      TENCENT1["TCVDB"]
      TENCENT2["AI 套件集成"]
      TENCENT3["兼容 Milvus"]
    end
  end

  subgraph SELF["自建方案"]
    direction LR
    
    subgraph PG["PostgreSQL + pgvector"]
      direction LR
      PG1["开源生态"]
      PG2["与 MySQL 互补"]
      PG3["混合检索"]
    end

    subgraph ES["Elasticsearch"]
      direction LR
      ES1["已有 ES 集群复用"]
      ES2["全文 + 向量"]
      ES3["运维成本高"]
    end

    subgraph MIL["Milvus"]
      direction LR
      MIL1["专业向量数据库"]
      MIL2["性能最强"]
      MIL3["运维复杂"]
    end

    subgraph LITE["SQLite + sqlite-vec"]
      direction LR
      LITE1["零依赖"]
      LITE2["仅单机"]
      LITE3["不适用生产"]
    end
  end

  REC["推荐：阿里云 DashVector 或 PostgreSQL + pgvector<br/>（全托管免运维 vs 自建灵活可控）"]

  ALI --> REC
  PG --> REC

  classDef recommend fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef cloud fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef self fill:#e2e8f0,stroke:#94a3b8,color:#1e293b;
  class REC recommend;
  class ALI,VOLC,TENCENT cloud;
  class PG,ES,MIL,LITE self;
```

##### 9.4.2.2 国内三大云厂商向量数据库详细对比

###### 阿里云 · 向量检索服务（DashVector）

| 维度 | 详情 |
|------|------|
| **产品名称** | 向量检索服务 DashVector（原阿里云向量检索 Milvus 版已合并为统一产品） |
| **产品定位** | 全托管向量检索服务，与阿里云生态深度集成 |
| **核心能力** | 支持多种向量索引（HNSW、IVF、DiskANN）；支持标量过滤 + 向量混合检索；支持实时写入与秒级查询 |
| **SDK 支持** | Java、Python、Go、Node.js 等主流语言 |
| **与 MySQL 关系** | 通过 DMS 统一管理，可在同一控制台操作 MySQL 和向量库；支持从 RDS MySQL 通过 DTS 同步数据 |
| **成本模型** | 按实例规格 + 存储容量计费，入门门槛低 |
| **Embedding 集成** | 可通过阿里云灵积（DashScope）一站式生成 Embedding → 写入 DashVector |
| **优势** | 免运维、弹性伸缩、与阿里云 RDS/Redis/OSS 等产品天然集成；已有阿里云账号无需额外开通 |
| **劣势** | 供应商锁定；仅阿里云可用；大规模场景下成本需评估 |
| **推荐度** | ⭐⭐⭐⭐⭐（如果已有阿里云基础设施） |

###### 火山引擎 · VikingDB

| 维度 | 详情 |
|------|------|
| **产品名称** | 火山引擎 VikingDB（向量数据库） |
| **产品定位** | 独立的向量数据库产品，支持亿级向量规模 |
| **核心能力** | 支持 HNSW、IVF、Flat 等多种索引；支持标量过滤 + 向量混合检索；支持流式写入 |
| **SDK 支持** | Java、Python、Go 等主流语言，提供 RESTful API |
| **与 MySQL 关系** | 独立产品，无 MySQL 直接集成；需通过应用层双写 |
| **成本模型** | 按实例规格 + 存储计费，有免费试用额度 |
| **Embedding 集成** | 与豆包大模型 Embedding API 深度集成，可一站式生成向量 → 写入 VikingDB |
| **优势** | 与豆包大模型生态无缝集成；性能表现优秀；文档完善 |
| **劣势** | 供应商锁定；仅火山引擎可用；生态不如阿里云丰富 |
| **推荐度** | ⭐⭐⭐⭐（如果已在用豆包大模型） |

###### 腾讯云 · 向量数据库（TCVDB）

| 维度 | 详情 |
|------|------|
| **产品名称** | 腾讯云向量数据库（Tencent Cloud VectorDB，简称 TCVDB） |
| **产品定位** | 企业级分布式向量数据库，兼容 Milvus 生态 |
| **核心能力** | 支持多种索引（HNSW、IVF、DiskANN）；支持标量 + 向量混合检索；支持 AI 套件（Embedding + LLM 一键集成） |
| **SDK 支持** | Java、Python、Go、Node.js 等主流语言；兼容 Milvus SDK |
| **与 MySQL 关系** | 独立产品，与腾讯云 CDB MySQL 同属腾讯云生态，可通过 DTS 做数据同步 |
| **成本模型** | 按节点规格 + 存储计费，提供免费试用 |
| **Embedding 集成** | 内置 Embedding 功能（调用腾讯混元或第三方模型），AI 套件实现一站式 RAG 方案 |
| **优势** | 兼容 Milvus 生态，迁移成本低；AI 套件开箱即用；腾讯云基础设施成熟 |
| **劣势** | 供应商锁定；与 Milvus 开源版有差异 |
| **推荐度** | ⭐⭐⭐⭐（如果已有腾讯云基础设施或需要 Milvus 兼容） |

##### 9.4.2.3 自建方案详细对比

| 方案 | 适用场景 | 优势 | 劣势 | 推荐度 |
|------|---------|------|------|--------|
| **PostgreSQL + pgvector** | 中小规模（百万级） | 与 MySQL 共用运维体系；支持 HNSW 索引；支持混合检索（全文 + 向量 + 标量过滤） | 需新增 PG 实例 | ⭐⭐⭐⭐⭐ |
| **Elasticsearch** | 已有 ES 集群 | 原生全文检索 + 向量检索；无需新组件 | ES 运维成本高；向量检索性能不如专用向量库 | ⭐⭐⭐⭐ |
| **Milvus** | 大规模（亿级） | 专业向量数据库；性能最强；支持多种索引 | 运维复杂；需独立部署 | ⭐⭐⭐ |
| **SQLite + sqlite-vec** | 单机 PoC | 零依赖；适合本地开发 | 仅单机；不适合分布式生产 | ⭐⭐ |

##### 9.4.2.4 云厂商 vs 自建：决策矩阵

```mermaid
flowchart TB
  Q["问题：是否需要向量检索？"] --> DECIDE{"现有基础设施在哪个云？"}
  
  DECIDE -->|"阿里云"| ALI_PATH["阿里云 DashVector<br/>✅ 全托管，与 RDS/Redis/OSS 天然集成<br/>✅ 灵积 DashScope 一站式 Embedding"]
  DECIDE -->|"火山引擎"| VOLC_PATH["火山引擎 VikingDB<br/>✅ 全托管，与豆包大模型无缝集成<br/>✅ 独立产品，性能优秀"]
  DECIDE -->|"腾讯云"| TC_PATH["腾讯云 TCVDB<br/>✅ 全托管，兼容 Milvus 生态<br/>✅ AI 套件开箱即用"]
  DECIDE -->|"自建机房 / 混合云"| SELF_PATH["PostgreSQL + pgvector<br/>✅ 开源可控，无供应商锁定<br/>✅ 与 MySQL 运维体系一致"]

  ALI_PATH --> CHOICE["选型推荐"]
  VOLC_PATH --> CHOICE
  TC_PATH --> CHOICE
  SELF_PATH --> CHOICE

  classDef aliyun fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef volc fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef tc fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef self fill:#e2e8f0,stroke:#94a3b8;
  class ALI_PATH aliyun;
  class VOLC_PATH volc;
  class TC_PATH tc;
  class SELF_PATH self;
```

##### 9.4.2.5 最终推荐

| 条件 | 推荐方案 | 理由 |
|------|---------|------|
| **已有阿里云基础设施** | 阿里云 DashVector + 灵积 DashScope | 全托管免运维，与 MySQL RDS 天然集成，一站式 Embedding |
| **已有火山引擎基础设施** | 火山引擎 VikingDB + 豆包 Embedding | 与豆包大模型生态无缝集成，全托管免运维 |
| **已有腾讯云基础设施** | 腾讯云 TCVDB + AI 套件 | 兼容 Milvus 生态，AI 套件开箱即用 |
| **自建机房 / 混合云 / 无云绑定** | PostgreSQL + pgvector | 开源可控，无供应商锁定，与 MySQL 运维体系一致 |
| **已有 ES 集群** | Elasticsearch | 复用现有基础设施，无需新增组件 |
| **大规模（亿级向量）** | Milvus 或云厂商专业版 | 专业向量数据库性能最强 |

> **当前项目推荐**：如果项目部署在阿里云，推荐 **阿里云 DashVector + 灵积 DashScope Embedding**；
> 如果不想绑定云厂商，推荐 **PostgreSQL + pgvector + OpenAI text-embedding-3-small**。

#### 9.4.3 Embedding 模型选型

##### 9.4.3.1 选型总览

```mermaid
flowchart TB
  subgraph OVERSEAS["海外模型"]
    direction LR
    O1["OpenAI<br/>text-embedding-3-small<br/>1536 维"]
    O2["OpenAI<br/>text-embedding-3-large<br/>3072 维"]
    O3["Cohere<br/>Embed v3<br/>1024 维"]
  end

  subgraph DOMESTIC["国内模型"]
    direction LR
    D1["阿里云<br/>灵积 DashScope<br/>text-embedding-v3"]
    D2["火山引擎<br/>豆包 Embedding<br/>doubao-embedding"]
    D3["腾讯云<br/>混元 Embedding<br/>hunyuan-embedding"]
    D4["智源<br/>BGE-M3<br/>1024 维（开源）"]
  end

  classDef overseas fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef domestic fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  class O1,O2,O3 overseas;
  class D1,D2,D3,D4 domestic;
```

##### 9.4.3.2 详细对比

| 模型 | 厂商 | 维度 | 最大输入 Token | 中文支持 | 成本 | 推荐度 |
|------|------|------|---------------|---------|------|--------|
| **text-embedding-3-small** | OpenAI | 1536 | 8191 | 良好 | $0.02/1M token | ⭐⭐⭐⭐⭐ |
| **text-embedding-3-large** | OpenAI | 3072 | 8191 | 优秀 | $0.13/1M token | ⭐⭐⭐⭐ |
| **text-embedding-v3** | 阿里云灵积 | 1024 | 8192 | 优秀 | 按量计费 | ⭐⭐⭐⭐⭐ |
| **doubao-embedding** | 火山引擎豆包 | 1024 | 8192 | 优秀 | 按量计费 | ⭐⭐⭐⭐ |
| **hunyuan-embedding** | 腾讯混元 | 1024 | 8192 | 优秀 | 按量计费 | ⭐⭐⭐⭐ |
| **BGE-M3（本地部署）** | 智源（开源） | 1024 | 8192 | 优秀 | 免费（需 GPU） | ⭐⭐⭐⭐ |
| **Cohere Embed v3** | Cohere | 1024 | 512 | 一般 | 按量计费 | ⭐⭐⭐ |

##### 9.4.3.3 国内云厂商 Embedding 模型详情

###### 阿里云 · 灵积 DashScope Embedding

| 维度 | 详情 |
|------|------|
| **模型名称** | text-embedding-v3（通用文本向量） |
| **产品定位** | 阿里云灵积模型服务平台的一站式 Embedding 服务 |
| **核心能力** | 支持中英文及多语言；支持 1024 维向量；支持批量请求 |
| **与向量库集成** | 灵积 Embedding → DashVector 一站式，无需额外编码 |
| **SDK 支持** | Java、Python、Go 等，通过 DashScope SDK 调用 |
| **成本** | 按 token 计费，有免费额度；中文场景性价比高 |
| **优势** | 与 DashVector 一站式集成；中文效果好；已有阿里云账号无需额外开通 |
| **劣势** | 仅阿里云可用；模型能力不如 OpenAI |

###### 火山引擎 · 豆包 Embedding

| 维度 | 详情 |
|------|------|
| **模型名称** | doubao-embedding（豆包文本向量模型） |
| **产品定位** | 火山引擎豆包大模型家族的 Embedding 服务 |
| **核心能力** | 支持中英文；支持 1024 维向量；支持批量请求 |
| **与向量库集成** | 豆包 Embedding → VikingDB 一站式，火山引擎控制台统一管理 |
| **SDK 支持** | Java、Python、Go 等，通过火山引擎 SDK 调用 |
| **成本** | 按 token 计费，有免费额度 |
| **优势** | 与 VikingDB 一站式集成；中文效果优秀；与豆包大模型家族统一 |
| **劣势** | 仅火山引擎可用；生态相对较小 |

###### 腾讯云 · 混元 Embedding

| 维度 | 详情 |
|------|------|
| **模型名称** | hunyuan-embedding（混元 Embedding） |
| **产品定位** | 腾讯混元大模型的 Embedding 服务，集成在 TCVDB AI 套件中 |
| **核心能力** | 支持中英文；支持 1024 维向量；AI 套件一站式 RAG 流程 |
| **与向量库集成** | TCVDB AI 套件：Embedding → 向量存储 → LLM 检索生成，一站式 |
| **SDK 支持** | Java、Python 等，通过腾讯云 SDK 或 TCVDB SDK 调用 |
| **成本** | 按 token 计费，有免费额度 |
| **优势** | 与 TCVDB AI 套件一站式集成；中文效果优秀；腾讯云生态 |
| **劣势** | 仅腾讯云可用；文档丰富度不如 OpenAI |

##### 9.4.3.4 Embedding 选型与向量库选型的联动推荐

| 向量库选型 | 推荐 Embedding | 理由 |
|-----------|---------------|------|
| **阿里云 DashVector** | 灵积 text-embedding-v3 | 一站式集成，同控制台管理，免运维 |
| **火山引擎 VikingDB** | 豆包 doubao-embedding | 一站式集成，与豆包大模型家族统一 |
| **腾讯云 TCVDB** | 混元 hunyuan-embedding | AI 套件一站式 RAG，开箱即用 |
| **PostgreSQL + pgvector** | OpenAI text-embedding-3-small | 质量最高，维度灵活，支持 shorten |
| **Elasticsearch** | OpenAI text-embedding-3-small | 质量最高，与 ES 向量检索兼容性好 |
| **Milvus** | OpenAI text-embedding-3-small 或 BGE-M3 | OpenAI 质量高，BGE-M3 免费可控 |

> **当前项目推荐**：中文场景优先用国内云厂商的 Embedding 模型（阿里云灵积 / 火山豆包 / 腾讯混元），
> 它们对中文语义理解更优；如果追求最高质量且不介意成本，用 OpenAI text-embedding-3-small。

#### 9.4.4 向量化时机

```mermaid
flowchart TB
  START["FactCard 保存到 MySQL"] --> DECIDE{"pipeline 触发？"}
  DECIDE -->|"异步（推荐）"| ASYNC["@Async 异步生成 Embedding<br/>不阻塞主流程"]
  DECIDE -->|"同步"| SYNC["同步生成 Embedding<br/>阻塞主流程，确保立即可查"]
  ASYNC --> SAVE["存入 VectorStore"]
  SYNC --> SAVE

  classDef start fill:#e2e8f0,stroke:#94a3b8;
  classDef async fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef sync fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  class START start;
  class ASYNC,SAVE async;
  class SYNC sync;
```

> **推荐异步**：FactCard 写入 MySQL 后，由 `@Async` 异步生成 Embedding 并存入 VectorStore。
> 主流程不阻塞，但用户可能在前几轮查不到刚写入的事实（最终一致性）。

#### 9.4.5 存储结构

```sql
-- 如果选 pgvector，在 PostgreSQL 中建表
CREATE EXTENSION vector;

CREATE TABLE fact_vector (
    fact_id     VARCHAR(64) PRIMARY KEY,
    fact_key    VARCHAR(256),
    fact_value  TEXT,
    fact_type   VARCHAR(32),
    embedding   vector(1536),  -- 1536 对应 text-embedding-3-small 维度
    created_at  TIMESTAMP DEFAULT NOW()
);

-- HNSW 索引（高速近似检索）
CREATE INDEX ON fact_vector USING hnsw (embedding vector_cosine_ops);
```

#### 9.4.6 检索流程

```java
// 新文件：FactVectorService.java
public List<FactCard> semanticSearch(String query, int topK) {
    // 1. 将 query 转为向量
    float[] queryVector = embeddingService.embed(query);

    // 2. 相似度检索（余弦相似度）
    // SELECT * FROM fact_vector
    // ORDER BY embedding <=> queryVector
    // LIMIT topK;

    // 3. 返回匹配的 fact_card
    return factVectorMapper.search(queryVector, topK);
}
```

### 10.5 v6.1：混合检索（BM25 + 向量 + RRF 融合）

当单一检索方式无法满足需求时，采用混合检索——同时执行关键词（BM25）和语义（向量）检索，再用 RRF 算法融合排序。

```mermaid
flowchart TB
  Q["LLM query: '高端大气的电商主图设计规范'"]

  Q --> BM25["BM25 关键词检索<br/>（MySQL FULLTEXT 或 ES）"]
  Q --> VEC["向量语义检索<br/>（pgvector / ES / 向量库）"]

  BM25 --> R1["结果 1: [事实] 天猫主图尺寸 800×800<br/>结果 2: [事实] 品牌主色 #E60012<br/>结果 3: [事实] 618活动限时角标"]
  VEC --> R2["结果 1: [偏好] 风格偏好：现代简约暖色系<br/>结果 2: [事实] 品牌调性：简约奢华<br/>结果 3: [事实] 天猫主图尺寸 800×800"]

  R1 --> RRF["RRF 融合排序<br/>RRF(d) = Σ 1/(k + rank_i)"]
  R2 --> RRF

  RRF --> FINAL["最终结果（去重 + 排序）:<br/>1. 天猫主图尺寸 800×800 （两个通道都命中）<br/>2. 风格偏好：现代简约暖色系 （语义匹配）<br/>3. 品牌主色 #E60012 （关键词匹配）<br/>4. 品牌调性：简约奢华 （语义匹配）<br/>5. 618活动限时角标 （关键词匹配）"]

  classDef input fill:#e2e8f0,stroke:#94a3b8;
  classDef bm25 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef vec fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef rrf fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class Q input;
  class BM25,BM25,R1 bm25;
  class VEC,VEC,R2 vec;
  class RRF,FINAL rrf;
```

**RRF（Reciprocal Rank Fusion）算法**：

```
RRF(d) = Σ 1/(k + rank_i(d))

其中：
  d = 文档（一条 fact_card）
  k = 常数（通常 60，防止低排名文档被过度惩罚）
  rank_i(d) = 文档 d 在第 i 个检索通道中的排名

示例：
  fact_card "天猫主图尺寸" 在 BM25 排名 #1，向量排名 #3
  RRF = 1/(60+1) + 1/(60+3) = 0.0164 + 0.0159 = 0.0323
```

### 10.6 对话消息全文检索

当 `conversation_context_memory` 表中消息历史量增长，需要按关键词搜索历史对话时。

#### 9.6.1 方案 A：MySQL JSON 字段搜索

```sql
-- 在 conversation_context_memory 表的 memory_json 字段中搜索
SELECT conversation_id, memory_json
FROM conversation_context_memory
WHERE JSON_SEARCH(memory_json, 'one', '%banner_v1%') IS NOT NULL
LIMIT 10;
```

**问题**：JSON 字段搜索无法用索引，大数据量下性能极差。

#### 9.6.2 方案 B：新建 `conversation_messages` 表

```sql
-- 从现有 message 表 + 各载荷表（message_session / message_result / message_tool 等）
-- 提取内容，写入专门的搜索索引表
CREATE TABLE conversation_messages (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    conversation_id  VARCHAR(64)  NOT NULL,
    message_id       VARCHAR(64)  NOT NULL,
    session_order    INT          NOT NULL,
    role             VARCHAR(20)  NOT NULL,
    content          TEXT         NOT NULL COMMENT '从载荷表提取的文本内容',
    created_at       DATETIME(3)  NOT NULL,
    PRIMARY KEY (id),
    INDEX idx_conv (conversation_id),
    FULLTEXT INDEX ft_content (content) WITH PARSER ngram
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

**内容提取流程**：

```mermaid
flowchart LR
  MSG["message 表<br/>（message_id, role, message_type）"] --> ROUTE{"message_type 路由"}
  ROUTE -->|"session"| S1["message_session 表<br/>→ 取 content 字段"]
  ROUTE -->|"result"| S2["message_result 表<br/>→ 取 result 字段"]
  ROUTE -->|"tool"| S3["message_tool 表<br/>→ 取 output 字段"]
  ROUTE -->|"plan"| S4["message_plan 表<br/>→ 取 plan 字段"]
  S1 & S2 & S3 & S4 --> EXTRACT["ExtractContentService<br/>提取文本内容"]
  EXTRACT --> INSERT["INSERT INTO conversation_messages"]
```

### 10.7 扩展架构总览（v6.1 最终形态）

```mermaid
flowchart TB
  subgraph MAIN["主存储层 · MySQL"]
    direction TB
    M1["fact_card（L1 事实）"]
    M2["scene（L2 场景）"]
    M3["user_persona（L3 画像）"]
    M4["conversation_context_memory（消息历史）"]
    M5["conversation_messages（消息全文索引 · 未来）"]
  end

  subgraph VECTOR["向量存储 · PostgreSQL + pgvector（未来）"]
    direction TB
    V1["fact_vector 表"]
    V2["embedding vector(1536)"]
    V3["HNSW 索引"]
  end

  subgraph EMBED["Embedding 服务（未来）"]
    direction TB
    E1["text-embedding-3-small"]
    E2["或本地 BGE-M3"]
  end

  subgraph SEARCH["检索层（未来）"]
    direction TB
    S1["memory_search 工具"]
    S2["conversation_search 工具"]
    S3["HybridRetriever（BM25 + 向量 + RRF）"]
  end

  MAIN -->|"写入触发"| EMBED
  EMBED -->|"生成向量"| VECTOR
  SEARCH -->|"关键词检索"| MAIN
  SEARCH -->|"向量检索"| VECTOR
  S3 -->|"融合排序"| SEARCH

  classDef mysql fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef vec fill:#fef3c7,stroke:#f59e0b,color:#92400e;
  classDef embed fill:#fce7f3,stroke:#ec4899,color:#831843;
  classDef search fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class M1,M2,M3,M4,M5 mysql;
  class V1,V2,V3 vec;
  class E1,E2 embed;
  class S1,S2,S3 search;
```

### 10.8 扩展改动量预估

| 阶段 | 新建文件 | 修改文件 | 新建表 | 新增依赖 |
|------|---------|---------|--------|---------|
| **v5.1** MySQL FULLTEXT | 0 | 1（`FactCardMapper`） | 0（ALTER TABLE） | 无 |
| **v5.2** 检索工具回归 | 3（`MemorySearchTool`、`ConversationSearchTool`、`RetrievalBudgetGuard`） | 1（`GenieController`） | 0 | 无 |
| **v6** 向量检索 | 4（`VectorStore`、`EmbeddingService`、`FactVectorService`、`FactVectorMapper`） | 1（`FactCardService`） | 1（`fact_vector`） | `pgvector` / `spring-ai` 或 `langchain4j` |
| **v6.1** 混合检索 | 2（`HybridRetriever`、`RRF`） | 1（`MemorySearchTool`） | 0 | 无 |
| **对话消息全文检索** | 2（`ConversationMessages` entity + mapper） | 1（`ExtractContentService`） | 1（`conversation_messages`） | 无 |

---

## 附录：改动量总结

| 类别 | 数量 | 详情 |
|------|------|------|
| 新建文件 | 2 | `Scene.java`、`SceneMapper.java` |
| 修改文件 | 5 | `SceneExtractorImpl`、`ContextInjectorImpl`、`ReadFileTool`、`GenieController`、Agent 层（§7） |
| 删除文件 | 3 | 检索工具 + RetrievalBudgetGuard |
| SQL | 1 条 | 建 `scene` 表 |
| **Phase 2 另计** | — | `MermaidCanvasRendererImpl`、`MemoryTurnWriter`、沙箱 Backend 等 |
| 配置文件 | 0 | `application.yml` 不需要改 |

**总计（Phase 1）**：新建 2，修改 5+，删除 3，1 条 SQL。

### 改动影响面（Phase 1）

```mermaid
flowchart TB
  subgraph NEW["新建"]
    N1["Scene.java"]
    N2["SceneMapper.java"]
  end

  subgraph MOD["修改 Phase 1"]
    M1["SceneExtractorImpl.java"]
    M2["ContextInjectorImpl.java"]
    M3["ReadFileTool.java"]
    M4["GenieController.java"]
  end

  subgraph DEL["删除"]
    D1["MemorySearchTool.java"]
    D2["ConversationSearchTool.java"]
    D3["RetrievalBudgetGuard.java"]
  end

  classDef new fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef mod fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef del fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class N1,N2 new;
  class M1,M2,M3,M4 mod;
  class D1,D2,D3 del;
```

### Phase 2 另计

沙箱线上文件：Canvas、events.jsonl、offload、`SandboxMemoryBackend` 等（**不含 COS**）。