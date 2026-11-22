# Crispix 记忆系统设计思路

> 本文档说明记忆系统**为什么这样设计**，而非如何配置或部署。  
> 配套文档：[memory-system-readme.md](./memory-system-readme.md)（使用指南）· [memory-architecture.md](./memory-architecture.md)（架构细节）· [pgvector-integration.md](./pgvector-integration.md)（PG 落地）

---

## 目录

1. [设计目标与边界](#1-设计目标与边界)
2. [三层记忆模型（时间尺度）](#2-三层记忆模型时间尺度)
3. [总体设计哲学](#3-总体设计哲学)
4. [分层记忆模型（L0–L3）](#4-分层记忆模型l0l3)
5. [双链路架构](#5-双链路架构)
6. [写入侧设计](#6-写入侧设计)
7. [读取侧设计](#7-读取侧设计)
8. [检索策略设计](#8-检索策略设计)
9. [存储与 Provider 设计](#9-存储与-provider-设计)
10. [上下文预算与注入设计](#10-上下文预算与注入设计)
11. [Agent 工具与三层下钻](#11-agent-工具与三层下钻)
12. [与业界方案对比](#12-与业界方案对比)
13. [演进历程与退役决策](#13-演进历程与退役决策)
14. [已知取舍与后续方向](#14-已知取舍与后续方向)

---

## 1. 设计目标与边界

### 1.1 要解决什么

Agent 在长时间运行中面临三个本质不同、**时间尺度不同**的记忆问题：

| 问题 | 尺度 | 失败表现 |
|---|---|---|
| **近几轮说了啥** | 短期（conversation） | 第 3 轮忘了第 1 轮原话 |
| **这次任务做到哪** | 会话（session） | 工具链太长爆窗；断点丢失 |
| **换天还认不认识你** | 长期（userId） | 偏好、项目背景反复丢失 |

单一「向量库 + fact 抽取」只能做好长期；**短期靠 `messages[]` + hydrate**，**会话靠 Offload** —— 三者缺一不可。

### 1.2 不做什么（边界）

为控制复杂度，v7 明确**不做**：

- **知识图谱（KG）**：跨 session 实体—关系—实体存储与多跳推理（对比 Zep Graphiti）——**注意**：Offload 的 **MMD 任务画布**是任务进度图，不属于 KG，见 [§5.3](#53-图结构辨析mmd-任务画布-vs-知识图谱)
- 时态记忆（valid_at / invalid_at 版本链）
- 多 Agent 共享记忆池（workspace 仅 userId/sessionId 隔离）
- 独立记忆微服务（嵌入式 Spring Bean，与 Agent 同进程）

这些能力可在 V2 按需引入，但 MVP 阶段会显著增加运维与一致性成本。

### 1.3 非功能性目标

| 维度 | 目标 | 设计手段 |
|---|---|---|
| **延迟** | 召回不拖慢首 token | AutoRecall 5s 超时 + 独立线程池；L1/L2/L3 全异步 |
| **可靠性** | 检索失败不阻塞对话 | 超时/异常 → 空注入，用户仍可正常对话 |
| **可恢复** | DB 损坏可重建 | L0/L1 JSONL 双写为真源 |
| **可替换** | 本地 / 生产切换成本低 | Provider 抽象 + yml 一键选路 |
| **可控性** | LLM 不能无限检索 | 每轮检索工具 ≤3 次硬拦截 |

---

## 2. 三层记忆模型（时间尺度）

> 使用指南与全局架构图见 **[memory-system-readme.md §2–§3](./memory-system-readme.md#2-三层记忆模型全局)**。  
> 落地方案见 **[short-term-memory-plan.md](./short-term-memory-plan.md)**（Phase 1/2 已实现）。

### 2.1 三层职责

```mermaid
flowchart LR
  subgraph P1["① 短期 · Working Memory"]
    A1["近 N 轮对话原文"]
    A2["messages[] + hydrate"]
  end

  subgraph P2["② 会话 · Session / Offload"]
    B1["工具 jsonl + refs"]
    B2["MMD + L3 压缩"]
  end

  subgraph P3["③ 长期 · Core"]
    C1["L0–L3 + AutoRecall"]
  end

  P1 --> WIN["LLM 窗口"]
  P2 --> WIN
  P3 --> WIN
```

| 尺度 | Crispix 模块 | 隔离键 | 业界对照 |
|---|---|---|---|
| **短期** | `HistoryHydrator` → `messages[]` | `conversationId` | LangGraph checkpointer / Mem0 conversation |
| **会话** | Context Offload | `sessionId` | Mem0 `run_id` / 腾讯 offload |
| **长期** | Memory Core | `userId`（匿名→sessionId） | Mem0 `user_id` / 腾讯 core |

### 2.2 为何 Offload ≠ 短期记忆

| | 短期记忆 | 会话记忆（Offload） |
|---|---|---|
| 内容 | user/assistant **对话** | tool 摘要、任务**进度** |
| 载体 | `messages[]` | jsonl / mmd / L3 作用对象 |
| 跨 HTTP | **hydrate 恢复** | jsonl 追加；MMD 注入 |
| 典型 query | 「刚才我说什么」 | 「下一步做到哪了」 |

Offload 的 L3 **操作** `messages[]`，但**不负责**跨请求把上一轮对话装回来 —— 那是短期 hydrate 的职责。

### 2.3 短期记忆实现状态（v7.1 已落地）

`memory.enabled=true` 时 `MemoryPipeline` 装配 `StandardHistoryHydrator`，**跨 HTTP 短期层已接通**：

| 阶段 | 机制 | 状态 |
|---|---|---|
| Phase 1 | `LegacySessionHydrator`（`session_memory.max_turns`） | **默认**；checkpoint miss 时 fallback |
| Phase 2 | `conversation_checkpoint`（`finishTurn` 写 / `hydrate` 读） | 代码就绪；需 DDL + `checkpoint_enabled=true` |

L4 **快照**仍建议退役；**hydrate 职责**由 legacy/checkpoint 承担，与 Memory Core / Offload **并行不冲突**。  
方案与示例：[short-term-memory-plan.md](./short-term-memory-plan.md)

### 2.4 与「Core 内 L0–L3」的关系

两套「分层」正交：

| 维度 | 层次 | 含义 |
|---|---|---|
| **时间尺度** | 短期 / 会话 / 长期 | 本文 §2 |
| **长期内部分层** | Core-L0 … Core-L3 | 本文 §4 |

Core-L0 存长期原文副本，**不能**默认替代短期 `messages[]` replay。

---

## 3. 总体设计哲学

### 3.1 对齐生产 Agent Memory 范式

参考腾讯 Agent Memory / 主流生产实践，我们采纳以下范式：

1. **原文保留 + 结构化抽取**：L0 存消毒原文，L1 存可检索 fact，不互相替代
2. **结构化库 + 扩展向量**：标量与向量同库（pg/sqlite），避免独立向量库双写
3. **被动召回 + 主动下钻**：默认 AutoRecall 注入；不够时 LLM 调工具深查
4. **渐进披露**：system 只给索引与摘要；全文通过 `read_file` / `conversation_search` 按需加载

### 3.2 五条设计原则

#### 原则一：读写解耦

```
写入：事件驱动（agent_end）→ 异步沉淀
读取：查询驱动（每轮 user query）→ 即时召回
```

写入链路可以慢（秒级 LLM 抽取），读取链路必须快且有硬超时。二者通过 **store 抽象** 解耦，而非共用同一套同步逻辑。

#### 原则二：数据体与检索索引分离抽象

| 抽象 | 职责 | 为何分离 |
|---|---|---|
| `MemoryRecordStore` | L0/L1 CRUD、L0 关键词检索 | 数据一致性、事务、JSONL 双写 |
| `MemoryVectorStore` | 向量 upsert、混合 search | 检索算法、RRF、provider 差异 |

pgvector/sqlite 下二者**同库实现**，但接口仍分离——这样 vikingdb 备选链路（JSONL 数据体 + 独立向量库）无需改上层 pipeline。

#### 原则三：Context 是稀缺资源

LLM 的 attention 预算是有限的（lost-in-middle、长 context 降质）。设计上的每一层都在回答：**什么信息默认进窗？什么按需拉？什么永远不进？**

| 内容 | 默认进窗？ | 理由 |
|---|---|---|
| persona.md（≤2000 字） | ✅ system | 稳定、高信号、全局适用 |
| scene 导航（索引） | ✅ system | 轻量目录，引导 LLM 深读 |
| AutoRecall（≤5条/2000字） | ✅ user prepend | 与当前 query 相关 |
| L0 原文 | ❌ | 体积大；`conversation_search` 按需 |
| scene 全文 | ❌ | `read_file` 按需 |
| 工具原始输出 | ❌ | offload 摘要 + L3 压缩 |

#### 原则四：失败优雅降级

记忆系统是**增强能力**，不是**硬依赖**：

- AutoRecall 超时 → 跳过注入，对话继续
- embedding 失败 → 目标降级写纯 sparse（规划中）/ 跳过该条
- L1.5 门神连续失败 → failSafe，不再反复触发 MMD
- 检索预算耗尽 → 工具返回拒绝文案，LLM 基于已有 context 回答

#### 原则五：嵌入式优先，运维最简

Crispix 是 Spring Boot 单体 Agent 后端，记忆系统作为 Bean 嵌入，而非独立 SaaS。因此主方案选 **pg + pgvector 单库**，而非「MySQL + Redis + 独立向量库 + 独立记忆服务」的多组件拓扑。

---

## 4. 分层记忆模型（L0–L3）

### 4.1 为何需要四层

```mermaid
flowchart TB
  RAW["L0 原文<br/>证据层"]
  FACT["L1 结构化 fact<br/>检索层"]
  SCENE["L2 场景叙事<br/>组织层"]
  PERSONA["L3 用户画像<br/>压缩层"]

  RAW -->|"LLM 抽取 + 去重"| FACT
  FACT -->|"按场景聚合"| SCENE
  SCENE -->|"跨场景蒸馏"| PERSONA

  RAW -.->|"conversation_search"| TOOL1["按需原文"]
  FACT -.->|"memory_search"| TOOL2["按需 fact"]
  SCENE -.->|"read_file"| TOOL3["按需全文"]
  PERSONA -.->|"system 注入"| SYS["默认进窗"]
```

| 层 | 回答的问题 | 若省略会怎样 |
|---|---|---|
| **L0** | 「用户原话怎么说？」 | 无法核实、无法追时间线、抽取错误无法纠错 |
| **L1** | 「有哪些可检索的 fact？」 | 每次靠全文检索，噪声大、成本高 |
| **L2** | 「这些 fact 属于哪个故事线？」 | fact 碎片化，LLM 难以理解项目脉络 |
| **L3** | 「一句话描述这个用户」 | 每轮靠向量搜 persona 类 fact，慢且不稳定 |

### 4.2 L1 三类记忆的设计意图

| 类型 | 语义 | 更新频率 | 检索优先级 |
|---|---|---|---|
| `persona` | 稳定属性（身份、偏好、技术栈） | 低 | 高（影响全局行为） |
| `episodic` | 事件节点（项目里程碑、决策） | 中 | 中（按 query 相关度） |
| `instruction` | 规则约束（「不要用 React」） | 低 | 高（类似 system rule） |

三类分 type 存储，支持 `memory_search(type=...)` 过滤——避免 episodic 噪声淹没 instruction。

### 4.3 L2 与 L3 为何落文件而非 DB

- **L2 scene_blocks**：Markdown 文件，人类可读、可 grep、可直接 `read_file` 给 LLM
- **L3 persona.md**：全局一份、≤2000 字、版本备份在 `.backup/`

二者更新频率低（分钟~小时级），不需要 SQL 事务；文件形态便于 Prompt 直接读取和运维人工审查。

---

## 5. 双链路架构

### 5.1 Memory Core vs Context Offload

| 维度 | Memory Core | Context Offload |
|---|---|---|
| **生命周期** | 跨 session（workspaceId = userId） | 单 session |
| **触发** | agent_end → 异步 L1/L2/L3 | 工具调用实时写 jsonl |
| **存储** | pg/sqlite + JSONL + md 文件 | jsonl + refs/ + mmd/ |
| **召回** | AutoRecall + memory tools | session_context tail + MMD |
| **压缩** | 无（靠分层 + 按需下钻） | offload-L3 三级压缩 |

**为何不合并？**

- Offload 数据**体量大、时效短、结构化差**（工具 stdout），不适合进 L1 向量库
- Core 数据**体小、价值长、需去重**，不适合每轮工具调用都触发抽取
- 合并会导致 L1 被工具噪声污染，或 offload 丢失长任务断点信息

### 5.2 注入侧统一编排

`ContextInjector` 是唯一注入入口，按 **稳定 / 动态** 分两路：

```mermaid
flowchart LR
  subgraph STABLE["稳定层 → system append"]
    P["persona.md"]
    S["scene 导航"]
    T["MMD task_state"]
  end

  subgraph DYNAMIC["动态层 → user prepend"]
    R["AutoRecall"]
    C["session_context"]
  end

  STABLE --> PROMPT["Prompt 模板占位符"]
  DYNAMIC --> PROMPT
```

**设计意图**：

- **system 放「慢变 + 全局」**：persona、场景目录、任务画布——不随每条 user message 重复拼接
- **user prepend 放「快变 + 本轮相关」**：召回记忆、当前 session 工具摘要——与 query 强绑定

### 5.3 「图结构」辨析：MMD 任务画布 vs 知识图谱

文档与腾讯 Agent Memory 资料中多次出现「图结构」，在 Crispix 里**至少指三种不同东西**。混用会导致误以为「已有知识图谱」或「Core L2 也是图」。

#### 三种「图」对照

| 名称 | 所在链路 | 是否已实现 | 是什么 |
|---|---|---|---|
| **MMD 任务画布** | Context Offload · L2 | ✅ 已实现 | Mermaid 节点图：任务步骤 + status + `node_id` |
| **Core L2 scene_blocks** | Memory Core · L2 | ✅ 已实现 | Markdown 场景叙事 + 索引，**不是图** |
| **知识图谱（KG）** | Memory Core（设想） | ❌ 未实现 | 实体—关系—实体（如 用户→prefers→React） |

腾讯 offload 文档中的「**卸载 + 图结构 + 压缩**」，「图结构」指 **MMD 任务画布**，不是 Knowledge Graph。

#### MMD 任务画布（已实现，对齐腾讯）

**定位**：单 session 长任务的**进度索引图**——告诉 Agent「做到哪了、别重复什么、断点在哪」。

```mermaid
flowchart LR
  TC["tool_call"] --> JSONL["offload.jsonl<br/>node_id=null"]
  JSONL --> L15["L1.5 门神<br/>TaskBoundaryJudge"]
  L15 --> MMD["mmds/*.mmd<br/>Mermaid 画布"]
  MMD --> CB["CanvasBuilder<br/>LLM patch + node_mapping"]
  CB --> JSONL2["jsonl 回填 node_id"]
  MMD --> INJ["MmdInjector<br/>{{task_state}}"]
```

| 要素 | 说明 |
|---|---|
| **节点** | 宏观任务步骤（done / doing / paused / blocked） |
| **边** | Mermaid 流程方向，表示步骤先后或分支 |
| **node_id** | 画布节点 ID，回填到 jsonl，关联 `tool_call_id` |
| **result_ref** | 工具原文在 `refs/`，图只留摘要，按需深读 |
| **触发** | `node_id=null` ≥ 4 或 L2 超时；L1.5 判定长任务后才激活画布 |

**代码映射**（对齐腾讯 `l2-prompt.ts` / `CanvasBuilder` / `mmd-injector.ts`）：

| 类 | 职责 |
|---|---|
| `TaskBoundaryJudge` | L1.5 任务边界、创建/切换 mmd |
| `CanvasBuilder` | L2 维护画布、`node_mapping` 回填 |
| `MmdInjector` | 注入 `<current_task_context>` |
| `L2Prompt` / `L2LlmExecutor` | LLM 输出 replace_blocks / write |

#### 知识图谱（未实现，V2 候选）

**定位**：跨 session 的**实体关系网**——回答「A 和 B 什么关系」「项目技术栈依赖链」。

与 MMD 对比：

| 维度 | MMD 任务画布 | 知识图谱 |
|---|---|---|
| 粒度 | session / 单次长任务 | userId 级长期 |
| 节点语义 | 任务步骤 | 人、项目、技术、事件 |
| 边语义 | 流程先后 | prefers、works_on、uses、depends_on |
| 时态 | 一般无 invalid_at | 常需 valid_at / invalid_at |
| 典型 query | 「接下来该做什么」 | 「Crispix 用什么数据库」 |
| 检索 | 注入整份 mmd | 多跳遍历 + 可选 `graph_search` |

二者**互补而非替代**：MMD 管「这次任务怎么续」；KG 管「跨会话实体关系怎么推」。

#### Core L2 scene_blocks 不是图

Memory Core 的 L2 产出 `scene_blocks/{场景名}.md` 是**按场景组织的叙事文档**，`scene_index.json` 只是导航索引。与 Offload 的 MMD **同名 L2、不同链路、不同形态**：

| | Offload L2 | Core L2 |
|---|---|---|
| 产物 | `mmds/*.mmd` | `scene_blocks/*.md` |
| 形态 | Mermaid 图 | Markdown 叙事 |
| 生命周期 | 单 session | 跨 session |
| 用途 | 任务断点续做 | 场景故事线下钻 |

#### 术语约定（后续文档统一）

| 推荐写法 | 避免 |
|---|---|
| **MMD 任务画布** / **任务图** | 笼统说「L2 图」 |
| **scene_blocks** / **场景叙事** | 把 scene_blocks 叫「知识图」 |
| **知识图谱（KG）** | 把 MMD 叫「知识图谱」 |

---

## 6. 写入侧设计

### 6.1 事件驱动 + 异步抽取

```mermaid
sequenceDiagram
  participant U as 用户
  participant A as Agent
  participant W as MemoryWriter
  participant C as CorePipeline
  participant L as L1/L2/L3 异步任务

  U->>A: 提问
  A->>A: ReAct 循环
  A->>W: finishTurn
  W->>C: recordMessage (L0 同步)
  Note over C: 毫秒级，不阻塞
  C-->>L: 异步触发 L1（warm-up 节流）
  L->>L: extract → dedup → index
  L->>L: L2 scene / L3 persona（定时器）
  A->>U: 响应（L1 可能尚未完成）
```

**关键决策**：L0 **同步双写**（保证下一轮 AutoRecall 的 L0 回退有数据）；L1+ **异步**（LLM 抽取耗时长，不能挡用户）。

### 6.2 Warm-up 节流（1→2→4→8→N）

新用户/session 前几条对话信息密度低，频繁跑 L1 LLM 浪费且产出噪声。

| 阶段 | 阈值 | 意图 |
|---|---|---|
| 第 1 次 | 1 条消息 | 快速捕获首条高价值信息 |
| 第 2 次 | 2 条 | 略增间隔 |
| … | 指数递增 | 避免早期过度抽取 |
| 稳态 | every_n_conversations（默认 5） | 平衡成本与新鲜度 |

另有 **idle_flush_ms** 兜底：用户离开但 session 有待处理 L0 时，定时器触发 L1。

### 6.3 L1 抽取 + 去重（store/update/merge/skip）

**两步式设计**：

1. `CoreL1Extractor`：一次 LLM 调用完成情境切分 + 三类 fact 抽取
2. `L1Deduper`：候选检索 → LLM 判定 store / update / merge / skip

**为何 dedup 不能省？**

用户会在多轮重复表达同一偏好（「我是前端」→「我用 React」→「别用 Vue」）。无去重则向量库膨胀、召回重复、persona 蒸馏噪声大。

**merge vs update**：

- **update**：同一条 fact 内容微调
- **merge**：两条 fact 语义重叠，合并为一条

### 6.4 L2/L3 触发策略

| 层 | 触发条件 | 设计意图 |
|---|---|---|
| L2 | L1 保存后 delay + min/max interval | 攒够新 fact 再整合；避免每轮都跑场景 LLM |
| L3 | 累计新 L1 条数 ≥ persona_trigger_every_n | 画像不需要频繁重写；50 条新 fact 一次蒸馏 |

---

## 7. 读取侧设计

### 7.1 AutoRecall：默认被动召回

每轮用户提问 → `AutoRecall.recall(workspaceId, query)` → 注入 `<relevant-memories>`。

**约束（硬编码 + 可配置超时）**：

| 约束 | 值 | 理由 |
|---|---|---|
| 条数上限 | 5 | 避免淹没 user message |
| 字符上限 | 2000 | 约 500–700 token，可控 |
| 超时 | 5s（可配） | 记忆是增强，不能挡首响 |
| 线程池 | 独立 2 线程 | 避免 commonPool 被 L1/L2 任务饿死 |

### 7.2 L0 回退：命中不足时的第二路

L1 向量/FTS 命中不足时 → `recordStore.searchL0`。

**设计意图**：用户问「上次你怎么说的？」这类**原文导向**问题，L1 fact 可能没抽到，但 L0 原文仍在。

| Provider | L0 检索 |
|---|---|
| pgvector | pg_trgm GIN + 短词 ILIKE 兜底 |
| sqlite | FTS5 trigram + LIKE |

### 7.3 注入失败 = 空串，不抛错

`ContextInjector` 各段独立构建，任一段失败返回 `""`，不影响其他段。这保证记忆子系统故障时 Agent 仍可运行（只是「失忆」）。

---

## 8. 检索策略设计

### 8.1 混合检索 + RRF 融合

生产环境标准做法：**dense 语义 + sparse 关键词 → RRF 融合**。

```mermaid
flowchart LR
  Q["用户 query"]
  Q --> D["dense<br/>embedding → HNSW"]
  Q --> S["sparse<br/>BM25 → sparsevec"]
  D --> R["RRF 融合<br/>按 record_id 去重"]
  S --> R
  R --> HIT["Top-K hits"]
```

**为何不用单向量？**

- 纯 dense：专有名词、数字、ID 类 query 召回差
- 纯 sparse：语义改写、跨语言、同义表达召回差
- RRF：无需调权重，工业界验证的稳定融合方式

### 8.2 Provider 检索差异

| Provider | L1 检索 | 设计定位 |
|---|---|---|
| **pgvector** | dense HNSW + sparse BM25 + RRF | 生产主方案 |
| **sqlite** | FTS5 BM25 | 零依赖本地开发 |
| **vikingdb** | 云端混合检索 | 已有火山基建时的备选 |

上层 `AutoRecall` / `MemorySearchTool` **不感知** provider 差异——差异封装在 `MemoryVectorStore` 实现内。

### 8.3 过滤检索（MemorySearchFilter）

`memory_search` 支持 `type`、`scene_name` 过滤。

**设计意图**：Agent 已知要找「某场景下的 instruction」时，缩小检索空间，提高精度，减少无关 fact 进入 context。

---

## 9. 存储与 Provider 设计

### 9.1 DB + JSONL 双写

```
DB（pg/sqlite）= 检索引擎：索引、过滤、向量
JSONL          = 真源：审计、grep、DB 损坏时重建
```

**对齐腾讯体系**：DB 是性能层，JSONL 是 durability 层。不是冗余，是**不同职责的双副本**。

### 9.2 单库免双写 vs 纯向量库

| 模式 | 数据体 | 向量 | 写入次数 | 运维 |
|---|---|---|---|---|
| **pgvector / sqlite** | 同库表 | 同库列 | 1× INSERT | 最简 |
| **vikingdb** | JSONL 文件 | 独立向量库 | 2× 写 | 需对齐一致性 |

**主方案选 pgvector 的根因**：Crispix 需要 L0 原文检索 + L1 标量 CRUD + 向量检索，纯向量库没有结构化存储，被迫双写，链路复杂且一致性难保证。

### 9.3 workspaceId 隔离

```
登录用户 → userId（跨 session 共享记忆）
匿名用户 → sessionId（与 appId 一致，保证读写同一 workspace）
```

**设计取舍**：匿名用户无法跨 session 认人——这是隐私与实现复杂度的权衡。若需匿名跨 session，需引入设备指纹等额外标识（V2）。

### 9.4 Dispatcher 运行时选路

`VectorStoreDispatcher` / `MemoryRecordStoreDispatcher` 按 `memory.vector.provider` if-else 选路，**只装配当前 provider 一条链路**。

**意图**：避免同时初始化 pg + sqlite + vikingdb 三套连接；yml 改一个字段即可切换环境。

---

## 10. 上下文预算与注入设计

### 10.1 五段注入模型

| 占位符 | 层 | 位置 | 预算思路 |
|---|---|---|---|
| `{{user_persona}}` | L3 | system | ≤2000 字硬截断 |
| `{{scene}}` | L2 索引 | system | 导航，非全文 |
| `{{task_state}}` | MMD | system | 长任务才非空 |
| `{{recalled_memory}}` | L1/L0 | user prepend | ≤5 条 / 2000 字 |
| `{{session_context}}` | offload | user prepend | 最近 N 条工具摘要 |

### 10.2 Offload-L3 三级压缩

单 session 内 `messages[]` 随工具调用膨胀。offload-L3 按 token 占比触发：

| 级别 | 阈值 | 动作 |
|---|---|---|
| mild | 50% | L1 摘要替换 tool_result |
| aggressive | 85% | 头删 + MMD 补偿 |
| emergency | 95% | 头删 → 尾删 → 单条截断 |

**设计意图**：压缩的是**运行时 messages**，不是 Core 长期记忆。长任务靠 MMD 保留断点，靠 L3 压缩保留窗口内可推理的上下文。

### 10.3 L4 滑动窗口：退役什么、保留什么

旧 `context_memory`（L4）包含两件事，**不能混为一谈**：

| L4 能力 | v7 状态 | 替代 |
|---|---|---|
| **MySQL 快照 + Redis 快路径** | 退役 | Core L0 + pg；无需双写 L4 表 |
| **recentTurns → hydrate `messages[]`** | **缺口** | 短期层：legacy hydrate 或 checkpoint（README §12） |
| L4 ratio 压缩 | 退役 | offload-L3 |
| 跨 session 认人 | 部分替代 | Core AutoRecall（长期，非近轮 replay） |

**结论**：退役的是 L4 **存储与快照**，不是「近几轮对话进窗口」这件事本身。

---

## 11. Agent 工具与三层下钻

### 11.1 被动 vs 主动

```
被动：AutoRecall（每轮自动，零 LLM tool call 成本）
主动：memory_search / conversation_search（LLM 决策，消耗 tool call）
```

**设计意图**：大多数问题 AutoRecall 够用；只有「我要精查」时 LLM 才主动检索——平衡 recall 与 latency / tool 预算。

### 11.2 三层下钻

```mermaid
flowchart TD
  L1["L1 memory_search<br/>结构化 fact"]
  L0["L0 conversation_search<br/>原文"]
  L2["L2 read_file<br/>场景全文"]

  AR["AutoRecall"] -->|"不够"| L1
  L1 -->|"要原话"| L0
  L1 -->|"要故事线"| L2
```

信息密度：L1 > L2 > L0，体积极 L0 > L2 > L1。下钻方向由 LLM 根据 tools-guide 决定。

### 11.3 检索预算守卫

`RetrievalBudgetGuard`：每轮 `memory_search` + `conversation_search` 合计 ≤3 次。

**为何硬拦截？**

- ReAct 循环中 LLM 可能陷入「反复搜索」循环
- 每次 search 都消耗 embedding + DB 查询 + context 膨胀
- 3 次足够完成「L1 → L0 → 再查一次 L1」的典型路径

---

## 12. 与业界方案对比

| 维度 | Crispix v7 | Mem0 | Zep / Graphiti | 腾讯 Agent Memory |
|---|---|---|---|---|
| 分层 | L0–L3 + offload | 单层 fact + graph 可选 | 图 + 时态 | L0–L3 + offload |
| 原文保留 | L0 独立层 | 弱 | 中 | ✅ |
| 混合检索 | dense+sparse+RRF | ✅ | ✅ | ✅ |
| 长任务 | MMD + L3 压缩 | 非核心 | 非核心 | ✅ |
| 部署 | 嵌入式 + pg | SaaS / SDK | 服务 | 嵌入式 |
| 图谱/时态 | ❌ V2 | 部分 | ✅ 核心 | 部分 |

**定位**：Crispix 在「腾讯范式」与「Mem0 轻量」之间——比 Mem0 多分层与 offload，比 Zep 少图谱运维，适合**自托管单体 Agent 后端**。

---

## 13. 演进历程与退役决策

```mermaid
flowchart LR
  V4["v4 L4 MySQL<br/>recent turns 滑动窗口"]
  V5["v5 SQLite FTS<br/>L1–L3 文件"]
  V6["v6 + offload<br/>jsonl + MMD"]
  V7["v7 pgvector + Core/Offload"]
  V71["v7.1 短期 hydrate<br/>legacy / checkpoint"]

  V4 --> V5 --> V6 --> V7 --> V71
  V4 -.->|"快照退役"| X1["context_memory=false"]
  V4 -.->|"hydrate 迁移"| V71
```

| 版本 | 关键变化 | 退役项 |
|---|---|---|
| v4 | L4 MySQL 跨 session | — |
| v5 | Core L1–L3 + SQLite FTS | events.jsonl 产物 |
| v6 | Offload + MMD + L1.5 门神 | — |
| v7 | pgvector 主方案、AutoRecall RRF、双工具链 | L4 快照、DashVector |
| v7.1（规划） | 短期 hydrate 接通 | L4 hydrate 职责正式迁移 |

**退役原则**：新链路稳定运行后，旧链路**配置关闭**而非立即删代码——避免回滚无路径。代码清理在 P1 用 `@ConditionalOnProperty` 条件装配。

---

## 14. 已知取舍与后续方向

### 14.1 当前已知取舍

| 取舍 | 选择 | 代价 |
|---|---|---|
| 图谱 | 不做**知识图谱（KG）**；**MMD 任务画布已实现** | 跨会话关系推理弱；单 session 长任务靠 MMD |
| 时态 | 不做 | 无法表达「曾经喜欢 X，现在喜欢 Y」 |
| pg 连接 | 单 Connection + synchronized（现状） | 高并发串行；目标改 HikariCP |
| sparse 索引 | dense HNSW 有，sparse 待补 | 关键词路大数据量时慢 |
| embed 失败 | 可能丢整条（目标改纯 sparse 降级） | 极端情况少一条记忆 |
| 匿名用户 | 不跨 session | 未登录用户体验弱 |

### 14.2 后续方向（V2 候选）

| 优先级 | 方向 | 说明 |
|---|---|---|
| P0 | **短期 hydrate 接通** | legacy 或 checkpoint；见 README §12 |
| P1 | HikariCP + 事务 | pg 生产健壮性 |
| P1 | sparse HNSW 索引 | 关键词路性能 |
| P1 | L4 代码条件装配清理 | 减 dead code |
| P2 | embed 失败 → 纯 sparse 降级 | 写入可靠性 |
| P2 | 时态戳 invalid_at | instruction 版本链 |
| P3 | 知识图谱（KG） | 跨 session 实体关系；与 MMD 任务图无关，见 §5.3 |

### 14.3 设计评审检查清单

新增记忆能力时，用以下问题自检：

0. 这是**短期 / 会话 / 长期**哪一层？会不会和 hydrate 或 Offload 职责重叠？
1. 这是跨 session 还是单 session？应进 Core 还是 Offload？
2. 默认进窗还是按需下钻？体积上限多少？
3. 写入同步还是异步？失败是否阻塞用户？
4. 是否需要去重？与 L1 dedup 策略是否冲突？
5. 检索走 AutoRecall 还是新工具？是否计入 3 次预算？
6. 新存储落 DB、文件还是 JSONL？是否需要双写真源？

---

## 附录：设计决策记录（ADR 摘要）

| ID | 决策 | 备选 | 结论 |
|---|---|---|---|
| ADR-001 | 双链路 Core + Offload | 单 pipeline | 双链路，注入统一 |
| ADR-002 | L0–L3 四层 | 单层 fact | 四层，各层职责清晰 |
| ADR-003 | pgvector 主方案 | vikingdb / DashVector | pgvector 单库免双写 |
| ADR-004 | DB + JSONL 双写 | 仅 DB | 双写，JSONL 为真源 |
| ADR-005 | AutoRecall + 工具下钻 | 仅工具 / 仅被动 | 被动为主 + 主动为辅 |
| ADR-006 | RRF 融合 | 加权线性融合 | RRF，免调参 |
| ADR-007 | 检索 ≤3 次/轮 | 无限制 | 硬拦截 |
| ADR-008 | 退役 L4 快照 | 保留完整 L4 | 关 L4 表；hydrate 另建短期层 |
| ADR-009 | workspaceId = userId | 每 session 独立 | userId，匿名回退 sessionId |
| ADR-010 | warm-up 1→2→4→8→N | 固定 every N | warm-up，早期降噪 |
| ADR-011 | MMD 任务画布（Offload L2） | 知识图谱替代 | 任务图已实现；KG 为 V2，职责分离 |
| ADR-012 | 三层时间尺度 | 仅 Core+Offload 双轨 | 短期 hydrate + 会话 Offload + 长期 Core |
| ADR-013 | L4 快照退役、hydrate 保留 | 重启完整 L4 | Phase 1 legacy / Phase 2 checkpoint |

---

*文档版本：v7 · 2026-08*
