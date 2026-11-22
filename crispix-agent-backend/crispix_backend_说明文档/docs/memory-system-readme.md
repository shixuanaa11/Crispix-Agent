# Crispix 记忆系统 README

> Agent **完整**记忆与上下文体系 — 短期对话、会话任务、长期认知，一页讲清。  
> 相关：[memory-design.md](./memory-design.md)（设计 rationale）· [memory-architecture.md](./memory-architecture.md)（实现细节）· [pgvector-integration.md](./pgvector-integration.md)

---

## 目录

1. [一句话讲清](#1-一句话讲清)
2. [三层记忆模型（全局）](#2-三层记忆模型全局)
3. [全局架构图](#3-全局架构图)
4. [短期记忆（Working Memory）](#4-短期记忆working-memory)
5. [会话记忆（Context Offload）](#5-会话记忆context-offload)
6. [长期记忆（Memory Core · L0–L3）](#6-长期记忆memory-core--l0l3)
7. [LLM 窗口：五段注入 + runtime](#7-llm-窗口五段注入--runtime)
8. [写入 / 读取流程](#8-写入--读取流程)
9. [Agent 工具与下钻](#9-agent-工具与下钻)
10. [存储落点](#10-存储落点)
11. [Provider 与配置](#11-provider-与配置)
12. [落地方案：短期记忆怎么补（不改代码前的决策）](#12-落地方案短期记忆怎么补不改代码前的决策)
13. [快速启动与验收](#13-快速启动与验收)
14. [代码地图与术语表](#14-代码地图与术语表)
15. [演进与退役说明](#15-演进与退役说明)

---

## 1. 一句话讲清

Crispix 记忆系统按 **时间尺度** 分三层，汇入同一个 LLM 上下文窗口：

| 尺度 | 回答什么 | 业界叫法 | Crispix 模块 |
|---|---|---|---|
| **短期** | 刚才第 1、2、3 轮说了啥？ | Working memory / chat history | **`messages[]` + hydrate** |
| **会话** | 这次任务工具调了啥、进度在哪？ | Session memory | **Context Offload**（jsonl + MMD + L3） |
| **长期** | 换一天还认不认识这个用户？ | User / long-term memory | **Memory Core**（L0–L3 + AutoRecall） |

> **命名注意**：Core 内部的 **L0/L1/L2/L3** 是「长期记忆内部分层」，与上表「三层时间尺度」是**不同维度**，下文用 **Core-L0** 等避免混淆。

---

## 2. 三层记忆模型（全局）

### 2.1 职责对照

```mermaid
flowchart TB
  subgraph ST["① 短期记忆 · conversation 级"]
    ST1["近 N 轮 user/assistant 原文"]
    ST2["载体：messages[]"]
    ST3["跨 HTTP 请求：hydrate 恢复"]
  end

  subgraph SE["② 会话记忆 · session 级"]
    SE1["工具摘要 jsonl / refs"]
    SE2["MMD 任务画布"]
    SE3["L3 压缩 messages[]"]
  end

  subgraph LT["③ 长期记忆 · userId 级"]
    LT1["Core-L0 原文沉淀"]
    LT2["Core-L1 fact + 向量"]
    LT3["Core-L2 场景 / Core-L3 画像"]
  end

  ST --> WIN["LLM 上下文窗口"]
  SE --> WIN
  LT --> WIN
```

### 2.2 与腾讯 / Mem0 / LangGraph 对齐

| 尺度 | 腾讯 | Mem0 | LangGraph | Crispix |
|---|---|---|---|---|
| 短期 | OpenClaw **`messages[]` 常驻** | **应用管** conversation history | **checkpointer + messages state** | hydrate → `messages[]`（**v7.1 已接通**，见 [short-term-memory-plan.md](./short-term-memory-plan.md)） |
| 会话 | Context Offload | `run_id` session memory | thread 内 tool state | Offload jsonl + MMD |
| 长期 | Memory Core | `user_id` memory | 另建 long-term store | Core L0–L3 |

腾讯 **没有**独立 L4 滑动窗口 DB 层，是因为宿主进程一直持有 `messages[]`。你们是 **HTTP 无状态**，必须在某处做 **hydrate** —— 这是架构差异，不是 Core/Offload 能替代的。

### 2.3 常见误解

| 误解 | 事实 |
|---|---|
| 「Offload = 短期记忆」 | Offload 管**工具卸载与任务画布**；**近几轮对话原文**靠 `messages[]` + hydrate |
| 「AutoRecall 能代替近几轮」 | AutoRecall 是**语义检索**，不是「固定最近 N 轮 replay」 |
| 「关 L4 = 短期记忆已解决」 | L4 关后需 **legacy/checkpoint hydrate**；v7.1 已在 `memory.enabled=true` 时接通 |
| 「Core-L0 就是短期记忆」 | Core-L0 是**长期沉淀 + 按需检索**；写入异步检索，不能当默认 replay |

---

## 3. 全局架构图

### 3.1 端到端：三层 → 窗口

```mermaid
flowchart TB
  subgraph REQ["每轮 HTTP 请求"]
    H[Handler]
    HY["history().hydrate()<br/>★ 短期：恢复 messages[]"]
    RUN[Agent ReAct 循环]
    H --> HY --> RUN
  end

  subgraph ST_LAYER["① 短期记忆"]
    MSG["messages[]<br/>user / assistant / tool"]
    OBS["observation_mask<br/>远期 tool 折叠"]
    L3["offload-L3<br/>窗口满时压缩 messages[]"]
    MSG --> OBS --> L3
  end

  subgraph SE_LAYER["② 会话记忆 · Offload"]
    JSONL["offload jsonl + refs"]
    MMD["MMD 画布"]
    L15["L1.5 门神"]
    JSONL --> L15 --> MMD
  end

  subgraph LT_LAYER["③ 长期记忆 · Core"]
    L0["Core-L0"]
    L1["Core-L1 + 向量"]
    L2["Core-L2 scene"]
    L3P["Core-L3 persona"]
    AR["AutoRecall"]
    L0 --> L1 --> L2 --> L3P --> AR
  end

  subgraph INJ["ContextInjector · 注入"]
    SYS["system：persona + scene + task_state"]
    PRE["user prepend：recalled + session_context"]
  end

  subgraph WIN["LLM 上下文窗口"]
    W1["~20% stable"]
    W2["~20% focus"]
    W3["dynamic prepend"]
    W4["~60% runtime messages[]"]
  end

  HY --> MSG
  RUN --> MSG
  RUN --> JSONL
  L3P --> SYS
  L2 --> SYS
  MMD --> SYS
  AR --> PRE
  JSONL --> PRE
  MSG --> W4
  SYS --> W1
  MMD --> W2
  PRE --> W3
```

### 3.2 模块与存储

```mermaid
flowchart LR
  MP[MemoryPipeline 门面]

  subgraph ST_MOD["短期"]
    HH[HistoryHydrator]
    LH[LegacySessionHydrator]
    HH --> LH
  end

  subgraph SE_MOD["会话 · Offload"]
    OM[OffloadManager]
    CB[CanvasBuilder]
    L3C[OffloadL3Compressor]
  end

  subgraph LT_MOD["长期 · Core"]
    CMP[CoreMemoryPipeline]
    AR2[AutoRecall]
    PG[(pg/sqlite)]
  end

  CI[ContextInjector]

  MP --> HH
  MP --> OM
  MP --> CMP
  MP --> CI
  OM --> CB
  OM --> L3C
  CMP --> PG
  AR2 --> PG
  CI --> CMP
  CI --> OM
```

---

## 4. 短期记忆（Working Memory）

### 4.1 是什么

**当前 conversation 内，最近若干轮 user/assistant（及必要时 tool）对话**，按时间顺序留在 `messages[]`，供 LLM 直接续聊。

- **同一次 HTTP 请求内**（ReAct 多步）：`messages[]` 自动累积 ✅  
- **跨 HTTP 请求**（用户连发多条消息）：需 **hydrate** 把历史灌回 `messages[]` ⚠️

### 4.2 当前实现状态（v7.1）

> 详细方案与示例：[short-term-memory-plan.md](./short-term-memory-plan.md)

| 组件 | 作用 | `memory.enabled=true` + `context_memory=false` |
|---|---|---|
| `messages[]` | 运行时对话缓冲 | 单请求内 ✅ |
| `StandardHistoryHydrator` | hydrate 编排（L4 → checkpoint → legacy） | **已装配** ✅ |
| `ConversationCheckpointService` | Phase 2：读写 `conversation_checkpoint` | 代码就绪；`checkpoint_enabled=true` 时启用 |
| `LegacySessionHydrator` | Phase 1：从 `message_session`+`message_result` 重建近 N 轮 | checkpoint miss 时 fallback ✅ |
| `NoOpHistoryHydrator` | 空实现 | 仅当 memory 与 context_memory **均** false |
| `ObservationMaskingService` | 折叠远期冗长 tool 输出 | ✅ |
| `OffloadL3Compressor` | token 超阈值压缩 `messages[]` | ✅ |

**hydrate 优先级**（`StandardHistoryHydrator`）：

1. `context_memory.enabled` → L4 快照（若仍开启）  
2. `short_term.checkpoint_enabled` → `conversation_checkpoint`  
3. fallback → `LegacySessionHydrator`（`session_memory.max_turns`）

### 4.3 窗口内如何「不丢」（单请求内）

| 机制 | 触发 | 保护什么 |
|---|---|---|
| 无压缩 | token < 50% 窗口 | 全部 messages |
| observation_mask | 每 step 前 | **最近 6 条**不折叠 |
| offload-L3 mild | ≥ 50% | 替换**较早** tool_result 为摘要 |
| offload-L3 aggressive | ≥ 85% | 头删 + MMD/history 补偿，**保留尾部** |
| offload-L3 emergency | ≥ 95% | 保留 `messages[0]` 用户锚点 |

### 4.4 与旧版 L4 的关系

| | 旧 L4 `context_memory` | 目标「短期记忆层」 |
|---|---|---|
| 本质 | 短期记忆 hydrate + MySQL 快照 | 短期记忆 hydrate |
| 存储 | `conversation_context_memory` + Redis | ChatMessage **或** conversation checkpoint |
| 注入 | recentTurns → `messages[]` | 同：recentTurns → `messages[]` |
| 与 Core | 并行，易双轨 | **只 hydrate，不写 L4 快照** |
| 与 Offload | 独立 | L3 仍负责单请求内控长 |

**结论**：需要恢复的是 **「hydrate 近几轮到 messages[]」**，不是整个 L4 产品形态。L4 的 MySQL 快照、Redis、ratio 压缩可退役；**hydrate 职责必须保留**（换实现）。

---

## 5. 会话记忆（Context Offload）

### 5.1 是什么

**单次 session / 长任务** 的工作态：工具输出太大，不能全留窗口，卸载到文件，用轻量索引留在 context。

**不是**「用户刚才那句话是什么」——那是短期记忆。

### 5.2 链路

| 阶段 | 做什么 | 产出 |
|---|---|---|
| Offload-L1 | 工具结果写摘要 | `offload-{sessionId}.jsonl` + `refs/` |
| L1.5 门神 | 是否长任务、切换画布 | `mmds/*.mmd` 激活 |
| Offload-L2 | LLM 维护 MMD + node_mapping | 任务进度图 |
| Offload-L3 | 压缩 `messages[]` | 控 token，配合短期记忆 |

### 5.3 注入

| 占位符 | 内容 |
|---|---|
| `{{task_state}}` | 活跃 MMD 画布 |
| `{{session_context}}` | 日期 + 最近 N 条**工具摘要**（非对话原文） |

详见 §5.3 MMD 与 [memory-design §5.3](./memory-design.md#53-图结构辨析mmd-任务画布-vs-知识图谱)。

---

## 6. 长期记忆（Memory Core · L0–L3）

### 6.1 是什么

**跨 session**（workspaceId = userId）的认知沉淀：原文存档 → 结构化 fact → 场景叙事 → 用户画像。

### 6.2 内部分层

| 层 | 内容 | 存储 | 注入 |
|---|---|---|---|
| **Core-L0** | 消毒对话原文 | DB + `conversations/*.jsonl` | 一般不注入；`conversation_search` |
| **Core-L1** | persona / episodic / instruction | DB + 向量 + `records/*.jsonl` | AutoRecall + `memory_search` |
| **Core-L2** | 场景叙事 | `scene_blocks/*.md` | system 场景导航 |
| **Core-L3** | 用户画像 | `persona.md` | system `<user-persona>` |

### 6.3 写入与读取

- **写**：`agent_end` → L0 同步；L1/L2/L3 **异步**（warm-up 节流）  
- **读**：每轮 `AutoRecall`（≤5 条 / 2000 字 / 5s 超时）+ 可选 Agent 工具下钻  

**不能替代短期记忆的原因**：L1 有抽取延迟；AutoRecall 按 query 语义搜，不保证「上一句原话」必现。

---

## 7. LLM 窗口：五段注入 + runtime

腾讯式 **三段式 + runtime**（对齐 [腾讯深度解析](../crispix_backend_说明文档/crispix_agent/上下文系统/tencentdb-agent-memory-深度解析.md) §6）：

```mermaid
flowchart TB
  subgraph WIN["LLM 上下文窗口"]
    direction TB
    S["stable ~20%<br/>persona + scene + tools-guide"]
    F["focus ~20%<br/>MMD task_state"]
    D["dynamic prepend<br/>recalled_memory + session_context"]
    R["runtime ~60%<br/>messages[] ← 短期记忆主载体"]
  end
  S --> F --> D --> R
```

| 占位符 | 记忆尺度 | 来源 |
|---|---|---|
| `{{user_persona}}` | 长期 | Core-L3 |
| `{{scene}}` | 长期 | Core-L2 索引 |
| `{{task_state}}` | 会话 | MMD |
| `{{recalled_memory}}` | 长期 | AutoRecall |
| `{{session_context}}` | 会话 | offload jsonl tail |
| `messages[]` | **短期** | hydrate + 当轮 ReAct |

---

## 8. 写入 / 读取流程

### 8.1 写入（一轮结束）

```mermaid
sequenceDiagram
  participant U as 用户
  participant A as Agent
  participant ST as messages[] 短期
  participant SE as Offload
  participant LT as Core

  U->>A: 新消息
  A->>ST: 追加 user/assistant/tool
  A->>SE: 工具结果 → jsonl/refs
  A->>LT: finishTurn → Core-L0 双写
  Note over LT: 异步 L1/L2/L3
```

### 8.2 读取（下一轮开始）

```mermaid
sequenceDiagram
  participant H as Handler
  participant HY as hydrate 短期
  participant CI as ContextInjector
  participant AR as AutoRecall
  participant LLM as LLM

  H->>HY: 恢复近 N 轮到 messages[]
  Note over HY: ★ 当前 L4 关 = skipped
  H->>CI: build 注入块
  CI->>AR: 长期召回
  CI->>CI: 会话 jsonl tail
  H->>LLM: system + prepend + messages[]
```

---

## 9. Agent 工具与下钻

长期记忆不够时主动查（`core.enabled=true`）：

| 工具 | 尺度 | 数据源 |
|---|---|---|
| `memory_search` | 长期 | Core-L1 |
| `conversation_search` | 长期 | Core-L0 原文 |
| `read_file` | 长期 | Core-L2 场景全文 |

合计 ≤3 次/轮（`RetrievalBudgetGuard`）。

下钻路径：`AutoRecall → memory_search → conversation_search → read_file`

---

## 10. 存储落点

| 尺度 | 路径 / 表 | 说明 |
|---|---|---|
| 短期 | `message` / `message_session`（MySQL） | hydrate 数据源（legacy） |
| 短期（规划） | conversation checkpoint（待定） | 见 §12 |
| 会话 | `.memory/context-offload/` | jsonl / refs / mmd |
| 长期 | `.memory/memory-core/` + pg/sqlite | L0–L3 + 向量 |

---

## 11. Provider 与配置

前缀：`autobots.autoagent`

### 11.1 三层开关（推荐理解方式）

| 尺度 | 关键配置 | 推荐值 |
|---|---|---|
| **短期** | `context_memory.enabled` + hydrate 实现 | 见 §12（L4 关，改用 legacy/checkpoint） |
| **会话** | `agent.memory.enabled` + `offload.l3_enabled` | `true` / `true` |
| **长期** | `agent.memory.core.enabled` + `vector.provider` | `true` / `pgvector` |

### 11.2 当前 yml 与缺口

```yaml
agent.memory.enabled: true          # 会话 Offload + Core 注入
agent.memory.core.enabled: true     # 长期 Core
context_memory.enabled: false       # L4 关 → hydrate NoOp ★ 短期缺口
offload.l3_enabled: true            # 会话内 L3 压缩
session_memory.max_turns: 20        # legacy hydrate 用，现未接通
```

### 11.3 Core / Offload / Vector 配置

（与 v7 相同，详见原 §11.2–11.5；完整键见 [附录配置树](#附录配置树速查)）

**Core**（`agent.memory.core.*`）：`recall_timeout_ms`、`every_n_conversations`、`idle_flush_ms`、L2/L3 定时器等。

**Offload**（`agent.memory.offload.*`）：`l2_null_threshold`、`l3_*_threshold` 等。

**Vector**（`agent.memory.vector.*`）：`provider: pgvector`、`embedding.api_key`（**生产必填**）。

**短期相关**：

| 配置键 | 默认 | 说明 |
|---|---|---|
| `agent.memory.short_term.checkpoint_enabled` | `false` | Phase 2：写/读 `conversation_checkpoint` |
| `agent.memory.short_term.max_messages` | `200` | checkpoint 单 conversation 最多 message 条数 |
| `session_memory.max_turns` | `8` | Phase 1 legacy fallback 最多回放轮数 |
| `session_memory.max_assistant_chars_per_turn` | `16000` | legacy 每轮 assistant 截断 |
| `context_memory.max_recent_turns` | `10` | 仅 `context_memory.enabled=true` 时 L4 滑窗 |
| `context_memory.observation_mask.*` | — | 折叠远期 tool；与 L4 开关无关 |

---

## 12. 落地方案：短期记忆（v7.1 已实现）

> **完整文档**：[short-term-memory-plan.md](./short-term-memory-plan.md)

### 12.1 与记忆体系契合方式

| 层 | 写入 | 读取 | 与 hydrate 关系 |
|---|---|---|---|
| **短期** | `finishTurn` → checkpoint；产品表供 legacy | 回合开始 `hydrate()` | 填充 `messages[]` 约 60% 窗口 |
| **会话** | 工具 → offload jsonl | `session_context` / MMD | L3 压缩 messages，**不替代** hydrate |
| **长期** | `finishTurn` → Core L0 | AutoRecall / persona / scene | 语义召回，不保证近几轮原话 |

**hydrate 优先级**：L4（若开）→ checkpoint（若开）→ legacy fallback。

### 12.2 阶段状态

| 阶段 | 状态 | 说明 |
|---|---|---|
| Phase 1 legacy | **已上线** | `memory.enabled=true` 即装配；无需新表 |
| Phase 2 checkpoint | **代码就绪** | 执行 [DDL](./ddl/conversation_checkpoint.sql) + `checkpoint_enabled: true` |

React / Plan-Solve 共用 checkpoint；Plan 任务态仍用 `message_plan`。

### 12.3 不要做什么

| 方案 | 不建议原因 |
|---|---|
| 原样重启完整 L4 | 与 v7 终态冲突、双轨 |
| 只靠 AutoRecall | 不能保证近几轮原话 |
| 对话原文塞进 Offload jsonl | 职责混淆 |

### 12.4 决策与验收

| 目标 | 选择 |
|---|---|
| 内测 | Phase 1 only |
| 生产 + tool 链 replay | Phase 1 + Phase 2 |

1. 同 conversation 连聊 3 轮能引用第 1 轮  
2. 新 session 仍 AutoRecall 命中 L1  
3. 长工具链 MMD 仍注入  
4. hydrate 后 token 预算合理  

---

## 13. 快速启动与验收

### 13.1 推荐配置（v7.1）

```yaml
autobots:
  autoagent:
    agent:
      memory:
        enabled: true
        short_term:
          checkpoint_enabled: false   # 执行 DDL 后改 true
          max_messages: 200
        core:
          enabled: true
        vector:
          provider: pgvector
          embedding:
            api_key: ${EMBEDDING_API_KEY}
    context_memory:
      enabled: false    # L4 快照关；hydrate 由 legacy/checkpoint 承担
    session_memory:
      max_turns: 8      # legacy fallback 回放轮数
```

### 13.2 pgvector 本地

见 [pgvector-integration.md](./pgvector-integration.md)；Docker `pgvector/pgvector:pg16`，端口 5433。

### 13.3 验收清单

| # | 尺度 | 测什么 |
|---|---|---|
| 1 | 短期 | 同 conversation 多轮不失忆（Phase 1 legacy；Phase 2 + checkpoint） |
| 2 | 会话 | 10+ 工具调用后 MMD + task_state 非空 |
| 3 | 长期 | 新 session + 同 userId，AutoRecall 命中偏好 |
| 4 | 长期 | `memory_search` / `conversation_search` 可用 |

---

## 14. 代码地图与术语表

### 14.1 代码地图

| 尺度 | 职责 | 类 |
|---|---|---|
| 门面 | 统一入口 | `MemoryPipeline` |
| **短期** | hydrate | `HistoryHydrator` · `StandardHistoryHydrator` · `LegacySessionHydrator` · `ConversationCheckpointService` |
| **会话** | offload | `OffloadManager` · `CanvasBuilder` · `OffloadL3Compressor` · `MmdInjector` |
| **长期** | core | `CoreMemoryPipeline` · `AutoRecall` · `PgVectorMemoryStore` |
| 注入 | 五段块 | `ContextInjector` |
| 写入 | 回合结束 | `MemoryWriterImpl` |
| 工具 | 下钻 | `MemorySearchTool` · `ConversationSearchTool` |

### 14.2 术语表

| 术语 | 含义 |
|---|---|
| **短期记忆** | 近 N 轮对话在 `messages[]`；跨请求靠 hydrate |
| **会话记忆** | Offload：工具摘要、MMD、L3 压缩 |
| **长期记忆** | Core L0–L3 + AutoRecall |
| **L4** | 旧版 `context_memory` 滑动窗口（含 MySQL 快照）；hydrate 能力需保留，快照可退役 |
| **hydrate** | 回合开始把历史灌进 Agent `messages[]` |
| **Core-Lx** | 长期记忆内部分层（勿与 Offload-Lx 混淆） |
| **Offload-Lx** | 会话 offload 内部分阶段（L1.5/L2/L3 等） |

---

## 15. 演进与退役说明

| 能力 | 状态 | 说明 |
|---|---|---|
| L4 MySQL 快照 | **退役** | `context_memory.enabled=false` |
| L4 hydrate 职责 | **v7.1 已迁移** | legacy + 可选 `conversation_checkpoint` |
| 旧 ContextCompressionService | **bypass** | offload-L3 替代 |
| Core + Offload | **主路径** | v7 终态 |

**v7 完整终态 = 短期 hydrate + 会话 Offload + 长期 Core**（三者缺一不可）。

---

## 附录：配置树速查

```yaml
autobots:
  autoagent:
    session_memory:                   # ★ 短期 Phase 1
      max_turns: 10
      max_assistant_chars_per_turn: 16000
    context_memory:                   # L4 快照 — 保持 false
      enabled: false
    context:
      compression_enabled: false
    agent:
      memory:
        enabled: true                 # 会话 Offload + 注入门面
        core: { ... }                 # 长期
        offload: { ... }              # 会话
        vector: { ... }
        # short_term:                 # Phase 2 规划
        #   mode: legacy | checkpoint
        #   max_recent_turns: 10
```

---

*文档版本：v7.1 · 三层记忆模型 · 2026-08*
