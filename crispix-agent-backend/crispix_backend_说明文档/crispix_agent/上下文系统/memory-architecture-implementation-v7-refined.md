# Crispix-Agent 记忆架构实施方案

> 借鉴 [TencentDB Agent Memory](https://github.com/TencentCloud/tencentdb-agent-memory) 的分层记忆与 Context Offload 设计，
> 结合 Crispix 现有 **AGS 文件系统（本地/线上双模式）+ MySQL + Redis + MemoryPipeline** 基础设施，**分阶段可落地**演进。
>
> **定位**：不是「让 Crispix 适配腾讯源码」，而是「**在现有 Java 代码上增量改造，关键行为可对齐腾讯验收**」。
> **记忆域存储决策**：终态 **全面对标腾讯**——记忆 oracle = **AGS + memory.db + conversations JSONL**；MySQL 记忆表 **停写停注入**。

| 字段 | 值 |
|---|---|
| 文档类型 | **工程实施方案** |
| 宿主 | Crispix-Agent（Java / Spring Boot） |
| 腾讯参考 | `D:\code\TencentDB-Agent-Memory`（行为 oracle） |
| 状态 | Draft |

---

## 目录

| 章 | 内容 | 读完能做什么 |
|---|---|---|
| **§0** | **为什么做：问题·目标·效果** | 向任何人讲清价值、L 编号关系、events.jsonl 定位 |
| **§1** | 终态架构与演进概览 | 理解目标全貌与分阶段路线 |
| **§2** | 现状盘点与问题分析 | 知道已有什么、缺什么 |
| **§3** | 核心机制设计 | 理解腾讯六大机制 WHY |
| **§4** | 架构设计 | 存储分层、MySQL 退出、L4 过渡 |
| **§5** | 分阶段实施计划 | 立刻开 Phase、提 PR |
| **§6** | 短期记忆子系统规格 | Context Offload 各模块实现 |
| **§7** | 长期记忆子系统规格 | Memory Core 各模块实现 |
| **§8** | PlanSolve 适配 | 规划/执行链路怎么改 |
| **§9** | 工程实施 | 包结构、测试、监控、回滚、风险 |
| **附录** | 数据契约、常量、Prompt 全文、覆盖度矩阵 | 对照实现 |

**命名约定**：offload-L1/L1.5/L2/L3 = 短期；core-L0/L1/L2/L3 = 长期。两套编号的关系见 **§0.4**。

---

## 0. 为什么做这套记忆系统：问题 · 目标 · 效果

> 本节回答五个问题：**解决什么问题 → 想达成什么效果 → 实际效果如何 → L0~L3 是什么关系 → 产物管理归属**。
> 依据：腾讯云官方介绍（article/2668918）、官方技术文章（article/2673955）、misaka 深度解析、Crispix 源码。

### 0.1 解决什么问题

主流 Agent 记忆方案只是"把对话历史压缩成摘要，下次会话注入"，在真实长周期任务中暴露**三个痛点**（腾讯官方表述）：

| 痛点 | 表现 | Crispix 对应病灶（§2.3） |
|---|---|---|
| **跨会话断裂** | "昨天反复确认的规范，今天新开会话又全忘了" | 用户品牌色/尺寸规范在 MySQL `fact_card`，`search()` 未接入召回 →「长期记忆不召回」 |
| **事实与偏好混淆** | "我用 TypeScript" 和 "帮我查下天气" 价值完全不同，却被同等压缩 | v4 滑窗对全部消息一刀切 summary →「双压缩冲突」上游 |
| **上下文膨胀** | 任务越长 token 越贵，注意力持续衰减 | 30 轮 618 主图场景 tool_result 原文全留 messages[] →「工具原文撑爆上下文」 |

**核心矛盾**："更聪明的 Agent"往往意味着"更贵的 Agent"——Agent 按 token 计费、按响应速度评价，每多塞一段历史，就是成本和体验的双重损失。Anthropic 实验显示 context 超过窗口 80% 会发生**上下文腐烂**（注意力涣散、推理能力下降）。

**一句话定位**（官方）：*"记忆不是让 AI 记住所有事，而是让人不必重复所有事。"*

### 0.2 想达成什么效果（设计目标）

| # | 目标 | 含义 | 对应机制 |
|---|---|---|---|
| G1 | **细节可恢复，结构不丢失** | 压缩不是删除：重内容移出 prompt，轻量索引留在 prompt | offload 三形态 + 四层找回（§3.2/§3.5） |
| G2 | **会话内 token 治理** | 单任务 30+ 轮不撑爆窗口、不发生上下文腐烂 | offload-L3 三级压缩（§3.5/§6.6） |
| G3 | **跨会话经验沉淀** | 新 session 认得用户偏好、记得历史任务结论 | core L0→L3 金字塔（§3.6/§7） |
| G4 | **任务可中断恢复** | 不是"读一段模糊摘要然后猜"，而是沿证据链追溯 | node_id → result_ref → refs（§3.5） |
| G5 | **前台链路要轻** | capture 先落盘，重型抽取异步后台调度，不阻塞用户 | PipelineManager（§7.4） |
| G6 | **工程可落地** | 双模式文件系统、并发安全、灰度可回滚 | §4/§5/§9 |

> 设计哲学：**"压缩不是让 Agent 少知道，而是让 Agent 少背负；信息可以离开上下文窗口，但不能离开 Agent 的可达范围。"**

### 0.3 实际效果如何（腾讯已验证数据）

**主结果**（OpenClaw + 插件 vs 裸 OpenClaw，官方技术文章）：

| Benchmark | 任务类型 | 成功率变化 | Token 变化 |
|---|---|---|---|
| **WideSearch** | 网页搜索（超长 session） | 33% → 50%（**+51.5%**） | **−61.4%** |
| **SWE-bench** | 代码修复 | +9.9%（相对） | **−33.1%** |
| **Toolathlon** | 复杂长链路 | 20% → 35%（**+75%**） | −26.2% |
| **AA-LCR** | 长文总结分析 | 44% → 47.5% | −31.0% |
| **PersonaMem** | 长期记忆问答 | 48% → **76%**（+59%） | — |

**消融实验**（证明画布机制独立有效，SWE-bench）：

| 方案 | 完成率变化 | Token 节省 |
|---|---|---|
| 仅上下文卸载（refs+jsonl） | +5% | ~15% |
| **卸载 + Mermaid 画布** | **+9.9%** | **31–33%** |

→ 卸载解决"信息太长"，画布解决"结构丢失"，**两者缺一不可**（§3.2）。

**Crispix 自己的目标**（§9.8）：30 轮长会话 token 降 ≥25%、`dangling_pointer=0`、跨 session 不重问品牌色/尺寸、618 场景 5/5 通过。

### 0.4 L0/L1/L2/L3 到底是什么关系（关键消歧）

文档里有**三套 L 编号**，互不相关，混淆它们是最常见的理解错误：

```mermaid
flowchart TB
  subgraph OFF["链路一 · Context Offload（会话内 · 短期）<br/>解决：单任务太长、token 太贵"]
    direction TB
    OL0["<b>L0 · refs/*.md</b><br/>工具结果原文（证据层）"]
    OL1["<b>L1 · offload-*.jsonl</b><br/>工具调用级摘要（索引层）"]
    OL2["<b>L2 · mmds/*.mmd</b><br/>任务步骤级节点（结构层）"]
    OL3["<b>L3 · metadata</b><br/>任务级索引（入口层）"]
    OL0 --- OL1 --- OL2 --- OL3
  end

  subgraph CORE["链路二 · Memory Core（跨会话 · 长期）<br/>解决：新会话不认识你"]
    direction TB
    CL0["<b>L0 · 原始对话</b><br/>conversations/*.jsonl + SQLite<br/>事实源 · 对抗幻觉"]
    CL1["<b>L1 · 原子记忆</b><br/>persona / episodic / instruction<br/>可检索、可去重、可评分"]
    CL2["<b>L2 · 场景块</b><br/>scene_blocks/*.md<br/>从点到块 · 宏观工作上下文"]
    CL3["<b>L3 · 用户画像</b><br/>persona.md<br/>稳定特征 · 直接注入"]
    CL0 -->|提取| CL1 -->|聚合| CL2 -->|蒸馏| CL3
  end

  subgraph CMP["offload-L3 压缩（正交的第三套）"]
    CP["mild ≥50% → aggressive ≥85% → emergency ≥95%<br/>对 messages[] 的三档控长"]
  end

  OL2 -.->|"压缩时保护画布"| CP
```

**offload 侧（读取方向 = 四层找回）**：`metadata 链接任务入口 → MMD 链接任务状态 → JSONL 链接工具摘要 → refs 链接原始证据`。**四层不是互相替代，而是逐层变轻**——平时只看 MMD 节点，不够再下钻 JSONL，最后才读 refs 原文。

**core 侧（写入方向 = 逐层蒸馏）**：`L0 保真 → L1 提事实 → L2 聚场景 → L3 蒸画像`。**上层负责理解和方向，下层负责证据和精度**。

**第三套**：offload-L3 是**压缩级别**（mild/aggressive/emergency），不是存储层，与上面两个 L3 完全不同。

**Crispix 遗留的 L4** = MySQL 滑动窗口（`conversation_context_memory`），三套之外的历史产物，P6 退役（§4.4）。

| 编号 | 属于 | 是什么 | 存哪 |
|---|---|---|---|
| offload L0–L3 | 短期链路 | 原文→摘要→节点→任务入口 | `.memory/context-offload/` |
| offload-L3 压缩 | 短期链路 | messages[] 三档控长 | 内存（运行时决策） |
| core L0–L3 | 长期链路 | 原文→事实→场景→画像 | `.memory/memory-core/` |
| Crispix L4 | 遗留 | MySQL 消息滑窗 | MySQL（P6 停写） |

**两套目录的本质区别**：

| | `.memory/context-offload/` | `.memory/memory-core/` |
|---|---|---|
| **解决什么问题** | 单 session 太长 token 太贵 | 新 session 不认识你 |
| **时间跨度** | 当前会话（临时） | 跨会话（永久） |
| **隔离维度** | `{agentName}` — 按 Agent 分 | `{userId}` — 按用户分 |
| **触发时机** | 每次工具调用同步处理 | agent_end 后异步后台 |
| **存什么** | 工具结果原文 + 摘要 + 任务画布 | 对话原文 + 结构化记忆 + 场景 + 画像 |
| **Agent 如何感知** | Focus 层 MMD 画布 + 压缩后的 runtime 消息 | stable 块 persona+scene + dynamic 召回 |
| **可删除性** | 会话结束后可回收（Reclaimer, retentionDays≥3） | 长期保留，累计沉淀 |

> 一句话：`context-offload` 管**单次会话的 token 治理**（让 Agent 不撑死），`memory-core` 管**跨会话的经验沉淀**（让 Agent 不用每次重新认识你）。

### 0.5 产物管理（与记忆体系的关系）

**结论先行**：v5 的 `events.jsonl` 在 v7 终态**完全废弃**。Agent 产出物（图片/文档）改用 MySQL `product_file` 表存储，前端通过 SSE `result` 事件直接获取，不读事件日志。

| v5 路径 | v7 终态 |
|---|---|
| `MemoryWriterImpl.captureArtifact()` → `events.jsonl`（append-only） | `MemoryWriterImpl.captureArtifact()` → MySQL `product_file` 表 INSERT |
| `FileCatalogRenderer` 读 events 生成 manifest | `FileManifestRenderer` 读内存 `AgentContext.productFiles`（SSE 推送时填充） |
| `ConversationSearchTool` 检索 events 文本 | `tdai_conversation_search` 检索 `conversations/*.jsonl` + `memory.db` |

**废弃时机**：P1。删除 `memoryBackend.appendEvent()` 调用，新增 `product_file` MySQL 写入。P6 物理删除残留的 `_workspace/events.jsonl`。

---

## 1. 终态架构与演进概览

### 1.1 终态目标架构（P6+）

对齐腾讯 Agent Memory 思想：**会话内靠 offload 双轨（jsonl/refs/mmd + offload-L3）**，**跨会话靠 core（SQLite FTS + persona/scene）**。**无 L4 MySQL 滑动窗口、无 system 尾 summary 块**。

#### 概念层：双链路 × 四段注入

> 这张图回答"怎么工作的"——Context Offload 和 Memory Core 是两条独立链路，在注入侧汇入 LLM 上下文窗口。

```mermaid
flowchart LR
  subgraph OFF["链路一 · Context Offload（会话内）<br/>解决：单任务太长、token 太贵"]
    direction TB
    O1["L1 三形态<br/>refs · jsonl · mmd"]
    O15["L1.5 TaskBoundary<br/>isLongTask 门神"]
    O2["L2 CanvasBuilder<br/>LLM patch mmd"]
    O3["L3 Compressor<br/>50/85/95% 三级压缩"]
    O1 --> O15 --> O2 --> O3
  end

  subgraph CORE["链路二 · Memory Core（跨会话）<br/>解决：新会话不认识你"]
    direction TB
    C0["L0 原文采集<br/>conversations/*.jsonl"]
    C1["L1 记忆提取<br/>persona/episodic/instruction"]
    C2["L2 场景聚合<br/>scene_blocks/"]
    C3["L3 画像蒸馏<br/>persona.md"]
    CR["AutoRecall<br/>SQLite FTS + RRF"]
    C0 --> C1 --> C2 --> C3 --> CR
  end

  subgraph WIN["LLM 上下文窗口（四段注入）"]
    direction TB
    S["stable 块 · <20%<br/>persona + scene + tools-guide"]
    F["Focus 块 · <20%<br/>Active MMD 当前任务画布"]
    D["dynamic 块<br/>AutoRecall 召回记忆"]
    R["runtime messages · ~60%<br/>经 L3 控长的 messages[]"]
  end

  O3 --> R
  C3 --> S
  C2 --> S
  CR --> D
  O2 --> F

  style OFF fill:#fffbeb,stroke:#f59e0b
  style CORE fill:#ecfdf5,stroke:#10b981
  style WIN fill:#eff6ff,stroke:#3b82f6
```

| 链路 | 时间跨度 | 触发 | 主 Agent 感知 |
|---|---|---|---|
| Context Offload | 当前 session | 每次工具调用 + before_prompt_build | Focus 层画布 + L3 压缩后的 runtime 消息 |
| Memory Core | 跨 session | agent_end 后异步后台 | stable 块（persona + scene）+ dynamic 召回 |

#### 部署层：数据落点与产品边界

> 这张图回答"东西在哪"——所有记忆数据通过 MemoryPipeline 读写，MySQL 退到产品/运维层。

```mermaid
flowchart TB
  subgraph AGENT["Agent 运行时"]
    MP["MemoryPipeline"]
    TH["think: prompt().build()"]
    AC["act: captureToolResult()"]
    MP --> TH
    MP --> AC
  end

  subgraph FS["文件系统 · 记忆真相源（AgsSandboxManager）"]
    direction TB
    CO[".memory/context-offload/<br/>jsonl · refs · mmd · state.json"]
    MT[".memory/memory-core/<br/>memory.db · conversations/<br/>persona.md · scene_blocks/"]
  end

  subgraph SQL["SQLite FTS5（文件系统内）"]
    DB["memory.db<br/>L0 原文 + L1 episodic"]
  end

  subgraph MYSQL["MySQL · 产品/运维"]
    CHAT["chat_message"]
    PLAN["message_plan<br/>任务计划 + checkpoint"]
    PROD["product_file<br/>产出物注册表"]
  end

  TH -->|"stable: persona/scene/tools-guide"| MT
  TH -->|"dynamic: AutoRecall top5"| DB
  TH -->|"Focus: mmd + 四层找回"| CO
  AC -->|"L1 refs+jsonl · L1.5/L2 mmd"| CO
  AC -->|"agent_end → L0 双写"| MT
  AC -->|"agent_end → L0 FTS"| DB
  MT --> DB
  AC -.->|"产出物元数据"| PROD
  AC -.->|"Plan 状态"| PLAN

  classDef hot fill:#fffbeb,stroke:#f59e0b
  classDef core fill:#ecfdf5,stroke:#10b981
  classDef mysql fill:#f3f4f6,stroke:#9ca3af
  class CO,MT,FS hot
  class DB,SQL core
  class CHAT,PLAN,PROD,MYSQL mysql
```

**记忆注入仅读** `.memory/context-offload/` + `.memory/memory-core/`。读写统一经 `AgsSandboxManager`；本地/线上模式对 Java 透明。MySQL 仅保留产品层功能（消息历史、任务计划、产出物注册表），不参与记忆提取和注入。

#### 终态 Prompt 注入分层

| 层 | 来源 | 注入位置 | 职责 |
|---|---|---|---|
| **stable** | persona.md + scene_blocks + tools-guide | system | 跨轮不变的用户画像与场景 |
| **Focus** | mmd 活跃子图 + 四层找回 | messages[] | 当前长任务拓扑与下钻 |
| **dynamic** | SQLite FTS AutoRecall | user 尾 `<relevant-memories>` | 跨 session episodic 召回 |
| **runtime** | Agent Memory + offload-L3 | messages[] | 本轮对话；**唯一会话内压缩** |
| ~~L4 summary~~ | ~~MySQL+Redis~~ | ~~system 尾~~ | **已退役** |

### 1.2 文件系统：本地模式 vs 线上模式

Crispix 记忆与 Agent 业务文件共用同一套 **workspace 文件系统**，由 `agent.workspace.mode` 切换。记忆方案不单独建模对象存储层——线上模式下沙箱持久化与恢复由 AGS 文件系统基础设施透明处理。

| 项 | 本地模式 `local` | 线上模式 `sandbox` |
|---|---|---|
| **配置** | `agent.workspace.mode=local` | `agent.workspace.mode=sandbox` |
| **物理路径** | `{local-root}/{workspaceId}/…` | AGS 沙箱 `/mnt/workspace/…` |
| **典型用途** | 本地开发、单测、集成测试 | 生产 AGS 执行 |
| **持久化** | 本机目录 | 沙箱外 workspace **自动持久化**；恢复时 **自动回填** |
| **Java 是否直连对象存储** | 否 | **否**（AGS 侧透明） |

**workspaceId 隔离规则**：

| 子系统 | workspaceId | 路径示例 | 是否记忆 oracle |
|---|---|---|---|
| context-offload | `sessionId` | `.memory/context-offload/{agent}/offload-{sessionId}.jsonl` | ✅ |
| memory-core（core） | `userId` | `.memory/memory-core/memory.db` | ✅ |

### 1.3 分阶段演进（P0 → P6）

```mermaid
flowchart LR
  P0["P0 今天<br/>MySQL 中心"] --> P1["P1 offload 落盘<br/>jsonl+refs"]
  P1 --> P2["P2 无限画布<br/>mmd 注入"]
  P2 --> P3["P3 offload-L3<br/>关旧压缩"]
  P3 --> P4["P4 core+SQLite<br/>AutoRecall"]
  P4 --> P6["P6 关 L4 + 旧压缩<br/>= 终态"]
```

| Phase | 架构关键词 | 用户可感知效果 | MySQL 记忆域变化 |
|---|---|---|---|
| **P0** | MySQL 注入 + L4 滑窗 + MySQL offload | 能跑；长会话/tool 多易爆 token；PlanSolve slave 失忆 | 六表仍读写 |
| **P1** 2w | +沙箱 jsonl/refs；PlanSolve 修 pipeline | 工具原文可下钻；多 slave 不再丢注入 | `tool_summary` 主写改 jsonl |
| **P2** 2w | +mmd 画布 + L1.5 门神 | 长任务有「地图」；闲聊不建图 | `task_state` 停写 |
| **P3** 1.5w | +offload-L3 三级压缩 | 30 轮不爆窗；旧压缩关闭 | L4 summary 注入可关 |
| **P4** 2.5w | +SQLite FTS + core 文件 | 第二 session 记得住用户 | `fact/scene/persona` 停写 |
| **P6** 1w | 关 L4 + 旧压缩 + 物理删 events | 与腾讯一致：会话内仅 runtime+L3 | **记忆域零 MySQL** |

### 1.4 腾讯 vs Crispix 对照

| 职责 | 腾讯 Agent Memory | Crispix P0 今天 | Crispix P6 终态 | 对齐 |
|---|---|---|---|---|
| **工具原文** | `refs/*.md` | MySQL 200 字 preview | `refs/*.md` | P1 ✅ |
| **工具摘要/指针** | `offload-*.jsonl` snake_case | MySQL `tool_summary` | jsonl | P1 ✅ |
| **长任务拓扑** | `mmds/*.mmd` + L1.5 门神 | 静态 events→MySQL / 无 | LLM 增量 mmd | P2 ✅ |
| **会话内 messages 控长** | **offload-L3** 50/85/95% | L4 滑窗 + ContextCompression | **仅 offload-L3** | P3 ✅；P6 去 L4 |
| **跨 session 召回** | SQLite FTS5 AutoRecall | fact_card 无 FTS 注入 | SQLite FTS5 | P4 ✅ |
| **用户画像** | `persona.md` | MySQL `user_persona` | `persona.md` | P4 ✅ |
| **场景块** | `scene_blocks/*.md` | MySQL `scene` | scene 文件 | P4 ✅ |
| **会话历史块** | **无**（runtime + L3） | L4 summary → system 尾 | **无** | P6 ✅ |
| **产出物事件流** | **不存在** | v5 曾当记忆真相源 | 可选保留 | **非记忆** |

### 1.5 对齐结论

| 与腾讯同构 ✅ | Crispix 差异（可接受） | 过渡后删除 ❌ |
|---|---|---|
| 三形态 offload | 文件系统双模式 local / sandbox | L4 MySQL+Redis 滑窗 |
| mmd 无限画布 | Java MemoryPipeline 门面 | MySQL 记忆表作注入真相源 |
| offload-L3 唯一会话压缩 | MySQL product_file 表（非记忆） | ContextCompressionService |
| core SQLite FTS | PlanSolve 多 executor 串行写 | |
| stable/dynamic 注入拆分 | | |

---

## 2. 现状盘点与问题分析

### 2.1 当前架构（P0 基线）

```mermaid
flowchart TB
  subgraph P0_AGENT["Agent"]
    A0["React / PlanSolve / Executor"]
    MP0["MemoryPipeline Full"]
    A0 --> MP0
  end

  subgraph P0_MYSQL["MySQL · 唯一注入真相源"]
    TS["conversation_tool_summary"]
    FC["fact_card / scene / user_persona"]
    TT["conversation_task_state"]
    L4["conversation_context_memory"]
  end

  subgraph P0_REDIS["Redis"]
    R0["L4 热缓存"]
  end

  subgraph P0_SB["文件系统"]
    EV0["events.jsonl<br/>v5 曾当记忆真相源 ❌"]
    SB0["SandboxMemoryBackend<br/>offload API 未调用"]
  end

  MP0 -->|"ContextInjector 读"| P0_MYSQL
  MP0 -->|"hydrate + appendTurn"| L4
  L4 --> R0
  MP0 -->|"OffloadManagerImpl"| TS
  A0 -->|"ContextCompressionService"| A0

  classDef warn fill:#fef2f2,stroke:#ef4444
  class L4,TS warn
```

### 2.2 关键类实现状态

根包：`src/main/java/com/jd/genie/agent/memory/`（101 文件）

| 类 | Today | v7 目标 |
|---|---|---|
| `MemoryPipelineImpl` | ✅ 三模式（Full/History-only/NoOp） | 保留门面 |
| `OffloadManagerImpl` | ✅ → **MySQL** | 🔧 jsonl+refs |
| `SandboxMemoryBackend` | ✅ API；offload **未调** | 🔧 OffloadStorage |
| `ContextInjectorImpl` | ✅ 读 MySQL | 🔧 mmd/SQLite |
| `LayerExtractionPipelineImpl` | ✅ L1→L3 | 🔧 + L0、SQLite |
| `HistoryHydratorImpl` | ✅ L4 | **过渡保留 → P6 退役** |
| `MermaidCanvasRendererImpl` | ✅ 静态→MySQL | 弃用 |
| OffloadStorage / MmdInjector / AutoRecall / SqliteMemoryStore | ❌ | Phase 1–4 新增 |

**Agent 注入点（已接线）**：

| 时机 | 类 | 方法 |
|---|---|---|
| 开 session | `ReactHandlerImpl` / `PlanSolveHandlerImpl` | `history().hydrate()` |
| think | `ReactImplAgent` / `ExecutorAgent` | `prompt().build()` |
| act | 同上 | `captureToolResult()` |
| 结束 | Handler | `finishTurn()` ∥ `appendTurn()` |
| PlanSolve 并发 | `PlanSolveHandlerImpl` | ⚠️ slave `setMemoryPipeline(null)` **P1 必删** |

### 2.3 核心问题清单

| 问题 | 现状（源码） | 目标 |
|---|---|---|
| 工具原文撑爆上下文 | `OffloadManagerImpl` → MySQL preview | refs + jsonl + offload-L3 |
| 卸载后丢结构 | `MermaidCanvasRendererImpl` 静态渲染 | LLM 增量 mmd + MmdInjector |
| 双压缩冲突 | `ContextCompressionService` + L4 summary + offload-L3 三套并存 | **终态仅 offload-L3** |
| 长期记忆不召回 | `FactCardService.search()` 未接入 | SQLite FTS + AutoRecall |
| **PlanSolve 丢记忆** | slave `setMemoryPipeline(null)` | 共用 pipeline + SessionSerialExecutor |
| **PlanSolve prompt 不一致** | slave 无注入；Planner/Executor yml 结构不一 | 统一组装 |

---

## 3. 核心机制设计

> 本章解释腾讯记忆系统六大机制的「是什么、为什么有效、如何协同」。这些机制缺任何一项，公开实验区间里的 token 节省与任务完成率 uplift 都会显著打折。

### 3.1 六大机制总览

腾讯记忆不是「一个大缓存」，而是**短期图结构 + 长期金字塔**两条链路，在注入侧汇合：

```mermaid
flowchart TB
  subgraph SHORT["短期 · 会话内（Context Offload）"]
    direction TB
    S1["三形态卸载<br/>refs + jsonl + mmd"]
    S2["无限画布<br/>上下文外存全量 mmd"]
    S3["Mermaid 图结构<br/>LLM 增量维护拓扑"]
    S4["任务状态<br/>L1.5 门神 + boundary 游标"]
    S5["四层找回<br/>metadata → mmd → jsonl → refs"]
    S1 --> S2 --> S3
    S4 --> S3
    S3 --> S5
  end

  subgraph LONG["长期 · 跨会话（Memory Core）"]
    direction TB
    L1["分层抽取金字塔<br/>L0→L1→L2→L3"]
    L2["情境切分 + 三类记忆"]
    L3["事件记忆 episodic<br/>+ persona + instruction"]
    L4["stable/dynamic 注入拆分"]
    L1 --> L2 --> L3 --> L4
  end

  INJ["LLM 上下文窗口"]
  S5 -->|"Focus：当前任务画布"| INJ
  L4 -->|"Overview：persona/scene<br/>Drill-down：recalled memories"| INJ

  classDef short fill:#fffbeb,stroke:#f59e0b;
  classDef long fill:#ecfdf5,stroke:#10b981;
  classDef win fill:#eff6ff,stroke:#3b82f6;
  class S1,S2,S3,S4,S5 short;
  class L1,L2,L3,L4 long;
  class INJ win;
```

| 机制 | 解决的核心痛点 | 若省略的后果 |
|---|---|---|
| 无限画布 + 三形态 | 长任务 token 爆炸 + 卸载后丢结构 | 只能线性摘要，后半段「迷路」 |
| Mermaid 图结构 | 并行/回退/汇总拓扑无法表达 | 相对卸载-only 再丢 ~15–18pp 完成率 |
| 任务状态 | 多任务穿插时画布错绑、闲聊误建图 | token 反增或进度混乱 |
| 四层找回 | 压太狠后无法下钻核对 | 反复重调工具或幻觉 |
| 分层记忆抽取 | 跨会话只有碎片、无故事线 | 第二 session 像陌生人 |
| 事件记忆 episodic | 把「发生过什么」结构化沉淀 | 召回噪音大、场景块对不齐 |

### 3.2 无限画布 = 上下文卸载 × 图结构

#### 核心公式

**短期记忆压缩 = Context Offload（上下文卸载）+ Mermaid Infinite Canvas（无限画布）**

| 面 | 解决什么 | 单独做的效果（腾讯消融实验） |
|---|---|---|
| **只做卸载** | 工具原文太长，撑爆窗口 | 省 ~15% token，任务通过率 +~5% |
| **卸载 + 画布** | 卸载后只剩线性摘要，**丢结构** | 省 **31–33%** token，SWEbench 完成率 **58.4%→64.2%** |

卸载让上下文变轻；画布让变轻之后的信息**仍然可导航**。

#### 三形态——记忆的最小原子

一次工具调用拆成**三种形态、三个位置**：

```mermaid
flowchart LR
  T["工具执行完<br/>web_search 返回 7000 字"] --> R
  T --> J
  T --> M
  R["L0 原文<br/>refs/{file}.md<br/>7000 字全文 · 按需下钻"]
  J["L1 摘要<br/>offload.jsonl 一行<br/>竞品价 39-89 元 · score=9 · result_ref 指针"]
  M["L2 节点<br/>mmds/002-618主图.mmd<br/>002-N3 竞品调研 done"]
  R -.->|"需要细节"| J
  J -.->|"需要结构/进度"| M
  classDef raw fill:#fef2f2,stroke:#ef4444;
  classDef sum fill:#fffbeb,stroke:#f59e0b;
  classDef node fill:#eff6ff,stroke:#3b82f6;
  class R raw; class J sum; class M node;
```

| 形态 | 存储 | 典型体积 | Agent 平时怎么看 |
|---|---|---|---|
| **L0 原文** | `refs/*.md` | 数千–数万 token | **不看**；需要核对细节时 `read_file(result_ref)` |
| **L1 摘要** | `offload.jsonl` | 一行 ~50 token | 压缩决策用；offload-L3 mild 用摘要**替换**消息里的原文 |
| **L2 节点** | `mmds/*.mmd` | 整图 ≤4000 字符 | **每轮注入** `<current_task_context>` 里的 Mermaid 图 |

#### 「无限画布」的真意

**无限 ≠ 上下文无限大**。信息可以移出有限窗口，但**仍有指针、仍有图、仍能秒级展开**：

- **平时**：上下文里只有**活跃任务那一张**画布 + 少量摘要指针
- **切换任务**：旧画布折叠成 metadata（taskGoal + 状态 + 文件路径），不占正文
- **需要细节**：`node_id → offload.jsonl → refs/` 四层渐进展开
- **删了正文**：offload-L3 aggressive 删消息后，**历史画布补偿**注入精简版 mmd

#### 画布由 LLM 增量维护，不是确定性渲染

v5/Crispix 曾设想 `replay(events) → canvas.mmd` 的**确定性渲染**——腾讯**不是**这条路。

腾讯 offload-L2 是小模型 LLM 做**认知聚合**：
- 连续 5 次 `read_file` → 合成一个宏观节点（**弹性聚合**）
- 走不通的方案 → `status: blocked` 警示节点（**认知墓碑**）
- 更新方式：`replace_blocks` 行号 patch（频繁微调）或 `write` 全量（大改）
- 硬约束：**每个新 `tool_call_id` 必须在 `node_mapping` 里有归宿**

确定性渲染做不到「弹性聚合」和「认知墓碑」——这正是画布相对线性摘要多出 ~15–18pp 收益的来源。

### 3.3 Mermaid 图结构与节点语义

腾讯在 L2 prompt 里明确要求 `flowchart TD`，实验对比 StateDiagram——**Flowchart 效果好 ~15%**。原因：Agent 的执行不是严格状态机，而是**并行分支 + 回退 + 交叉引用**的探索过程。

**标准节点格式**：

```
NodeID["阶段名: 宏观动作简述<br/>status: done|doing|todo|blocked<br/>summary: 核心结论 ≤150字<br/>Timestamp: ISO8601"]
```

**顶部元数据行**（每张 mmd 必填）：

```
%%{ "taskGoal": "一句话任务目标", "progress": "0-100", "createdTime": "...", "updatedTime": "..." }%%
```

| 更新模式 | 何时用 | Token 策略 |
|---|---|---|
| **replace**（行号 patch） | 改 status、补 summary、追加少量节点 | 优先；从后往前应用 block，防行号漂移 |
| **write**（全量重写） | 拓扑大洗牌、初始化新任务 | 仅当 replace 不够；>2500 字时 prompt 警告合并节点 |

**node_mapping**：每个 `tool_call_id` 必须映射到一个 Node ID（**一对多**）。靠 prompt 约束 + `wait` 120s 重试 + 众数兜底，**不是**代码硬抛错。

### 3.4 任务状态机制：L1.5 门神

任务状态由三部分组成：

```mermaid
flowchart LR
  A["offload-L1.5 门神<br/>TaskBoundaryJudge"] --> B["PluginState 游标<br/>activeMmd / boundary"]
  B --> C["MMD 注入生命周期<br/>l15Settled + 覆盖式注入"]
  classDef core fill:#fef2f2,stroke:#ef4444;
  class A,B,C core;
```

#### L1.5 任务生命周期门神

每轮新用户消息进入时，小模型交叉读**三源**：

```mermaid
flowchart TB
  IN1["recentMessages<br/>最近对话+最新 user 诉求"] --> JUDGE
  IN2["currentMmd 全文<br/>活跃画布 taskGoal + 各节点 status"] --> JUDGE
  IN3["availableMmds<br/>最多 10 张历史任务元信息"] --> JUDGE
  JUDGE["L1.5 门神 LLM<br/>三步思考链路"] --> OUT

  OUT["TaskJudgment 五字段"]
  OUT --> F1["taskCompleted"]
  OUT --> F2["isLongTask ⚠️"]
  OUT --> F3["isContinuation"]
  OUT --> F4["continuationMmdFile"]
  OUT --> F5["newTaskLabel"]

  classDef gate fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class JUDGE gate;
```

**`isLongTask` 是最关键的闸门**：

| isLongTask | 含义 | 系统行为 |
|---|---|---|
| **false** | 闲聊、单轮问答、简单查一句 | **永不建画布**；全程只有 L0 原文 + L1 摘要两层 |
| **true** | 多步工程（调研→分析→出图→合规） | 创建或续写 `.mmd`；offload-L2 开始把 offload 条目归入节点 |

没有这闸门，系统会误以为「每条工具调用最终都会进某张画布」——大量会话根本不需要画布，token 反增。

#### 五字段 → 任务状态转移

```mermaid
stateDiagram-v2
  [*] --> Idle: 无活跃任务
  Idle --> ActiveLong: isLongTask=true 且 newTaskLabel
  Idle --> ActiveCont: isContinuation=true
  ActiveLong --> ActiveLong: taskCompleted=false 延续
  ActiveCont --> ActiveCont: taskCompleted=false 延续
  ActiveLong --> Idle: taskCompleted=true 且 !isLongTask
  ActiveCont --> Idle: 任务完成
  note right of Idle: 闲聊/短任务\n不建 mmd
  note right of ActiveLong: activeMmdFile 指向\n001-xxx.mmd
```

**`boundary.startIndex`** 是任务游标：offload-L2 **只消费**此下标之后、`node_id=null` 的 offload 条目，**避免把上一个任务的工具调用画进新画布**。

**用户体验映射**：

| 场景 | 任务状态机制的表现 |
|---|---|
| 用户：「继续刚才的 618 主图」 | L1.5 判 `isContinuation=true` → 打开 `002-618主图.mmd` → 看到卡在「合规校验」doing 节点 |
| 用户插一句：「先帮我看详情页竞品」 | 主任务画布折叠；详情页若是短任务则不建画布 |
| 用户：「回到主图」 | metadata / availableMmds → 秒级重激活 → 接着 doing 节点做 |

### 3.5 四层找回与 offload-L3 压缩

#### 注入侧：三层注意力

| 层 | 注入载体 | 典型 token | 变化频率 |
|---|---|---|---|
| Overview | 历史任务 metadata、availableMmds 摘要 | 低 | 任务切换时变 |
| Focus | `<current_task_context>` 内 mmd 全文 | 中（预算 4000 字符 / 20% 窗） | 每轮 L2 更新 |
| Drill-down | 不主动注入；模型持 pointer 自行 read | 按需 | 按需 |

**与长期记忆召回的分工**：`<relevant-memories>` 块必须标注**「不代表当前任务进程，仅作参考」**——召回是按语义相似度捞的；**当前进程的唯一权威是画布**。

#### 存储侧：四层找回路径

```mermaid
flowchart LR
  Q["用户：继续 618 主图<br/>或：竞品价到底是多少"] --> M
  M["L3 metadata<br/>state.json + availableMmds<br/>找到任务入口 002-618主图.mmd"]
  M --> MMD["L2 MMD<br/>打开 mmds/002-618主图.mmd<br/>看到 002-N3 竞品调研 done"]
  MMD --> D{"节点 summary 够吗?"}
  D -->|够| GO["直接继续执行"]
  D -->|不够| J["L1 offload.jsonl<br/>tool_call_id / node_id 查摘要+score"]
  J --> D2{"摘要够吗?"}
  D2 -->|够| GO
  D2 -->|不够| REF["L0 refs/*.md<br/>read_file 原文核对"]
  REF --> GO
```

**设计意图**：MMD 节点自带 summary，**大多数情况不用下钻**——避免两个极端：全塞上下文 → 窗口腐烂；压太狠 → 反复重调工具。

#### offload-L3 三级压缩

三级压缩不是「删完就忘」，而是**删正文、留指针、补画布**：

| 级别 | 触发 | 核心行为 | 效果 |
|---|---|---|---|
| mild | ≥50% | 用 L1 摘要替换 tool_result 正文 | 消息还在，token 大降 |
| aggressive | ≥85% | 删最旧整条 + 历史 mmd 补偿 | 方向感不丢 |
| emergency | ≥95% | 头删→尾删→截断 2000 字 | 极端兜底 |

任何级别都留指针行：`[已卸载] web_search → node_id=…（可取回 result_ref）`——**死指针零容忍**。

### 3.6 分层记忆抽取：L0→L3 金字塔

长期记忆是**跨会话**的另一套子系统，与短期 offload **目录分离、调度分离**。

```mermaid
flowchart TB
  subgraph CAP["写入路径 · auto-capture"]
    RAW["用户对话原文"] --> L0["L0 对话层<br/>l0_conversations + l0_fts<br/>每轮 agent_end 立即落库"]
    L0 --> L1E["core-L1 抽取<br/>一次 LLM：情境切分 + 记忆提取"]
    L1E --> L1R["l1_records + l1_fts<br/>persona / episodic / instruction"]
    L1R --> L2S["core-L2 场景<br/>scene_blocks/*.md + scene_index.json"]
    L2S --> L3P["core-L3 画像<br/>persona.md"]
  end

  subgraph RECALL["读取路径 · auto-recall"]
    L3P --> INJ_S["<user-persona> + <scene-navigation><br/>system 尾部 · 稳定 · 可 cache"]
    L1R --> INJ_D["<relevant-memories><br/>user 前缀 · 每轮变"]
  end

  classDef w fill:#ecfdf5,stroke:#10b981;
  classDef r fill:#eff6ff,stroke:#3b82f6;
  class L0,L1E,L1R,L2S,L3P w;
  class INJ_S,INJ_D r;
```

| 层 | 存什么 | 怎么进 LLM |
|---|---|---|
| **L0** | 对话原文（JSONL + SQLite 双写） | 一般不注入；`conversation_search` 按需 |
| **L1** | 结构化记忆（persona/episodic/instruction） | 语义召回 → `<relevant-memories>` |
| **L2** | 场景块（完整经过的叙事文档） | 导航索引 + `read_file` 读全文 |
| **L3** | 用户画像 | `<user-persona>` 每 session 注入 |

#### 情境切分——抽取的第一道门

core-L1 **不是**「从对话里随便摘句子」，而是先切**情境**：

```
命名规则："我（AI）在和 xxx（用户身份）做 xxx（目标活动）"
         约 30–50 字，单句，全局唯一
切换条件：明确换话题 / 意图转变 / 独立新目标
```

没有切分，L1 记忆会混成一锅，召回精度下降，L2 场景块也无法对齐。

#### 三类记忆与 priority 丢弃

| type | 定义 | 典型例子 | priority 档次 | **低于阈值丢弃** |
|---|---|---|---|---|
| **persona** | 稳定属性、偏好、习惯 | 「卖家主做天猫、偏好暖色调」 | 80–100 核心；50–70 一般 | **<50** |
| **episodic** | 客观事件、决定、计划 | 「2026-06-02 确认了主图方案 v3」 | 80–100 重要；60–70 一般 | **<60** |
| **instruction** | 对 AI 的长期行为规则 | 「以后出图必须带尺寸标注」 | **-1 死命令**；90–100 核心；70–80 重要 | **<70** |

**`-1` 死命令**：用户说「以后别再加尺寸标注了」时，抽取器产出 priority=-1 的删除指令 → 软删冲突条目——记忆系统支持**更新与遗忘**。

#### 抽取节奏

| 机制 | 作用 |
|---|---|
| **warmup 1→2→4→5** | 新 session 前几轮就出记忆；第二次对话即可召回 |
| **idle 600s** | 用户切走再回来前强制收口 |
| **L2 只降不升定时器** | 900–3600s 内必跑场景归纳 |
| **dedup** | 写入前 LLM 去重合并 |
| **maxMemoriesPerSession=20** | 防 burst 写入撑爆 FTS |

#### 召回注入：stable/dynamic 拆分

```mermaid
flowchart LR
  subgraph STABLE["appendSystemContext · system 尾部"]
    P["<user-persona>"]
    S["<scene-navigation>"]
    G["<memory-tools-guide>"]
  end
  subgraph DYNAMIC["prependContext · user 前缀"]
    R["<relevant-memories>"]
  end

  STABLE --> CACHE["Prompt Cache 可命中<br/>省成本 · 降延迟"]
  DYNAMIC --> NOCACHE["每轮几乎都变<br/>但不拖累 stable 前缀"]
```

若把召回、画布、工具指南**混在一个块**里注入，只要 `<relevant-memories>` 变，前面可 cache 的 persona/场景也会被判为「新内容」——这是纯工程收益点。

### 3.7 事件记忆（episodic）与三类记忆分工

| 概念 | 腾讯实现 | Crispix 现状 | v7 基线 |
|---|---|---|---|
| **episodic 记忆** | `l1_records.type=episodic`，一句完整事件陈述 | 部分落在 `fact_card` | 迁入 SQLite L1 |
| **L0 对话原文** | **JSONL + SQLite** 双写 | 无对等 | P4 双写对齐 |
| **events.jsonl** | **不存在** | artifact/tool 事件 | P1 后废弃 → MySQL product_file |

**episodic 句式硬约束**：「用户（姓名）在 [绝对时间] 于 [地点] [做了某事（可含起因、经过、结果）]」——必须独立完整，跳出当前对话也能看懂。

| 用户说的话 | 应抽类型 | 为什么 |
|---|---|---|
| 「我是做天猫手机壳的」 | persona | 稳定身份 |
| 「这版主图定稿了，就用 v3」 | episodic | 带时间的事件 |
| 「以后每次都要先给我两个方向选」 | instruction | 「以后」= 长期规则 |
| 「这次帮我改成红色」 | **不抽** | 一次性操作 |
| 「算了，以后别加角标了」 | instruction, **priority=-1** | 撤销旧规则 |

### 3.8 实例：短会话 vs 长会话

#### 短会话：单轮问答「天猫主图一般多大？」

**会话特征**：1 轮 user + 1 次 `web_search`；L1.5 判 `isLongTask=false` → **不建 mmd**。

**磁盘**：仅 `state.json`（activeMmdFile: null）+ 1 行 jsonl + 1 个 refs 文件。无 mmds/ 目录。

**LLM 看到的 system prompt**：Base + `<memory-tools-guide>`（仅此）。无 `<user-persona>`、无 `<scene-navigation>`、无 `<current_task_context>`。

#### 长会话：618 主图方案第 18 轮

**会话特征**：L1.5 `isLongTask=true`；15+ 次工具；offload-L3 mild 已替换部分 tool_result。

**LLM 看到的完整 prompt 组成**：

```mermaid
flowchart TB
  subgraph LONG["长会话 prompt 组成"]
    L1["base system"]
    L2["user-persona + scene-nav + tools-guide"]
    LM["current_task_context mmd"]
    LR["relevant-memories"]
    LU["user 问题"]
    LX["部分 tool_result 已变摘要指针"]
    L1 --> L2
    L2 --> LM
    LM --> LR
    LR --> LU
    LU --> LX
  end
```

**已被 offload-L3 mild 替换的 tool_result**（消息仍在，正文变短）：

```text
[已卸载至记忆] web_search → node_id=002-N1，tool_call_id=toolu_01CompetitorSearch
摘要：竞品价带39-89元，暖色简约为主流，白底占比高
（完整结果见 result_ref: refs/2026-07-30T10-05-12p08-00.md）
```

| 维度 | 短会话 | 长会话 |
|---|---|---|
| **mmd** | 无（isLongTask=false） | 有；每轮注入 `<current_task_context>` |
| **offload-L3** | 通常不触发 | mild/agg/emergency 逐级生效 |
| **stable system 块** | 通常仅 tools-guide | persona + scene-nav + tools-guide |
| **dynamic user 块** | 可有可无 | 几乎每轮有 `<relevant-memories>` |

### 3.9 公开实验收益区间

| 维度 | 基线 | 卸载+画布后 | 来源 |
|---|---|---|---|
| 长任务 token | 随轮次线性涨 | 省 **31–33%**（SWEbench）；WideSearch 最高 **61%** | 腾讯公开实验 |
| 长任务完成率 | — | SWEbench **58.4%→64.2%**；Toolathlon **20%→35%** | 同上 |
| 跨会话个性化 | PersonaMem **48%** | **76%**（+59% 相对） | 长期记忆接入后 |
| 消融：只卸载不画布 | 省 ~15% token，+~5% | — | 证明画布不可省 |

### 3.10 三条不变式

| 不变式 | 含义 | 监控指标 |
|---|---|---|
| **I1 稳定块不丢** | persona / scene-nav / 工具指南每轮进 system · L3 不碰 | — |
| **I2 卸载必留指针** | refs 在则 result_ref 必有效 | `dangling_pointer_count = 0` |
| **I3 幂等去重** | 同工具+同参数 → 返回缓存 ref | 防重复 image_gen 等 |

### 3.11 三大支撑机制（六大机制之外的必要基础设施）

> §3.1-3.10 的六大机制回答了"记忆系统做什么"。以下三个机制回答"记忆系统怎么安全地做"——它们不直接生产记忆数据，但没有它们，前六大机制无法可靠运行。

#### 机制 A：CleanContextRunner — 隔离的内务 LLM 执行环境

**问题**：offload-L1 摘要、L1.5 判定、L2 画布生成、core-L1 记忆提取、core-L2 场景构建、core-L3 画像生成——全部需要调用 LLM。如果这些"内务 LLM"调用发生在主 Agent 的对话上下文中，会出现灾难性后果：

```
主 Agent 对话历史：
[user] 帮我构建一个 Web 数据看板
[assistant] 好的...
[system] 你是专业的"情境切分与记忆提取专家"...  ← 污染！
```

**设计决策**：所有内务 LLM 调用必须通过 CleanContextRunner 在隔离环境中执行。

**五层隔离策略**（腾讯源码 `clean-context-runner.ts`，~566 行）：

| 层级 | 机制 | 效果 |
|---|---|---|
| ① 空白会话历史 | mkdtemp + 临时 session.json | 不污染主 Agent 对话 |
| ② 替换 system prompt | `systemPromptOverride` 替代 OpenClaw 默认身份 | 省 ~5000 tokens，避免指令干扰 |
| ③ 禁用工具 | `disableTools: true` | API 不发送 tool definitions |
| ④ 空工作区 | 稳定空目录 | bootstrap/skills 扫描无内容 |
| ⑤ 禁用插件 | `plugins.enabled: false` | 不加载其他插件 |

**Crispix 对应**：当前无等价物。P1 开始新增 `CleanContextRunner.java`，内部调用现有 `MemoryLlmClient` 但创建新的 `AgentContext` 而非复用主 Agent 的。模型回退链：`modelRef → provider+model → 主配置 agents.defaults.model → 内置默认`。

#### 机制 B：Pipeline 调度器状态机 — 异步不阻塞 + 渐进式节奏

**问题**：L0→L1→L2→L3 的分层蒸馏如果每次 agent_end 都同步执行，用户需要等数分钟才能看到结果。

**设计决策**：前台 capture 先落盘（L0），重型抽取异步后台调度。

**Warm-up 策略**（新会话渐进加速）：

```
稳态：everyNConversations = 5 轮触发一次 L1
Warm-up 路径（新会话）：
  第1轮 → warmup=1 → 立即触发 L1（捕获早期关键信息）
  第2轮 → warmup=2 → 跳过
  第3轮 → warmup=4 → 触发 L1 → warmup 翻倍
  ... → 8 → 16 → 到达 everyN=5 → warmup=0（毕业到稳态）
```

**L2 downward-only timer**：L2 的定时器只能向更早移动，不能推迟。两条边界：
- `maxInterval` 上限：即使没有新 L1 完成，maxInterval 后保底触发 L2
- `minInterval` 下限：距上次 L2 未满 minInterval 绝不触发

**冷会话豁免**：`max-interval` 触发时检查 `now - last_active_time >= sessionActiveWindowMs`（默认 24h），冷会话不触发 L2（避免浪费 LLM 调用）。`delay-after-l1` 触发时豁免此检查（因为 L1 完成本身就证明活跃）。

**L3 全局互斥**：`l3Running` 锁 + `l3Pending` 去重标记。L3 运行期间新的 L2 完成时标记 pending，L3 结束后自动重入队。

**错误恢复**：

| 层级 | 场景 | 恢复策略 | 最大重试 |
|---|---|---|---|
| L1 | LLM 调用失败/超时 | 消息放回 buffer → 30s 重试 | 5 次 |
| L2 | 提取失败 | 重新 arm maxInterval timer | 无限（间隔长） |
| Destroy | pipeline 未完成 | 2s 超时 → persist checkpoint → 下次 recoverPendingSessions() | 永远不丢 |

**Crispix 对应**：P4 新增 `PipelineManager.java`；P1-P3 期间 offload 路径用 `SessionSerialExecutor` 串行。关键不同：腾讯的 `flushSession` 只处理单 session 不破坏其他 session，Crispix 的当前实现无此语义，需在 P4 重构。

#### 机制 C：MMD 注入保护规则

**问题**：MMD 注入到 messages[] 时，如果插入位置正好落在 `tool_use → tool_result` 对之间，Agent 会看到孤立的 tool_result 而找不到对应的 tool_call——导致幻觉。

**两条强制保护规则**：

1. **不拆散 tool_call/tool_result 对**：`findActiveMmdInsertionPoint()` 检查插入点是否落在 `tool_use → tool_result` 之间，如果是则向后退过整个 pair。实现：从插入点向前扫描，遇到 tool_result 就向前找对应的 tool_use，退到 tool_use 之前。

2. **L1.5 门控**：当 L1.5 判定未完成（`l15Settled = false`）时，**跳过所有 MMD 注入**。新会话开始时的 L1.5 尚未判定任务是"延续"还是"全新"，此时注入旧 MMD 会导致干扰且无法撤回。

**Crispix 对应**：P2 实现 `MmdInjector.java` 时必须同时实现这两个保护。当前 Crispix 的 `MermaidCanvasRendererImpl` 是静态确定性渲染，不存在此问题——但迁移到 LLM 驱动的 MMD 后必须处理。

### 3.12 实现细节文档索引

> §3.1-3.11 描述了架构层面的"是什么"和"为什么"。每个模块的**具体实现：Prompt 全文、算法伪代码、Java 适配要点、腾讯源码行号对应**，见配套文档：

| 文档 | 路径 | 用途 |
|---|---|---|
| **实现细节手册** | `Crispix-Memory-Implementation-Cookbook.md`（同目录） | 按 Phase→PR 组织，每个任务含 Prompt 全文 + 算法 + Java 适配 |
| **腾讯深度解析** | `tencentdb-agent-memory-深度解析.md`（同目录） | 3775 行腾讯源码逐层解析，作为实现参照手册 |

实现者工作流：打开本 v7-refined → 找到当前 Phase 和 PR → 打开 Implementation Cookbook 对应章节 → 对着 Prompt + 算法伪代码 + 腾讯源码行号逐段实现。

---

## 4. 架构设计

### 4.1 存储分层

```mermaid
flowchart TB
  subgraph FS["文件系统 · AgsSandboxManager"]
    direction TB
    subgraph CO[".memory/context-offload/"]
      JL["jsonl + refs + mmd + state"]
    end
    subgraph MT[".memory/memory-core/"]
      DB["memory.db · FTS5"]
      L0J["conversations/*.jsonl"]
      PM["persona.md + scene_blocks/"]
      CK[".metadata/checkpoint.json"]
    end
  end
  subgraph MYSQL["MySQL · 仅产品层"]
    CHAT["chat_message"]
    PLAN["message_plan"]
    PFS["product_file"]
  end
  FS -.-> MYSQL
```

**记忆域终态**：MySQL 记忆六表 **全部退出**。events.jsonl 在 P1 后停写。core-L0 为 JSONL+SQLite **双写**。

### 4.2 存储布局（磁盘路径契约）

```
<workspace>/.memory/context-offload/{agentName}/
  state.json                      # PluginState（附录 A.3）
  offload-{sessionId}.jsonl       # 每行 OffloadEntry，snake_case
  refs/{iso-sanitized}.md         # offload-L0 工具原文
  mmds/{NNN}-{label}.mmd          # 每长任务一张画布
  sessions-registry.json          # sessionKey → sessionId；LRU 热态索引

<workspace>/.memory/memory-core/    # workspaceId = userId
  memory.db                       # SQLite：l0/l1 + FTS5（附录 A.4）
  conversations/                  # core-L0 按日 JSONL 归档
    YYYY-MM-DD.jsonl              # 一行一消息；与 SQLite 双写
  persona.md
  scene_blocks/*.md
  .metadata/
    scene_index.json
    checkpoint.json               # runner_states + pipeline_states
  .backup/                        # persona 重写前备份（保留 3 份）
  records/                        # core-L1 按 session JSONL（可选镜像）
```

**SQLite 表职责**（完整 DDL 照抄腾讯 `src/core/store/sqlite.ts`）：

| 表 | 存什么 | 写入者 | 读者 |
|---|---|---|---|
| `l0_conversations` | 消毒后的 user/assistant 原文 | core-L0（agent_end）**与 JSONL 双写** | core-L1 切分、conversation_search |
| `l1_records` | 三类记忆：persona / episodic / instruction | core-L1 抽取 | AutoRecall、记忆工具 |
| `l1_fts` / `l0_fts` | BM25 检索索引 | 与 l1/l0 同步 | hybrid/keyword recall |
| `l1_vec` | 向量列（仅 embedding 开启时；Java 侧使用内存 `List<float[]>` 替代，不储 SQLite） | DashScope API | semantic recall |

**memory.db 不需要单独开通 SQLite 云服务**：它是 AGS workspace 里的一个普通文件，持久化与 `persona.md` 相同，走文件系统（local / sandbox）。腾讯开源插件在笔记本上也是 `~/.openclaw/memory-core/memory.db` 一个文件，没有单独的「SQLite 服务器」。

**Java 生态现实：sqlite-vec 不可用**。sqlite-vec 是 C 扩展，通过 Node.js `better-sqlite3` 加载；Java 生态无等价绑定。P4 的实现策略：

```
FTS5 BM25（sqlite-jdbc 原生支持） → 稀疏检索
  +
内存余弦相似度（自算） → 稠密检索
  +
RRF 融合
```

| 腾讯所用 | Crispix 等价 | 说明 |
|---|---|---|
| `better-sqlite3` + `sqlite-vec` 扩展 | `sqlite-jdbc`（仅 FTS5，无 vec 扩展） | xerial/sqlite-jdbc 是 Java 标准选择，支持 FTS5 原生 |
| 向量列储存在 SQLite 虚拟列中 | `List<float[]> l1Vectors` 内存数组（或 MySQL JSON 列备选） | 几千条 1536 维向量仅占 ~200MB 内存 |
| embeddinggemma-300m 本地模型 | 阿里云 DashScope text-embedding-v2 API | Crispix 已有 DashScope SDK，无需部署模型 |
| 腾讯 cos 远程 embedding 服务 | 同上 | 语义一致 |

**为什么内存余弦可行**：单用户即使半年也不过几千条 L1 记忆。10000 条 × 1536 维的 cosine 暴力计算在 Java 中 < 50ms——远低于 DashScope API 的网络延迟。真正需要 ANN 加速的数据量级是百万级别，v7 阶段不需要。

### 4.3 MySQL 记忆表终态退出

**决策**：记忆体系数据层全面对标腾讯——注入与抽取的**唯一真相源**为 AGS 文件系统 + `memory.db`。v5 用于记忆的 MySQL 表终态全部退出记忆链路（停写 + 注入不读）。MySQL 仅保留产品层功能：`chat_message`（历史消息）、`message_plan`（任务计划+checkpoint）、`product_file`（产出物注册表）。

#### MySQL 记忆表终态一览

| 表 | 记忆 oracle？ | 终态 | 最后一环动作 |
|---|---|---|---|
| `fact_card` | 曾是 L1 注入 | ❌ **停写停读** | P4：迁移 → `l1_records`；代码删读路径 |
| `scene` | 曾是 L2 注入 | ❌ **停写停读** | P4：改 `scene_blocks/` + `scene_index.json` |
| `user_persona` | 曾是 L3 注入 | ❌ **停写停读** | P4：改 `persona.md` |
| `conversation_task_state` | 曾是任务进度 | ❌ **停写停读** | P2：改 mmd 注入 |
| `conversation_tool_summary` | 曾是工具摘要 | ❌ **停作注入源** | P1：jsonl+refs；可选异步镜像，**注入不得读** |
| `conversation_context_memory` | L4 滑窗 | ❌ **P6 停写停注入** | P1–P5 过渡；P6 hydrate/appendTurn 关闭 |
| `agent_file_metadata` | 否（产品） | ❌ **废弃** | 设计概念，源码未实现；P1 后产出物走 SSE result 事件推前端 |
| `message_plan` | 否（产品） | ✅ **保留** | 任务计划 + PlanSolve checkpoint（§8.4、`PlanSolve-Checkpoint-Resume-实现方案.md`） |
| `chat_message` 等 | 否（展示） | ✅ **可选保留** | 产品聊天记录，与 MemoryPipeline 解耦 |

#### 注入读路径 × MySQL 停写

| Phase | ContextInjector 读 | Layer 抽取写 | L4 hydrate/summary | 记忆 MySQL 表状态 |
|---|---|---|---|---|
| **P0** | 全读 MySQL 六表 | 写 fact/scene/persona/tool/task | 开 | 注入真相源 |
| **P1** | 仍读 MySQL（含 tool_summary） | tool 主写 **jsonl**；MySQL 镜像可选 | 开 | tool **主写迁出** |
| **P2** | task_state → **mmd**；其余仍 MySQL | **停写** task_state | 开 | task_state **停写** |
| **P3** | 同 P2 | 同 P2 | hydrate 开；**aligned 关 summary 注入** | 同 P2 |
| **P4** | persona/scene/recall → **文件+SQLite** | **停写** fact/scene/persona；写 memory.db | 过渡 | L1–L3 **停写** |
| **P5** | **aligned=true：零读记忆 MySQL** | aligned 仅写 AGS+SQLite | aligned 关 summary | aligned **注入不读** |
| **P6** | 同 P5 aligned | 同 P5 | **停 hydrate/appendTurn** | **记忆域零 MySQL** |

### 4.4 L4 滑动窗口：过渡与终态

**立场**：L4（`conversation_context_memory` + Redis + `appendHistorySummaryBlock`）本质是另一套会话内压缩/滑窗，与腾讯 offload-L3 职责重叠。终态应去掉 L4 注入与写路径。

**命名陷阱**：Crispix L4（MySQL 滑窗）≠ 腾讯 offload-L4（Skill 生成）。文档/代码评审中若出现「L4」，必须标明。

| 名称 | 腾讯 Agent Memory | Crispix v7 | V1 对齐 |
|---|---|---|---|
| offload-L4 | Skill 生成 → `skills/{name}/SKILL.md` | **不做**（用 Crispix Agent Skills） | ⚪ V1 跳过 |
| Crispix L4 | **不存在** | MySQL `conversation_context_memory` 滑窗 | ❌ **P6 退役** |

#### 三阶段路线

| 阶段 | `context_memory.enabled` | `appendTurn` / hydrate | system 里 L4 summary 块 | messages[] 来源 |
|---|---|---|---|---|
| **过渡** | true | 双写可开 | `tencent_aligned=false` 时追加；**true 时不追加** | hydrate(L4) + 当前轮 |
| **软退役** | true | **停写** | 不注入 | 仅当前 session runtime；旧会话可读一次 L4 |
| **终态** | **false** | 无 | 无 | Agent `Memory` + offload-L3；跨会话靠 core recall |

**过渡验收**：`tencent_aligned=true` 时，30 轮工具密集会话**不依赖** L4 summary 块仍可完成任务。

### 4.5 events.jsonl 边界

> `events.jsonl` 是什么、解决什么产品问题、与 offload jsonl 的完整对照 → **§0.5**。此处给存储边界决策 + 产物管理冲突分析。

#### 现状核实

经过源码交叉验证（2026-08-03）：

| 概念 | 源码中存在？ | 实际形态 |
|---|---|---|
| `events.jsonl` | ✅ | `SandboxMemoryBackend.appendEvent()` → `_workspace/events.jsonl` |
| `agent_file_metadata` | ❌ | 仅出现在设计文档中，**Java 源码无一引用** |
| `FileManifestRenderer` | ✅ | 渲染 `AgentContext.productFiles` 内存列表为 LLM 可见的 `<files>` 块 |
| `MemoryWriterImpl.captureArtifact()` | ✅ | 写入 `artifact_produced` 事件到 events.jsonl + 同时更新内存 productFiles |

**实际数据流**：

```
工具执行 → emitArtifactProduced(fileId, cosUrl, fileName, mediaType)
  ├─ ① events.jsonl: 写入 artifact_produced 事件（持久化，用于 replay）
  ├─ ② AgentContext.productFiles: 更新内存列表（不持久化）
  └─ ③ FileManifestRenderer: 从 productFiles 渲染 <files> 块注入 LLM context
```

**关键认知**：events.jsonl 的每一项在 v7 都有专用存储替代，`agent_file_metadata` 从未实现。两者均废弃；产出物统一走 MySQL `product_file` 表。

#### 终态决策

**废弃 events.jsonl，产物走 MySQL product_file 表。**

| events.jsonl 记录 | v7 替代 |
|---|---|
| `user_turn` / `assistant_turn` | `conversations/YYYY-MM-DD.jsonl` + MySQL `chat_message` |
| `tool_call` / `tool_result` | `offload-{sessionId}.jsonl` + `refs/*.md` |
| `artifact_produced` | MySQL `product_file` 表 + SSE `result` 推前端 |
| `plan_updated` | `message_plan` 表 |
| `task_state` | MMD 画布 `mmds/{task}.mmd` |
| `preference_updated` | `persona.md` + memory.db L1 |

**废弃时机**：P1。`MemoryWriterImpl.captureArtifact()` 删除 `memoryBackend.appendEvent()`，新增 `product_file` MySQL INSERT。前端文件列表继续走 SSE `result` 事件（从来不依赖 events.jsonl）。P6 物理删除残留文件。

---

## 5. 分阶段实施计划

### 5.1 排期与里程碑

```mermaid
gantt
  title v7 记忆架构 · 9 周（含 P6）
  dateFormat YYYY-MM-DD
  section Offload
  P1 jsonl+refs+PlanSolve     :p1, 2026-08-01, 14d
  P2 mmd+task_state停MySQL    :p2, after p1, 14d
  section 压缩
  P3 offload-L3               :p3, after p2, 10d
  section Core
  P4 SQLite+停L1-L3 MySQL     :p4, after p3, 18d
  section 退役
  P6 L4退役·记忆域零MySQL      :p6, after p4, 14d
```

| 周次 | Phase | 里程碑 | MySQL 记忆域里程碑 |
|---|---|---|---|
| W1–W2 | P1 | jsonl/refs 上线；PlanSolve 修 pipeline；events.jsonl 停写 | `tool_summary` **主写迁出** |
| W3–W4 | P2 | mmd 画布；L1.5 门神 | **`task_state` 停写** |
| W5 | P3 | offload-L3；关旧压缩 | L4 summary 注入可关闭 |
| W6–W8 | P4 | memory.db + AutoRecall + 文件 persona/scene + PlanSolve checkpoint | **`fact_card/scene/user_persona` 停写** |
| W9 | P6 | 关 L4 + 关旧压缩残余 + 物理删 events | **记忆域零 MySQL** |

### 5.2 各 Phase 改动清单

#### Phase 1 · offload 落盘 + PlanSolve 修 pipeline（~2w）

| 文件 | 类型 | 说明 |
|---|---|---|
| `infra/offload/OffloadStorage.java` | **新增** | writeRefMd / appendOffloadEntries / state.json |
| `infra/offload/SessionSerialExecutor.java` | **新增** | per-session 写队列 |
| `infra/offload/impl/OffloadManagerImpl.java` | **修改** | 写 refs+jsonl；**默认停写** `conversation_tool_summary` |
| `layer/l2/impl/ToolSummaryServiceImpl.java` | **修改** | 从 OffloadManager 调用链移除主写；保留镜像 adapter（可选） |
| `infra/backend/SandboxMemoryBackend.java` | **修改** | 路径 `.memory/context-offload/{agent}/` |
| `dto/OffloadEntry.java` | **修改** | snake_case 字段（附录 A.1） |
| `service/impl/PlanSolveHandlerImpl.java` | **修改** | 删除 slave `setMemoryPipeline(null)` |
| `config/GenieConfig.java` | **修改** | `tencent_aligned`、`offload.data_dir`、`offload.mysql_mirror_enabled` |
| `memory/write/impl/MemoryWriterImpl.java` | **修改** | `captureArtifact()` 删除 `memoryBackend.appendEvent()` 调用 — **废弃 events.jsonl 写入** |
| `memory/runtime/impl/MemoryServiceImpl.java` | **修改** | `replayFromEvents()` 标记 `@Deprecated`，不再调用 |

**验收**：① jsonl 可被附录 A schema 解析；refs 与 jsonl `result_ref` 一致。② PlanSolve 3 slave 注入 chars>0。③ 同一 session jsonl 行序完整、无重复 `node_id`。④ events.jsonl **无新行写入**。

#### Phase 2 · 无限画布 + mmd 注入（~2w）

| 文件 | 类型 | 说明 |
|---|---|---|
| `offload/TaskBoundaryJudge.java` | **新增** | L1.5 门神 |
| `offload/CanvasBuilder.java` | **新增** | offload-L2 LLM patch mmd |
| `offload/MmdInjector.java` | **新增** | `<current_task_context>` |
| `injection/impl/ContextInjectorImpl.java` | **修改** | `{{task_state}}` 改读 mmd |
| `injection/MemoryPromptPlaceholders.java` | **修改** | task_state 来源切换 |
| `infra/canvas/MermaidCanvasRendererImpl.java` | **废弃** | 静态 events→MySQL |
| `layer/l2/impl/TaskStateServiceImpl.java` | **废弃** | **停写** `conversation_task_state` |

**验收**：① `isLongTask=false` 全程无 mmd 文件创建。② 618 长任务：`<current_task_context>` 含 Flowchart TD + `node_mapping`。③ `conversation_task_state` 无新 INSERT。

#### Phase 3 · offload-L3 会话内压缩（~1.5w）

| 文件 | 类型 | 说明 |
|---|---|---|
| `offload/OffloadL3Compressor.java` | **新增** | 50/85/95% 三级 |
| `offload/OffloadStateManager.java` | **新增** | fast-path；L1 lock；QUICK-SKIP 状态 |
| `agent/agent/BaseAgent.java` | **修改** | `tencent_aligned` 时 skip `ContextCompressionService` |
| `history/impl/HistoryMessageInjectorImpl.java` | **修改** | aligned 时**不注入** L4 summary 块 |

**验收**：① 20 组 L3 序列与 TS oracle 对拍。② `tencent_aligned=true`：30 轮 tool 密集 system 无 L4 summary 块仍可完成。③ 旧压缩计数为 0。

#### Phase 4 · core + SQLite + AutoRecall（~2.5w）

| 文件 | 类型 | 说明 |
|---|---|---|
| `core/store/SqliteMemoryStore.java` | **新增** | FTS5；`upsertL0` |
| `core/recall/AutoRecall.java` | **新增** | `provider=none` → keyword FTS |
| `core/l0/L0Recorder.java` | **新增** | agent_end 编排双写 |
| `core/l0/L0JsonlWriter.java` | **新增** | `conversations/YYYY-MM-DD.jsonl` |
| `core/checkpoint/CheckpointManager.java` | **新增** | runner/pipeline 双命名空间 |
| `core/scene/SceneBlockStore.java` | **新增** | scene_blocks + scene_index.json |
| `core/persona/PersonaFileStore.java` | **新增** | persona.md 读写 |
| `read/impl/MemoryReaderImpl.java` | **修改** | stable/dynamic 拆分；读文件+SQLite |
| `injection/impl/ContextInjectorImpl.java` | **修改** | persona/scene/recall 改文件+FTS |
| `pipeline/extraction/impl/LayerExtractionPipelineImpl.java` | **修改** | 写 SQLite+文件；移除 MySQL L1–L3 写 |
| `layer/l1/impl/FactExtractorImpl.java` | **修改** | 停写 `fact_card` → `l1_records` |
| `layer/l2/impl/SceneExtractorImpl.java` | **修改** | 停写 `scene` → scene_blocks |
| `layer/l3/impl/PersonaGeneratorImpl.java` | **修改** | 停写 `user_persona` → persona.md |
| `pom.xml` / `build.gradle` | **修改** | 增加 `sqlite-jdbc` |

**验收**：① FTS top5 与 TS oracle 对拍。② 第二 session：`<relevant-memories>` 含 episodic/instruction，**不读** `fact_card`。③ `persona.md` / `scene_index.json` 存在且注入 chars>0。④ `fact_card` / `scene` / `user_persona` 无新 INSERT。⑤ L0 双写：JSONL 行数 = SQLite 新增 l0 行数。

#### Phase 5 · 灰度（~1w）

| 项 | 说明 |
|---|---|
| `GenieConfig` / Feature flag | `agent.memory.tencent_aligned` 按 userId 5%→100% |
| `ContextInjectorImpl` | **aligned 分支**：session_context 读 jsonl tail，**零读**记忆 MySQL 表 |
| `MemoryReclaimer` + `MemoryCleaner` | retention GC |
| `SessionRegistry.java` | LRU 20 |
| CI | `PlanSolveMemoryIT`；MySQL 零读断言 |
| 回滚 | `tencent_aligned=false` 恢复 P0 读 MySQL |

#### Phase 6 · L4 软退役（~1–2w）

> 2026-08-07 按重构后结构更新类名（impl 消除，NoOp 双实现预埋）。

| 文件（重构后） | 类型 | 说明 |
|---|---|---|
| `history/StandardHistoryHydrator` → `NoOpHistoryHydrator` | 切换 | 新会话不再 hydrate L4 进 messages |
| `history/HistoryTurnAppender` | 停写 | 停止 `appendTurn` |
| `history/ContextMemoryRepository` | 修改 | 新 conversationId **拒绝写** L4 |
| `BaseAgent.appendHistorySummaryBlock` | **删除** | 不再向 system 追加 summary |
| `write/MemoryWriterImpl` / `HistoryOnlyMemoryWriter` | 停写 | 收尾去掉 `appendTurn()` |
| `core/store/SqliteMemoryStore` | 新增 | Reclaimer 接入 `closeWorkspace()`（连接池 GC，修 P5 遗留泄漏） |

**前置门禁**（缺一不可）：① P3 offload-L3 + P4 recall 验收通过。② 618 E2E 零 `<conversation_summary>` 块完成。
**前置修复**：Reclaimer + MemoryCleaner 落地（retention GC + 连接池 GC）；dangling_pointer 检查工具（§9.8 I2）。

### 5.3 PR 切分建议

| PR | Phase | 范围 | 依赖 | 预估 |
|---|---|---|---|---|
| **PR-1a** | P1 | OffloadStorage + OffloadEntry + SandboxMemoryBackend | — | 3d |
| **PR-1b** | P1 | OffloadManagerImpl 三写 + 停写 tool_summary | PR-1a | 3d |
| **PR-1c** | P1 | SessionSerialExecutor + PlanSolveHandlerImpl | PR-1b | 2d |
| **PR-2a** | P2 | TaskBoundaryJudge + CanvasBuilder + SessionRegistry 骨架 | PR-1b | 4d |
| **PR-2b** | P2 | MmdInjector + MmdFingerprintUpdater + ContextInjector task_state | PR-2a | 3d |
| **PR-3a** | P3 | OffloadL3Compressor + OffloadStateManager | PR-1b | 4d |
| **PR-3b** | P3 | 关 ContextCompression + L4 summary NoOp | PR-3a | 2d |
| **PR-4a** | P4 | SqliteMemoryStore + sqlite-jdbc | — | 4d |
| **PR-4b** | P4 | AutoRecall + L0 双写 + CheckpointManager + MemoryReader | PR-4a | 5d |
| **PR-4c** | P4 | Persona/Scene 文件化 + Layer 停写 MySQL + fact 迁移 + PlanSolve checkpoint（§8.4） | PR-4b | 5d |
| **PR-6** | P6 | L4 退役全套 + 关旧压缩残余 + 物理删 events + `context_memory.enabled=false` 默认 | PR-4c | 5d |

**合并策略**：每 PR 须带 Phase 验收子集；**禁止**单 PR 跨 Phase 改 MySQL 读写的「半对齐」状态无 flag 保护。

### 5.4 Phase 门禁

| 从 → 到 | 门禁条件 |
|---|---|
| P1 → P2 | jsonl snake_case 腾讯 parser 校验通过；PlanSolve slave 注入非空 |
| P2 → P3 | 长任务 mmd 注入；**task_state 表 48h 无新行** |
| P3 → P4 | aligned 用户 30 轮无 L4 summary 仍可完成；L3 oracle 20/20 |
| P4 → P5 | FTS top5 对拍；**fact/scene/persona 停写**；第二 session 召回 E2E |
| P5 → P6 | 全量 aligned **2 周**；指标达标；**零 dangling_pointer** |
| P6 → 结项 | 新 session **零 L4**；八表终态签字；AFM 回归通过 |

### 5.5 对齐验收（机械化 · 腾讯 oracle）

1. offload + core 关键 Prompt / 注入模板与源码 diff 为空
2. PLUGIN_DEFAULTS + 运行时常量单测逐项相等
3. offload.jsonl snake_case 被腾讯解析代码校验
4. L3 压缩 20 组序列 Java vs TS oracle 对拍
5. FTS 检索 top5 对拍
6. `tencent_aligned=false` 回退可用
7. **（P4）** core-L0 JSONL 与 SQLite 行数一致
8. **（P5+）** aligned 路径：ContextInjector **无**记忆 MySQL Repository 调用
9. **（P6）** 新 conversation：**无**六表 INSERT；618 30 轮 **零** L4 summary

---

## 6. 短期记忆子系统规格（Context Offload）

> 每个模块回答「为什么做 · 怎么做 · 效果」；机制原理见 §3；数据契约见附录 A/B；内务 LLM Prompt 见附录 C。

### 6.1 OffloadStorage · 三形态落盘

**职责**：工具结果拆为 L0 原文 / L1 摘要 / L2 节点，写入磁盘三处。

| 操作 | API | 关键约束 |
|---|---|---|
| writeRefMd | 写 `refs/{iso-sanitized}.md` | **L1 调 LLM 之前**必先落盘；返回相对路径 |
| appendOffloadEntries | 追加 `offload-{sessionId}.jsonl` 一行 | snake_case；`tool_call_id` 去重 |
| writeMmd / patchMmd | 写 `mmds/{NNN}-{label}.mmd` | 每长任务一文件；元数据行 `%%{taskGoal...}%%` |
| writeState | 覆盖 `state.json` | 活跃 mmd、counter、L3 游标 |

**目录结构**（agent 级共享 + session 级 jsonl）：

```
.memory/context-offload/{agentName}/
├── state.json                    # activeMmdFile, mmdCounter, lastSessionKey...
├── sessions-registry.json        # sessionKey 注册表
├── offload-{sessionId}.jsonl     # 每 session 独立 append-only
├── refs/{iso-sanitized}.md       # L0 工具原文
└── mmds/{NNN}-{label}.mmd        # 每长任务一张画布
```

**并发**：同一 sessionId 内所有写操作经 `SessionSerialExecutor` 串行，防 jsonl 乱序。

**落点**：`OffloadStorage.java`（P1 新增）；`AgsSandboxManager` 复用 `appendLine/readFile/writeFile`。

### 6.2 offload-L1 · 工具结果摘要

**触发**：`after_tool_call` 入 buffer → pending ≥ 4 或 `think()` 前强制 flush。

**流程**：① 每个 ToolPair **先** `writeRefMd` 落 L0 原文 → ② 批 ≤5 调内务 LLM 摘要 → ③ `appendOffloadEntries` 追加 jsonl。

| 参数 | 值 |
|---|---|
| 强制触发阈值 | pending ≥ 4 |
| LLM 单批上限 | 5（L1_BATCH_SIZE） |
| 输入截断 | params 500 / result 2000 字符 |
| 重试 | 3 次/批；失败降级 `[L1 degraded]`, score=0 |
| HEARTBEAT 过滤 | 含 HEARTBEAT.md 的 pair 丢弃 |

**jsonl 行结构**（附录 A.1）：

```json
{"timestamp":"2026-07-30T10:05:12+08:00","node_id":null,"tool_call":"web_search: ...","summary":"竞品价带39-89元","result_ref":"refs/...","tool_call_id":"toolu_...","score":9}
```

**效果**：单条 tool_result 从数千 token → ~50 token + 指针；细节通过 `result_ref` 可恢复。

### 6.3 offload-L1.5 · 任务边界判定（门神）

**触发**：每轮 `run(query)` 开始。

**流程**：

```mermaid
flowchart TB
  IN["三源输入<br/>recentMessages + currentMmd + availableMmds≤10"] --> LLM["内务 LLM (L15_SYSTEM_PROMPT)"]
  LLM --> J["TaskJudgment 五字段<br/>taskCompleted / isLongTask / isContinuation / continuationMmdFile / newTaskLabel"]
  J --> APP["handleTaskTransition"]
  APP --> SET["l15Settled=true"]
```

**`isLongTask` 闸门**（最关键）：

| isLongTask | 含义 | 行为 |
|---|---|---|
| false | 闲聊/单轮问答 | **永不建画布**；仅 refs+jsonl |
| true | 多步工程 | 创建或续写 mmd；L2 归入节点 |

**状态转移**：延续旧任务 → 激活 `continuationMmdFile`；新长任务 → `createNewMmd`；短任务/完工 → `activeMmd=null`。每次判定后 `pushBoundary(startIndex)` 隔离新旧任务 tool_call。

**边缘行为**（P2 必实现）：`l15PromptHash` 去重（同轮跳过）、`task_switch_flush`、`l15ConsecutiveNullCount` 兜底、L2 门控（必须 `l15Settled`）、internal session 排除。

**失败兜底**：1 次重试（3s）→ failSafe：`pushBoundary(short)`, `activeMmd=null`。

#### TaskJudgment 五字段判定条件链路（对齐腾讯 l15-prompt.ts）

**判定顺序**：`taskCompleted`（独立）→ `isLongTask`（独立）→ `isContinuation`（检索历史）→ `④⑤`（联动取值）。

```mermaid
flowchart LR
    subgraph 独立判定
        A["① taskCompleted<br/>currentMmd 全 done 且无后续 → true<br/>仍在 doing / 修 bug → false<br/>无 currentMmd → 必填 true"]
        B["② isLongTask<br/>多步复杂工程 → true<br/>闲聊 / 单轮问答 → false"]
        C["③ isContinuation<br/>新诉求 vs availableMmds taskGoal<br/>高度重合 → true<br/>不重合 / 无历史 → false"]
    end
    subgraph 联动取值
        A2["④ continuationMmdFile<br/>依赖③：③=true → 填精确文件名<br/>否则 → null"]
        B2["⑤ newTaskLabel<br/>依赖②③：②=true 且 ③=false<br/>→ kebab-case ≤30 字符<br/>否则 → null"]
    end
    C -- "true" --> A2
    B -- "true" --> B2
    C -- "false" --> B2
```

| 字段 | 判定条件（何时取 true/值） | 反例条件（何时取 false/null） | 依赖 |
|---|---|---|---|
| `taskCompleted` | currentMmd 所有节点 done 且无后续 | 仍在解决 doing 节点 / 修 bug；**无 currentMmd 时必填 true** | 无（独立） |
| `isLongTask` | 多步复杂工程（规划-执行-总结） | 闲聊 / 单轮问答 / 单次工具调用；**false 时永不建画布** | 无（独立） |
| `isContinuation` | 新诉求与 availableMmds 某 taskGoal 语义高度重合（时间近） | 不重合 / 无历史画布 | 无（独立，但依赖历史检索） |
| `continuationMmdFile` | isContinuation=true 时，填 availableMmds 中精确文件名（不含路径前缀） | isContinuation=false → null | **←③** |
| `newTaskLabel` | isLongTask=true 且 isContinuation=false 时，生成 kebab-case 标签（≤30 字符） | 其余情况 → null | **←②③** |

**互斥规则**：`continuationMmdFile` 与 `newTaskLabel` **不会同时非空**——延续则填画布名，全新则填新标签，两条路径二选一。

**状态转移决策树**（`handleTaskTransition` 完整组合逻辑）：

```mermaid
flowchart TB
    C{"taskCompleted?"}
    C -- "true 任务已结束" --> C1{"延续 + 指向画布?"}
    C1 -- "是" --> R1["reactivateMmd 恢复画布<br/>例：宣布完工后又回去继续"]
    C1 -- "否" --> C2{"isLongTask?"}
    C2 -- "true + newLabel" --> N1["createNewMmd 新建画布<br/>例：618完工 → 双11新任务"]
    C2 -- "false 闲聊/短任务" --> S1["清空活跃画布<br/>回闲置态 · 仅 refs+jsonl"]
    C -- "false 进行中" --> C3{"isContinuation?"}
    C3 -- "true" --> R2["reactivateMmd 恢复画布<br/>例：继续没做完的618主图"]
    C3 -- "false" --> C4{"isLongTask?"}
    C4 -- "true + newLabel" --> N2["createNewMmd 新建画布<br/>例：换需求写周报"]
    C4 -- "false 短任务" --> S2["不建画布<br/>仅 refs+jsonl"]
```

**场景举例**（availableMmds 含 `003-618-main-image.mmd`，进度 2/5）：

| 用户说法 | 五字段判定 | 状态转移效果 |
|---|---|---|
| "继续做 618 主图" | completed=false · long=true · **cont=true** · mmd=003 · label=null | reactivateMmd 切回 003 → offload 节点继续叠加 → **PlanSolve 恢复 checkpoint 续跑** |
| "618 跑通了，辛苦" | completed=true · cont=false · long=true · label=null | 无新标签 → 清空活跃画布，任务归档 availableMmds |
| "618 完工了，做双11 主图" | completed=true · cont=false · long=true · **label=double11-main-image** | createNewMmd 新建 004，003 归档 |
| "今天天气怎么样" | completed=true · long=false · cont=false | 不建画布、清空画布，纯对话仅 refs+jsonl |

**PlanSolve checkpoint 消费方**（衔接 §8.4）：`isContinuation` 兼任 checkpoint 恢复闸门——
true → 放行恢复 message_plan 从断点续跑；false（放弃旧任务）→ 清理废弃 checkpoint 并正常规划新任务；判定缺失（`lastJudgment=null`）→ 保守不恢复（宁可不恢复，不可误恢复）。

### 6.4 offload-L2 · Mermaid 画布维护

**触发**：`node_id=null` 条目 ≥4 或距上次 L2 ≥300s + 有新 null。

**流程**：`checkL2Trigger` → `runL2WithBackend`（null→wait 领取）→ LLM 输出 `replace_blocks`（行号 patch）或 `write`（全量重写）→ `node_mapping` 回填 jsonl `node_id`。

| 参数 | 值 |
|---|---|
| 批上限 | 30 条/次 |
| wait 重试 | ≥120s |
| 硬约束 | 每个新 `tool_call_id` 必须映射到 node（prompt 约束 + 众数兜底） |

**mmd 结构**（附录 B.2）：

```mermaid

flowchart TD
  002-N1["竞品调研: 价带39-89，暖色为主 status: done"]
  002-N2["规范确认: 800x800 JPG status: done"]
  002-N3["主图 v3: 出图与微调 status: doing"]
  002-N1 --> 002-N3
  002-N2 --> 002-N3
```

**效果**：相对「只卸载」再提升 ~15–18pp 完成率（腾讯消融实验）；磁盘 mmd ≤4000 字符控制 Focus 层 token。

### 6.5 offload-L3 · 三级上下文压缩

**职责**：messages[] 随轮次增长后，在不丢指针的前提下压缩回守卫线以下。

| 级别 | 触发 | 行为 | 效果 |
|---|---|---|---|
| mild | ≥50% 窗口 | L1 摘要替换 tool_result 正文 | 消息还在，token 大降 |
| aggressive | ≥85% | 删最旧整条 + 历史 mmd 补偿 | 方向感不丢 |
| emergency | ≥95% 或 stall | 头删→尾删→截断 2000 字 | 极端兜底 |

**关键常量**：mild 0.5 / aggressive 0.85 / emergency 0.95 / emergencyTarget 0.6；MILD_CASCADE_SCORE 7→1；FAST_EST_SAFETY_MARGIN 0.85。

**边缘行为**（P3）：QUICK-SKIP（连续 5 次强制精确计数）、orphan tool_use 修复（悬空 block strip）、user 消息保护（遇 user stall→强制 emergency）、`_mmdContextMessage` / `_mmdInjection` 永不删。

Token 计数：tiktoken · `cl100k_base`（非 o200k）；可选 heuristic `中文/1.7 + 其余/4`。

### 6.6 MmdInjector · 活跃画布注入

**职责**：磁盘上的 mmd LLM 看不到，需每轮注入 `messages[]` 且全局唯一。

**生命周期**：

```mermaid
sequenceDiagram
  L15->>L15: l15Settled=true
  INJ->>INJ: removeMmdMessages（删旧 _mmdContextMessage）
  INJ->>LLM: 插入唯一一条新画布消息（覆盖式）
```

**注入模板**（`<current_task_context>`）：

```text
【当前活跃任务的mermaid流程图】**任务目标:** ... **任务文件:** ... **节点索引:** ...
```mermaid
flowchart TD
  002-N1["... status: done"] --> 002-N3["... status: doing"]
```
标记为 "doing" 的节点是近期焦点...
```

### 6.7 短会话 vs 长会话 Prompt 组成

| 维度 | 短会话（isLongTask=false） | 长会话 |
|---|---|---|
| mmd | 无 | 每轮注入 `<current_task_context>` |
| system stable 块 | 仅 tools-guide | persona + scene-nav + tools-guide |
| dynamic 块 | 少或无 | 几乎每轮有 `<relevant-memories>` |
| offload-L3 | 通常不触发 | mild/agg/emergency 逐级 |
| tool_result | 原文 | mild 后变摘要指针 |

**长会话 system prompt 组成**：Base → `<user-persona>` → `<scene-navigation>` → `<memory-tools-guide>`。短会话仅 Base + tools-guide。

---

## 7. 长期记忆子系统规格（Memory Core）

> 命名提醒：本节 core-L1/L2/L3 ≠ §6 offload-L1/L1.5/L2/L3。

### 7.1 金字塔总览

```mermaid
flowchart TB
  RAW["core-L0 原文采集<br/>conversations/YYYY-MM-DD.jsonl + memory.db 双写"]
  L1["core-L1 情境切分+三类抽取<br/>persona / episodic / instruction"]
  L2["core-L2 场景块整合<br/>scene_blocks/*.md · heat 热度 · maxScenes=15"]
  L3["core-L3 用户画像<br/>persona.md ≤2000 字符"]
  REC["AutoRecall<br/>FTS5 BM25 · hybrid/keyword"]
  RAW --> L1 --> L2 --> L3
  L1 --> REC
  L3 --> INJ["stable 块注入"]
  REC --> INJ2["dynamic 块注入"]
```

### 7.2 调度节奏（PipelineManager）

| 参数 | 值 | 说明 |
|---|---|---|
| warmup | 1→2→4→5 轮 | 渐进触发 L1；防冷启动一次性灌入 |
| L1 idle | 600s | 无新消息后触发 |
| L2 间隔 | 900–3600s 只降不升 | L1 完成后延迟 10s → LLM+沙箱写 scene_blocks |
| L3 persona | 4 类触发（显式请求/冷启动/首场景/新记忆≥50条） | LLM+write 仅 persona.md |

### 7.3 core-L1 · 情境切分 + 三类记忆提取

**输入**：上一情境名 + 背景消息（只读）+ 待提取新消息（带 id/timestamp）。

**一次 LLM 完成**：情境切分 + persona/episodic/instruction 三类抽取。

**产出 JSON 结构示例**：

```json
[{
  "scene_name": "我（AI）在和天猫卖家做618手机壳主图",
  "message_ids": ["msg_101","msg_102","msg_103"],
  "memories": [
    {"content":"用户（李老板）是天猫手机壳卖家，偏好暖色简约风","type":"persona","priority":85},
    {"content":"用户（李老板）在 2026-07-30 于天猫店铺确认了主图尺寸为 800x800 JPG","type":"episodic","priority":90},
    {"content":"用户要求 AI 以后出主图时必须带尺寸标注","type":"instruction","priority":95}
  ]
}]
```

**System Prompt 全文** → 附录 G.1（字节级照抄 `l1-extraction.ts` L16-102）。

### 7.4 core-L2 · 场景块整合（碎片 → 叙事）

**执行方式**：LLM + 沙箱工具（read/write/edit），**只能**操作 `scene_blocks/`。

**产出**：`scene_blocks/{场景名}.md`（带 META 头：created/updated/summary/heat）+ `.metadata/scene_index.json`。

**策略优先级**：UPDATE > MERGE > CREATE；场景上限 15。

**System Prompt** → 附录 G.2。

### 7.5 core-L3 · 用户画像（persona.md）

**产出**：`persona.md`（≤2000 字符），含 Archetype / Basic Info / Preferences / Chapter 1 Context / Chapter 3 Interaction Protocol。

**效果**：PersonaMem 48%→76%（+59% 相对）。

**System Prompt** → 附录 G.3。

### 7.6 AutoRecall · 检索注入

**位置**：`think()` 第一步（≤5s 超时，失败跳过）。

**策略**：`provider=none` → keyword FTS（BM25）；`provider=openai` 等 → hybrid（RRF K=60）。

| 块 | 注入位置 | 内容 | cache 策略 |
|---|---|---|---|
| stable（persona + scene-nav + tools-guide） | system 尾部 | 变化频率低 | 可 cache |
| dynamic（relevant-memories） | user 前缀 | 每轮变化 | 不 cache |

**注入模板**（对齐腾讯 `auto-recall.ts`）：

```text
<relevant-memories>
以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：
- [instruction] 用户要求 AI 以后出主图时必须带尺寸标注
- [episodic] 用户（李老板）在 2026-07-30 确认了主图方案 v3 定稿
</relevant-memories>
```

### 7.7 L0 双写 + Checkpoint（双重保险）

**双写**：每次 `agent_end` → `L0Recorder` 同时写 JSONL (`conversations/YYYY-MM-DD.jsonl`) + SQLite (`l0_conversations`)，同事务边界，行数一致。

**Checkpoint**（防 split-brain）：`runner_states`（L0 cursor）与 `pipeline_states`（调度）分命名空间写入 `.metadata/checkpoint.json`；原子 capture（文件锁）；冷启动 `pluginStartTimestamp` 防历史全量灌入。

### 7.8 Retention（Reclaimer + Cleaner · P6）

| 组件 | 职责 | 安全阀 |
|---|---|---|
| MemoryReclaimer | 过期 offload jsonl/refs/mmd；截断过大 log | `retentionDays∈(0,3)` 强制视为 0 |
| MemoryCleaner | 按日清理 conversations/records/SQLite 过期行 | 同上 |

**AGS 注意**：只删 `.memory/` 下过期文件。`_workspace/events.jsonl` 在 P1 后已停写，**P6 可物理删除残留文件**。

---

## 8. PlanSolve 适配

### 8.1 问题

v5 中 slave executor 创建时调用 `setMemoryPipeline(null)`，导致子任务工具调用不写 jsonl/refs/mmd——长任务分派给 slave 后记忆全丢。

### 8.2 修复（P1）

| 文件 | 改动 | 说明 |
|---|---|---|
| `PlanSolveHandlerImpl.java` | 删除 `setMemoryPipeline(null)` | slave 与 master **共用**同一 MemoryPipeline |
| `SessionSerialExecutor.java` | 新增 per-session 写队列 | 同一 sessionId 全部写操作串行；slave 与 master 共享队列 |

**效果**：slave 的工具调用进同一 `offload-{sessionId}.jsonl`；画布/node 不丢；jsonl 行序完整。

### 8.3 验收

PlanSolve 3 slave 并发 → jsonl 行序无乱序；每个 slave 工具调用 `OffloadEntry` 存在；`<current_task_context>` node_mapping 含 slave tool_call_id。

### 8.4 PlanSolve 任务中断 → 继续执行（V1 必须解决）

> 这是 PlanSolve 模式与记忆系统最深层的交互问题。§8.1-8.3 解决了"工具结果怎么记录"，但没解决"任务中断后怎么恢复执行状态"。

#### 问题分析

PlanSolve 的执行状态（Plan 结构、步骤状态、迭代计数）全部存储在纯内存 Java 对象中：

```
PlanSolveHandlerImpl.handle() 的运行时状态（全部内存）:
  ├── PlanningAgent.planningTool.plan:
  │     title: "618主图设计"
  │     steps: ["调研竞品价格带", "生成方案A", "生成方案B", "对比选择", "定稿输出"]
  │     stepStatus: ["completed", "completed", "in_progress", "not_started", "not_started"]
  │     notes: [...]
  ├── stepIdx = 3（当前迭代步数）
  └── ConcurrentHashMap<String, String> slaveResults（子任务结果）
```

**会话中断时**：Plan 结构、stepStatus、stepIdx、slaveResults ——全部丢失。新会话只知道"有个任务叫618主图设计，做到方案B了"（来自 MMD 画布），但不知道 Plan 的具体结构、不知道当前在第几步、不知道子任务的具体输出。

**现有机制能恢复的**：
- MMD 画布：任务结构 + 节点状态（粗粒度）
- auto-recall：项目上下文 + 技术栈偏好

**无法恢复的**：
- Plan 的完整结构（title, steps[], stepStatus[], notes[]）
- 当前迭代位置（stepIdx）
- 子任务中间结果
- **最关键**：PlanningAgent 不知道"我刚才是怎么规划这个任务的"

#### 解决方案：Plan 状态持久化 + Resume 注入

核心思路：**不尝试恢复 Java 对象，而是把 Plan 状态注入到新会话的 system prompt 中，让 LLM 自己重建执行上下文。**

**存储方案**：复用现有 `message_plan` 表（MySQL），不引入新的文件 I/O。该表已有 `title`、`steps`(JSON)、`step_status`(JSON)、`notes`(JSON) 字段，恰好匹配 Plan 的全部状态。未使用的 `stages`(JSON) 列存 `{stepIdx, mode}` 元数据。零 DDL 变更。

```
会话1（中断）:
  agent_end 前最后一次迭代 →
    ├─ ① savePlanCheckpoint() → upsert message_plan（message_id="{sessionId}_plan_ckpt"）
    └─ ② MMD 画布已在磁盘（done/doing/todo 节点）

会话2（继续执行）:
  handle() 入口 →
    ├─ ① L1.5 判定: isContinuation=true
    ├─ ② loadPlanFromCheckpoint() → 读 message_plan → 恢复 Plan + 注入 Resume Prompt
    ├─ ③ planning.getNextTask() → 取 in_progress 步骤（不调 planning.run(query) 重新规划）
    └─ ④ stepIdx 从 stages JSON 恢复，不从 0 开始

  结果：PlanningAgent 收到以下额外信息 ──
    "你正在恢复之前的任务。任务计划如下：
     [message_plan 中恢复的完整 Plan 结构]
     当前进度：第 3/5 步（方案B生成）
     请基于以上状态继续执行。不要重新规划已完成步骤。"

**放弃任务场景（恢复条件必须绑定 L1.5）**：checkpoint 记录存在 ≠ 用户在延续任务。
任务执行中途用户改口（"算了，去做别的"）时，若只看记录存在就恢复，会误恢复旧 Plan，
且 `PlanningTool.createPlan` 因 "A plan already exists" 卡死 LLM。因此恢复条件收紧为
**L1.5 判定 `isContinuation=true` AND message_plan 有记录**，缺一不可：
- `isContinuation=true` → 恢复 checkpoint，从断点续跑
- `isContinuation=false`（开启新任务）→ **跳过恢复 + 清理废弃 checkpoint**（防僵尸/防误恢复），正常规划新任务
- 判定缺失（`lastJudgment=null`）→ 保守不恢复（宁可不恢复，不可误恢复）

实现上需要给 `TaskBoundaryJudge` 暴露判定结果（`CanvasSessionState.lastJudgment` +
`isContinuation(workspaceId)`），并在 handle() 恢复检查前主动触发一次 L1.5 判定
（按 lastJudgedTurnIndex 轮次去重，总 LLM 调用次数不变，仅提前时序）。
完整实现见 `PlanSolve-Checkpoint-Resume-实现方案.md` §2.5。
```

**精确实现**：见 `PlanSolve-Checkpoint-Resume-实现方案.md`（同目录，411 行）。关键注入点 6 个，全部在 `PlanSolveHandlerImpl.handle()` 中，零侵入 PlanningAgent/PlanningTool/Plan。

---

## 9. 工程实施

### 9.1 终态目录结构（磁盘 + 代码）

#### 文件系统（AGS Sandbox / 本地 workspace）

```
<workspace>/
│
├── .memory/                              ← 所有记忆数据（P6 后唯一真相源）
│   │
│   ├── context-offload/{agentName}/      ← Context Offload · session 级
│   │   ├── state.json                    # 持久化状态：activeMmdFile, mmdCounter, lastOffloadedToolCallId
│   │   ├── sessions-registry.json        # sessionKey → sessionId，LRU 热态索引
│   │   ├── offload-{sessionId}.jsonl     # L1 工具调用级摘要（每 session 独立）
│   │   ├── refs/                         # L0 工具结果原文
│   │   │   └── {toolCallId}-{iso}.md
│   │   └── mmds/                         # L2 Mermaid 任务画布（跨 session 共享）
│   │       └── {NNN}-{label}.mmd
│   │
│   └── memory-core/                      ← Memory Core · userId 级（P4 起）
│       ├── memory.db                     # SQLite：l0/l1 + FTS5 + 向量列
│       ├── conversations/                # core-L0 按日 JSONL 归档
│       │   └── YYYY-MM-DD.jsonl
│       ├── persona.md                    # L3 用户画像（含 scene-navigation）
│       ├── scene_blocks/                 # L2 场景叙事块
│       │   └── {场景名}.md
│       ├── .metadata/
│       │   ├── scene_index.json          # 场景文件索引
│       │   └── checkpoint.json           # runner_states + pipeline_states
│       └── .backup/                      # persona 重写前备份（保留 3 份）
│
└── _workspace/                           ← 沙箱工作区（Agent 工具操作区，非记忆目录）
    └── events.jsonl                      # P1 后停写，P6 物理删除
```

#### MySQL 表（仅保留产品层，记忆域零 MySQL）

| 表 | 职责 | 写入者 | 终态 |
|---|---|---|---|
| `chat_message` | 产品聊天记录 | SSE 持久化层 | ✅ 保留 |
| `message_plan` | 任务计划 + PlanSolve checkpoint | `PlanSolveHandlerImpl.savePlanCheckpoint()` | ✅ 保留 |
| `product_file` | 产出物注册表（替换原 events artifact_produced） | `MemoryWriterImpl.captureArtifact()` | ✅ 新增/保留 |
| `message_session` | 会话上下文快照 | Handler 层 | ✅ 保留 |
| `fact_card` | v5 L1 记忆注入 | — | ❌ P4 停写停读 |
| `scene` | v5 L2 注入 | — | ❌ P4 停写停读 |
| `user_persona` | v5 L3 注入 | — | ❌ P4 停写停读 |
| `conversation_task_state` | v5 任务进度 | — | ❌ P2 停写停读 |
| `conversation_tool_summary` | v5 工具摘要 | — | ❌ P1 迁出 |
| `conversation_context_memory` | v5 L4 滑窗 | — | ❌ P6 退役 |

#### Java 包结构（com.jd.genie.agent.memory，已落地重构版）

> 2026-08-07 架构规范化重构后实际结构：impl 子包全部消除，接口 + 实现分离
> （StandardXxx / NoOpXxx 双实现，feature-flag 友好），dto / llm / read 独立成包。

```
com.jd.genie.agent.memory
│
├── offload/                              ← Context Offload 子系统（扁平，无 impl）
│   ├── CanvasBuilder.java                # L2 画布生成 + backfillNodeIds
│   ├── CanvasSessionState.java           # 画布状态 + lastJudgment（P5 checkpoint 恢复闸门）
│   ├── CompressionResult.java            # L3 压缩结果
│   ├── MmdInjector.java                  # Full inject + Incremental update + 插入点保护
│   ├── OffloadL3Compressor.java          # 三级压缩：mild / aggressive / emergency
│   ├── OffloadManager.java               # offload 三形态落盘编排
│   ├── OffloadStateManager.java          # 运行时状态 + state.json 持久化
│   ├── OffloadStorage.java               # readOffloadEntries / writeRefMd / writeMmd / writeState
│   ├── OffloadSummarizer.java            # L1 摘要（内务 LLM 调用）
│   ├── SessionRegistry.java              # LRU session 注册表（上限 20，v7 §5.5-9）
│   ├── SessionSerialExecutor.java        # per-session 串行写队列
│   └── TaskBoundaryJudge.java            # L1.5 门神：judgeAndTransition + isContinuation()
│
├── core/                                 ← Memory Core 子系统
│   ├── checkpoint/
│   │   └── CheckpointManager.java        # Split-State：runner_states + pipeline_states
│   ├── llm/
│   │   └── CorePrompts.java              # core-L1/L2/L3 Prompt 集中
│   ├── persona/
│   │   ├── CoreL3PersonaGenerator.java   # L3 画像生成：CleanContextRunner + 四层扫描
│   │   └── PersonaFileStore.java         # persona.md 读写 + .backup 备份
│   ├── recall/
│   │   └── AutoRecall.java               # FTS5 检索 + 5s 超时保护
│   ├── record/
│   │   ├── CoreL1Extractor.java          # core-L1 情境切分 + 三类记忆提取
│   │   ├── L0Recorder.java               # agent_end → conversations/JSONL + SQLite 双写
│   │   └── L1Deduper.java                # 去重：store/update/merge/skip
│   ├── scene/
│   │   ├── CoreL2SceneGenerator.java     # L2 场景提取：沙箱化 LLM agent 操作 scene_blocks/
│   │   └── SceneBlockStore.java          # scene_blocks/ 文件读写
│   ├── store/
│   │   └── SqliteMemoryStore.java        # FTS5 trigram；P5 串库修复：Map<workspaceId, Connection>
│   │                                     #   连接池 + WAL + busy_timeout + closeWorkspace
│   ├── CoreMemoryPipeline.java           # core 门面：stable/dynamic 块 + recordMessage（L0 双写）
│   └── PipelineManager.java              # L0→L1→L2→L3 异步调度器：warm-up + downward-only + GC
│
├── dto/                                  ← 跨层共享 DTO
│   ├── CanvasNode.java                   # L2 画布节点
│   ├── OffloadEntry.java                 # jsonl 行结构：timestamp, node_id, tool_call, summary, result_ref
│   ├── TaskJudgment.java                 # L1.5 五字段：taskCompleted, isLongTask, isContinuation...
│   └── ToolPair.java                     # 缓冲的工具调用+结果对
│
├── history/                              ← L4 历史（P6 退役；NoOp 已预埋）
│   ├── dto/                              # CompressedTurnResult / HistoryHydrationResult /
│   │                                     #   HistoryInjectionResult / TurnAppendCommand
│   ├── support/                          # ContextMemoryStatsRecalculator / ContextMemoryTextUtils
│   ├── StandardHistoryHydrator.java      # L4 hydrate 实现（P6 前默认）
│   ├── NoOpHistoryHydrator.java          # P6 预埋：新会话不再 hydrate L4
│   ├── HistoryMessageInjector.java       # aligned 下不注入 L4 summary 块
│   ├── HistoryTurnAppender.java / HistoryTurnWriter.java
│   ├── ContextMemoryRepository.java / HistoryCompressor.java
│   ├── LegacySessionHydrator.java / PreferenceExtractor.java
│   └── AsyncHistoryCompressionScheduler.java
│
├── injection/                            ← 上下文注入
│   ├── dto/InjectionResult.java          # persona / scene / task_state / recalled / session_context
│   ├── ContextInjector.java              # 注入编排器（P5：全 core 源，零读 MySQL）
│   ├── MemoryInjectionContext.java
│   ├── MemoryInjectionFormat.java        # 注入块格式工具
│   └── MemoryPromptPlaceholders.java     # {{user_persona}} / {{scene}} 等占位符
│
├── llm/                                  ← 内务 LLM 集中（P5 重构）
│   ├── executor/
│   │   ├── L15LlmExecutor.java           # L1.5 判定
│   │   ├── L2LlmExecutor.java            # L2 画布生成
│   │   ├── OffloadSummarizationLlmExecutor.java  # L1 摘要
│   │   └── SummaryResult.java
│   ├── prompt/
│   │   ├── L15Prompt.java                # L1.5 判定 System + User Prompt
│   │   ├── L2Prompt.java                 # L2 画布 System + User Prompt
│   │   └── OffloadSummarizationPrompts.java
│   ├── CleanContextRunner.java           # 五层隔离 LLM 执行环境
│   ├── MemoryLlmClient.java              # 内务 LLM 客户端
│   └── MemoryLlmTask.java
│
├── pipeline/                             ← MemoryPipeline 门面
│   ├── MemoryPipeline.java               # 门面接口：prompt() / history() / writer() / taskBoundary()
│   ├── MemoryPipelineFactory.java        # 按 session 创建 Pipeline 实例
│   └── TurnIndexResolver.java            # 具体类：Memory 或 core-L0 解析轮次（P5 换源，events 已移除）
│
├── read/                                 ← 注入读取抽象（P5 新增）
│   ├── PromptReader.java                 # 接口：注入块 → AgentContext 占位符
│   ├── PromptReaderImpl.java
│   └── NoOpPromptReader.java             # 记忆关闭时的 no-op 实现
│
├── support/
│   ├── MemorySystemStartupListener.java  # 启动初始化（e2b env 等）
│   └── MemoryTurnSupport.java            # 轮次工具名收集等
│
└── write/                                ← 记忆写入
    ├── MemoryWriter.java                 # 接口
    ├── MemoryWriterImpl.java             # P5：events 停写，agent_end → core-L0 双写
    ├── NoOpMemoryWriter.java             # 记忆关闭时的 no-op 实现
    ├── HistoryOnlyMemoryWriter.java      # 仅 L4 写（过渡）
    ├── ArtifactCapture.java              # 产物采集 DTO
    └── TurnFinishCommand.java            # 回合收尾命令
```

#### 现有包映射（P4 旧结构 → 2026-08-07 重构后）

| 旧结构（P4 前） | 重构后 | 说明 |
|---|---|---|
| `agent.memory.layer.l1.*` | `core.record.*` | FactExtractor → CoreL1Extractor，去重 → L1Deduper |
| `agent.memory.layer.l2.*` | `core.scene.*` + `offload.*` | SceneExtractor → CoreL2SceneGenerator + SceneBlockStore；TaskStateService → MmdInjector |
| `agent.memory.layer.l3.*` | `core.persona.*` | PersonaGenerator → CoreL3PersonaGenerator + PersonaFileStore |
| `agent.memory.infra.backend.*` | `offload.OffloadStorage` + `core.store.SqliteMemoryStore` | SandboxMemoryBackend → OffloadStorage；events 停写（P5） |
| `agent.memory.infra.offload.*` | `offload.*`（扁平） | TaskBoundaryJudge / CanvasSessionState / SessionRegistry 等，impl 消除 |
| `agent.memory.infra.OffloadManagerImpl` | `offload.OffloadManager` | 写路径重写为 jsonl+refs |
| `agent.memory.injection.impl.*` | `injection.*`（接口级） | ContextInjectorImpl → ContextInjector（P5 全 core 源） |
| `agent.memory.history.impl.*` | `history.*`（Standard/NoOp） | StandardHistoryHydrator + NoOpHistoryHydrator（P6 预埋） |
| `agent.memory.pipeline.impl.*` | `pipeline.*` | MemoryPipelineImpl → 接口 + TurnIndexResolver（P5 换源） |
| `agent.memory.write.impl.*` | `write.*` | MemoryWriterImpl（P5 events 停写）+ NoOpMemoryWriter + HistoryOnlyMemoryWriter |
| `agent.memory.core.llm.*`（分散） | `llm.*`（executor/ + prompt/ 集中） | 内务 LLM 统一收口 |
| —（无） | `read.*`（PromptReader） | P5 新增：注入读取抽象 |
| `agent.compression.*` | **停用** | ContextCompressionService + ObservationMaskingService → P3 停用 |
| `agent.agent.BaseAgent.compressMemoryIfNeeded` | **停用** | P3 起 tencent_aligned 时跳过 |

### 9.2 关键类处置

| 现有类 | 处置 | Phase |
|---|---|---|
| MemoryPipeline / ContextInjector | 保留（换内容源） | P4 起读 SQLite+文件 |
| OffloadManagerImpl | 重写 → 沙箱 jsonl+refs | P1 |
| ToolSummaryServiceImpl | 镜像可选；非注入源 | P1 |
| ContextCompressionService / ObservationMaskingService | **停用** | P3 |
| MermaidCanvasRendererImpl | **弃用**（确定性渲染） | P2 |
| TaskStateServiceImpl | **弃用** → MmdInjector | P2 停写 task_state |
| FactExtractor / SceneExtractor / PersonaGenerator | **改写** → 文件+SQLite | P4 停写 MySQL |
| HistoryHydratorImpl / ContextMemoryRepositoryImpl | **P6 退役** | P6 |
| CheckpointManager / L0JsonlWriter | **新增** | P4 |
| MemoryReclaimer / MemoryCleaner | **新增** | P5 |

### 9.3 风险矩阵

| 风险 | 影响 | 缓解 |
|---|---|---|
| 双压缩链路未完全关停 | 高 | P3 关 ContextCompression；P5 关 L4 注入 |
| L4 过早退役 | 高 | P6 门禁：offload-L3 + recall 验收 + 2 周全量 aligned |
| SQLite FTS 排序偏离 | 中 | 检索对拍测试（附录 F oracle） |
| L2 LLM 不稳定 wait 堆积 | 中 | 120s 重试+众数兜底；监控 wait 条目数 |
| Prompt 字节漂移 | 高 | 单测 diff 与源码对比 |
| MySQL 停写与注入不同步 | 高 | §5 总表+flag 分支+Code Review |
| fact 迁移丢数据 | 高 | P4 前批处理+只读保留 30d；回滚仍可读 MySQL |

### 9.4 测试策略

| 类型 | 范围 | 方法 |
|---|---|---|
| 单元测试 | TokenCounter, MmdPatcher, buildFtsQuery | JUnit |
| 集成测试 | L1 三写、L1.5 转移、L3 三级触发、recall 注入 | 内存沙箱+fixture |
| 对拍测试 | L3 决策、FTS top5 | TS 版作 oracle（CI 可选） |
| E2E | 618 30 轮、切任务回来、第二 session 召回 | 体验验收场景 §3.7 |
| 并发测试 | PlanSolve 多 slave 同 session | jsonl 行序+node 不丢 |
| MySQL 退出 | 各 Phase 停写断言 | §5 门禁 |

**关键场景**：isLongTask=false 全程无 mmd；aggressive 后历史 mmd 补偿仍可见 taskGoal；recall 5s 超时不阻塞 think。

### 9.5 监控指标

| 指标 | 告警 |
|---|---|
| `memory_ref_write_success_rate` | <99% 持续 5min |
| `memory_dangling_pointer_count` | **>0 即 P2** |
| `compress_level_distribution` | emergency 占比突增 |
| `canvas_inject_tokens` / `node_count` | 超 mmd 预算 80% |
| `offload_l1_degraded_count` | 突增排查 LLM |
| `recall_timeout_count` | >10/min |
| `l2_wait_entry_age_seconds` p95 | >300s |

结构化日志：sessionKey, phase (L1/L15/L2/L3/recall), duration_ms, reason；**不**记录 tool 原文全文。

### 9.6 回滚

- Feature flag：`agent.memory.tencent_aligned`，按 userId 灰度 5%→100%
- 触发：dangling_pointer>0 持续 / 完成率降>10% / recall p95>3s / jsonl 写失败>1%
- 步骤：设 `tencent_aligned=false` → 恢复旧开关 → 验证 MySQL 六表读路径仍可用
- **不删 `.memory/` 数据**；回滚后旧链路不读新目录

### 9.7 成功指标

| 指标 | 目标 |
|---|---|
| 长会话 token（30 轮工具密集） | 降 ≥25% |
| 618 主图 5 场景 | 5/5 通过 |
| dangling_pointer_count | **0** |
| 记忆域 MySQL 依赖（P6） | **0**（六表零读） |
| Prompt diff vs 腾讯源码 | 0 |
| cross-session 规范召回 | 不重问品牌色/尺寸 |

---

## 10. P7：混合检索增强（FTS5 + DashScope + Qdrant + RRF）

> **定位**：P6 之后的质量增强。不改变现有记忆写入/注入架构，仅升级检索链路。
> **原则**：FTS5 关键词检索（已有，不动）为基，向量语义检索为增益，RRF 融合。向量存储不引入新 Java 依赖——复用已有的 Python 辅助服务。

### 10.1 为什么 P7

P4-P6 的检索链路是纯 FTS5 BM25 关键词匹配。trigram 对中文精确词匹配友好，但语义盲区随着记忆积累会越来越影响 recall 质量——"促销图"命中不了"主图"，"banner" 命中不了"横幅"。P7 打通语义腿，让质量达到腾讯同级。

### 10.2 架构

检索链路总览（与腾讯官方混合检索链路对称，7 环节全覆盖）：

```mermaid
flowchart TB
  subgraph 召回层
    Q["搜索 query"] --> O["over-retrieve ×3"]
    O --> F["FTS5 BM25 · trigram"]
    O --> V["Qdrant cosine · HNSW 1536维"]
  end
  subgraph 融合层
    F --> R["RRF 融合 k=60"]
    V --> R
  end
  subgraph 后处理层
    R --> FIL["过滤 · 去重/权限"]
    FIL --> TR["截断 · applyBudget"]
  end
```

```
写入（Java → Python）:
  L1Deduper store → HTTP POST /vectors/add { recordId, content }
    → Python: DashScope embed → Qdrant upsert(recordId, vector, payload{type, scene_name})

检索（Java ← Python + SQLite）:
  AutoRecall.searchMemories(query):
    ┌─ CompletableFuture FTS5 → SQLite l1_fts MATCH → top(limit*3)  ← 已有不动
    └─ CompletableFuture 向量 → HTTP GET /vectors/search?q=xxx → Qdrant cosine → top(limit*3)
                    ↓
              RRF 融合 (k=60)
              score = 1/(60+rankFTS+1) + 1/(60+rankVec+1)
                    ↓
              top(limit) → applyBudget
```

### 10.3 Python 侧改动

已有辅助服务加三个端点和 Qdrant 依赖：

```
POST /vectors/add      { recordId, content, type, scene_name }
GET  /vectors/search   ?q=xxx&limit=15 → [{recordId, score}, ...]
POST /vectors/delete   { recordId }
```

`search`：query → DashScope `text-embedding-v2` → 1536 维 → Qdrant `collection.search(query_vector, limit, query_filter)`。Qdrant 的 payload 过滤让 `memory_search` 工具的 type/scene 筛选直接在向量侧完成，不需要 Java 侧后过滤。

### 10.4 Java 侧改动

| 文件 | 改动 |
|---|---|
| `VectorSearchClient.java` | **新增** — HTTP 调 Python `/vectors/add|search|delete` |
| `AutoRecall.java` | `doRecall` → FTS5 + VectorSearchClient 双路并发 → RRF 融合 |
| `L1Deduper.java` | store/update/merge/delete → `async VectorSearchClient.add/delete` |
| `SqliteMemoryStore.java` | **不改** — FTS5 保留 |
| `MemorySearchTool.java`（P5 新增） | 双路检索 + type/scene 过滤由 Qdrant payload 完成 |

### 10.5 为什么 Qdrant 而不是 JVM 内存向量

| | JVM 内存 | Python Qdrant |
|---|---|---|
| 持久化 | 重启重建 | RocksDB 自动 |
| 单条更新 | 按索引覆盖 | 单条 upsert |
| payload 过滤 | 自己写 | `qdrant_client.search(query_filter=models.Filter(...))` 一行 |
| 运维 | 零 | 已有 Python 服务多一个 Docker 容器 |
| 性能 | <50ms | <10ms + 网络 RT |
| Java 侧侵入度 | 改 SqliteMemoryStore | 不改 SqliteMemoryStore |

P5 新增的 `memory_search` 和 `conversation_search` 两个工具如果有 type/scene 过滤需求，Qdrant 一行 payload filter 解决，而 JVM 内存方案需要自己做倒排索引。

### 10.6 验收

```
□ FTS5-only 的 recall top5 vs FTS5+RRF 的 recall top5 对拍：MRR 提升 ≥ 20%
□ "上次那个橙色的方案" → recall 含 "618 方案 v3 橙色定稿"（语义匹配验证）
□ "促销图" → recall 含 "618 主图方案"（同义匹配验证）
□ 向量路超时/失败 → FTS5 降级可用（不影响现有检索）
□ Qdrant 重启后数据完整（RocksDB 持久化验证）
```

### 10.7 左腿细则：FTS5 关键词检索怎么做

**10.7.1 分词器**：FTS5 默认 `unicode61` 对中文按连续汉字整串切分，无法子串匹配（"促销图"与"促销"互相不命中）；`trigram` 按 3 字符窗口切分，中文子串匹配友好，代价是索引体积 ×3~5、写入稍慢——几千条记忆完全可接受。P4 已选 trigram，保持不动。**不上 jieba 自定义分词**：trigram 已覆盖中文子串匹配，自定义 tokenizer 引入构建与词典维护成本，收益边际。

**10.7.2 索引表结构**（l1_fts 虚拟表 + trigger 同步主表）：

```sql
CREATE VIRTUAL TABLE IF NOT EXISTS l1_fts USING fts5(
  content, type, scene_name,          -- type/scene_name 可过滤列
  tokenize = 'trigram'
);
CREATE TRIGGER IF NOT EXISTS l1_fts_ai AFTER INSERT ON l1_records BEGIN
  INSERT INTO l1_fts(rowid, content, type, scene_name)
  VALUES (new.id, new.content, new.type, new.scene_name);
END;
-- UPDATE / DELETE 同理（l1_fts_au / l1_fts_ad）
```

- type/scene_name 作为可过滤列直接进 FTS，`memory_search` 的 type/scene 筛选在 SQL 内完成，不查回主表
- trigger 保证主表事务提交即同步索引，无"主表有、索引无"缝隙

**10.7.3 查询构造**（MATCH 语法，非 LIKE）：

```sql
SELECT rowid, bm25(l1_fts) AS score
FROM l1_fts
WHERE l1_fts MATCH '"618 方案" AND (橙色 OR 红色)'
  AND type = 'episodic'
ORDER BY score LIMIT 15;              -- limit × 3
```

- **查询归一化前置**：全角→半角、大写→小写、连续空白折叠（trigram 索引按原样建，不归一化则全角字符不命中）
- **同义 OR 扩展**：FTS5 无同义词机制，内存同义词表（`主图→banner,主视觉`）命中即拼 OR 子句；P7.5 升级为 LLM 改写
- **空结果兜底**：MATCH 命中 0 条 → 回退最近 N 条（时间倒序），绝不返回空上下文

**10.7.4 BM25 参数**：默认 k1=1.2、b=0.75。记忆条目是短文本（<200 字），长度差异小 → b≈0.5 削弱长度惩罚。验收时按 MRR 微调。

**10.7.5 已知盲区**（右腿存在的理由）：同义不同词（主图 vs banner）、口语化（"上次那个橙色的方案"只能命中"橙色"）、概念泛化（"营销类"≈"促销+推广+广告"）。FTS5 结构上无法解决，必须靠语义腿补齐。

### 10.8 右腿细则：向量检索怎么做

**10.8.1 Embedding 模型选型**：**向量模型换型 = 全量重嵌**（新旧向量不在同一空间，无法比较），选型要一次到位。V1 用 DashScope `text-embedding-v2`（1536 维、中文生态强、云 API 零运维、成本可忽略——千条记忆约 10 万 token）；v3/v4 更便宜且支持稀疏向量输出（P7.7 伏笔）；开源 bge-m3 需自建模型服务（+运维）。

**10.8.2 向量化内容**：L1 记忆 `content` 字段（蒸馏金字塔后的摘要，几百字内，语义密度最高），不向量化对话原文。type/scene_name 放 payload 做过滤，不拼进向量文本；**type 前缀拼接（`"episodic: 用户偏好橙色主题"`）可 A/B 验证**——类型本身携带语义，倾向拼，成本为零。

**10.8.3 Qdrant collection 设计**：

```
collection:  l1_memories
vector:      1536 维 · distance=Cosine
HNSW:        m=16 · ef_construct=128 · ef_search=128（查询质量旋钮，可动态调大）
payload:     { recordId, type, scene_name, user_id, updated_at }
payload 索引: type / scene_name / user_id → keyword（过滤加速）
多租户:      单 collection + user_id payload filter（当前单用户场景足够）
```

**10.8.4 写入一致性（顺序铁律）**：**SQLite 先提交成功 → 再异步 POST /vectors/add**。SQLite 是真相源，向量是增强索引，允许短暂滞后，绝不允许反过来。失败三级兜底：退避重试（2~3 次）→ 日志 + 后台补偿任务（定时扫 l1_records 对账 Qdrant count，缺的 recordId 补 upsert）→ 检索时向量路超时降级 FTS5。update/merge/delete 级联；Qdrant upsert 幂等（同 recordId 覆盖），重试天然安全。

**10.8.5 检索参数**：query → embed（同一模型）→ `search(query_vector, limit=limit×3, filter={type,scene_name,user_id}, score_threshold=0.4)`。score_threshold 是质量闸门——余弦 <0.4 的命中对注入是噪声，宁可不要；阈值用验收样例标定。HTTP p99 目标 <500ms，AutoRecall 5s 超时内双路并发，异常 → 纯 FTS5 降级。

**10.8.6 已知盲区**：短查询（1~2 字）embedding 效果差（此时关键词路更强）；概念漂移（用户术语随时间变，旧向量锚定旧语义）；不可解释（命中说不出"为什么"，调试难）。**两腿互补不替代**。

### 10.9 RRF 融合细则

- **为什么不是分数加权**：BM25 分数无界（几到几十）、余弦在 [-1,1]，两路分布不可比；直接加权需归一化，而归一化扭曲分布形状。**RRF 只取排名，天然同尺度**。
- **公式**：`score(d) = Σ 1/(k + rank_i(d))`，k=60 标准值。k 大→平滑趋向等权，k 小→前排条目权重更大。两路各取 top(limit×3) 时 60 合适。
- **双路命中自然加分**（两个 1/61 相加）= RRF 隐式的交叉验证——两路独立认为相关，可信度更高。
- **一路失败/超时**：另一路结果原样输出，RRF 退化为单路排序，现有 FTS5 检索完全不受影响。
- **并发**：`CompletableFuture.allOf` + 5s 超时保护（AutoRecall 已有）。

**10.9.1 环节完备性对照（对拍腾讯官方检索链路）**

腾讯官方链路：`query → over-retrieve(×3) → [FTS5 BM25 稀疏检索 | Vector cosine 稠密检索] → RRF(k=60) → 过滤(去重/权限) → 截断(条目+字符+超时 budget)`。逐环节对照：

| 环节 | 腾讯官方 | 我们 P7 | 结论 |
|---|---|---|---|
| over-retrieve | limit×3 | top(limit×3) | ✅ 一致 |
| 稀疏检索 | FTS5 BM25（"稀疏"术语） | FTS5 BM25 trigram | ✅ 一致 |
| 稠密检索 | Vector cosine | Qdrant cosine | ✅ 一致 |
| RRF | k=60 | k=60 | ✅ 参数完全一致 |
| 过滤（去重/权限） | 显式环节 | RRF 按 recordId 天然去重；权限 = 存储级隔离 + Qdrant payload user_id 防御过滤 | ⚠️ 显式化见下 |
| 截断 | 条目+字符+超时 三重 budget | applyBudget（条目+字符）+ AutoRecall 5s 超时 | ✅ 三重 budget 文档化 |

三点对齐结论：

1. **术语对齐**：FTS5 BM25 本质是稀疏表示，腾讯官方归类为"稀疏检索"。该术语与 P7.7 稀疏向量（SPLADE 族）同属一族，将来稀疏腿从 FTS5 平滑演进到稀疏向量，不改变链路结构。
2. **权限过滤显式化**：单用户场景靠两层实现——**存储级隔离**（每 agent 一份 memory.db，FTS5 路天然只有本人数据）+ **Qdrant payload `user_id` 防御性过滤**（检索时下推）。将来多租户扩展时，此处是第一个要升级的点（FTS5 需加 user_id 过滤列或按租户分库）。
3. **截断 = 三重 budget**：条目数（applyBudget 上限）+ 字符数（budget 预算）+ 超时（AutoRecall 5s，向量路超时降级 FTS5）。三者在 AutoRecall 出口统一收敛。

### 10.10 扩展路径（纳入考虑范围）

| 阶段 | 内容 | 解决什么 | 成本 |
|---|---|---|---|
| **P7.5** | 查询改写：检索前 LLM 把 query 扩成同义词集（"促销图"→"促销图 OR 主图 OR banner"） | FTS5 最大短板：同义/口语化 | 一次 LLM 小调用，可缓存 |
| **P7.6** | 重排器：RRF 融合 top20 → cross-encoder（bge-reranker）精排 → top5 | 把"两路都沾边但不靠前"的干扰项压下去 | 一个 rerank 模型服务 |
| **P7.7** | 稀疏向量：Qdrant 原生 sparse vectors + DashScope v3 稀疏输出 | **单引擎化**：dense+sparse 在 Qdrant 内 hybrid，Java 只剩一条 HTTP 链路，FTS5 退化为兜底 | 模型升级 + 全量重嵌 |

P7.7 是远期最优雅的终态，前提是 DashScope v3 稀疏向量质量达标；V1 先用双引擎（FTS5 + 稠密向量）验证效果，P7.7 作为远期评估项，**不阻塞 V1**。

**验证基线**（写进验收）：FTS5-only vs FTS5+RRF 的 recall@5 MRR 提升 ≥20%（腾讯实测 33%→50%，20% 是保守线）；"上次那个橙色的方案"→ recall 含"618 方案 v3 橙色定稿"。

---

## 11. 远期扩展：Skill 资产系统（v7 完成后）

> Chat Memory 稳定运行后，最自然的下一步是把 episodic 记忆 + MMD 画布**提炼为可复用的工作流模板**。

### 10.1 核心流程

```
已完成任务（MMD 全部 done）
  → L4 Skill Extractor（新增一个 CleanContextRunner 调用的 LLM Prompt）
    → 读取 MMD 画布 + 所有 node_id 匹配的 offload entry
    → LLM 提炼标准工作流
    → 输出 → .memory/skills/{skillName}/SKILL.md
```

### 10.2 SKILL.md 格式

```markdown
---
name: tmall-main-image
description: 天猫电商主图设计标准流程。触发条件：用户提到"主图""天猫""商品图"
version: 1.0.0
---

## 标准工作流
1. 竞品调研
   - 搜索同类目竞品主图，提取风格/配色/构图趋势
   - 输出：竞品分析简报（≤200 字）
2. 方案生成
   - 参考品牌规范（颜色：#FF6600，Logo：右下角）
   - 生成 A/B 两个方案，尺寸 800×800
3. 对比审批
   - 将 A/B 方案并排展示给用户，标注差异点
4. 定稿输出

## 参考资产
- 品牌规范：scene_blocks/品牌视觉规范.md
- 历史案例：product_file/list?skill=tmall-main-image
```

### 10.3 四个组件

| 组件 | 职责 | 实现 |
|---|---|---|
| Skill Extractor | L4 LLM 调用：输入 MMD + offload entries → 输出 SKILL.md | CleanContextRunner + 新增 Prompt（参考腾讯 `offload/index.ts:797-839`） |
| Skill Store | 文件系统存储：`.memory/skills/{skillName}/SKILL.md` | `OffloadStorage` 模式复用 |
| Skill Versioning | 同名 Skill 再次生成时，保留前一版本 `SKILL-v{n}.md` | 文件重命名策略 |
| Skill Retrieval | Agent 新任务时自动匹配已有 Skill，注入到 system prompt | 关键词匹配 + 语义搜索（复用 memory.db FTS5） |

### 10.4 与 Chat Memory 的关系

Skill 的原材料是 Chat Memory 的产出——没有 episodic 记忆积累和 MMD 画布，Skill 提取器没有输入。P4 完成后，`scene_blocks/` 里累积了足够多的"用户完整执行过某个任务的证据"，Skill 提炼才有效。

---

## 12. 远期扩展：前端记忆看板（P4 完成后）

> P4 完成后 persona.md、scene_blocks/、memory.db 的结构定型，可开始设计看板原型。

### 11.1 五个视图

| 视图 | 数据源 | 展示内容 |
|---|---|---|
| 🧠 用户画像 | `persona.md` | Archetype、偏好列表、交互协议、画像演变时间线 |
| 📂 场景叙事 | `scene_blocks/*.md` + `scene_index.json` | 场景列表（按 heat 排序）、Core Narrative、场景关系图 |
| 🔍 记忆搜索 | `memory.db` `l1_records` 表 | 按类型/时间筛选、手动编辑/删除单条记忆 |
| ⚡ Skill 清单 | `.memory/skills/` | 已提炼 Skill 列表（版本、触发条件）、使用统计、手动管理 |
| 📊 记忆健康度 | `checkpoint.json` + 计数器 | 总记忆数、冲突记忆数（dedup merge/update 频率）、Recall 命中率 |

### 11.2 技术实现

全部数据源都是文件 + SQLite + MySQL——不需要新的基础设施。后端提供 REST API 读这些数据源，前端 Next.js 渲染。

---

## 13. 向量存储方案评估（已被 P7 覆盖，本节保留作为方案对比参考）

> Java 生态现实：sqlite-vec 无 Java 绑定。P4 采用 **FTS5 BM25 + 内存余弦（自算）+ DashScope embedding**。以下评估托管向量库的远期替代路径。

### 12.1 方案对比

| 方案 | 维度 | 检索 | 嵌入生成 | Java 可用性 | 适用场景 |
|---|---|---|---|---|---|
| **FTS5 + 内存余弦**（P4 采用） | 1536（DashScope v2） | sqlite-jdbc FTS5 + Java cosine 自算 | DashScope API | ✅ 即用 | 单用户几千条，性能足够 |
| **阿里云 DashScope** | 1024/1536/2048 | —（只做嵌入生成，检索同上） | API 调用 | ✅ 已有 SDK | 嵌入生成零额外集成 |
| **阿里云 OpenSearch 向量版** | 取决于模型 | 托管 ANN + 混合搜索 | API 或自带 | ✅ HTTP API | 需混合搜索（BM25+向量）时 |
| **火山引擎 VikingDB** | 取决于模型 | 托管 ANN + 标量过滤 | API 调用 | ✅ HTTP API | 字节生态 |
| **腾讯云 VectorDB** | 取决于模型 | 托管 hybrid search | 服务端 embedding | ✅ HTTP API | 与腾讯体系配套 |

### 12.2 Java 落地路线

```
P4 阶段（当前）
  → sqlite-jdbc FTS5 BM25 + 内存 float[] cosine（自算）
  → 嵌入生成：阿里云 DashScope text-embedding-v2
  → 理由：零新依赖、Crispix 已有 DashScope SDK、10000 条内 < 50ms

  ⚠ 跳过 sqlite-vec：sqlite-vec 是 C 扩展，Java 生态无绑定。
     FTS5 BM25 由 sqlite-jdbc 原生支持——这是 Java 侧唯一可用的 SQLite 全文检索。

远期（如果需要更高精度的语义搜索）
  → 替换检索后端：阿里云 OpenSearch 向量版 或 Tencent VectorDB
  → FTS5 BM25 保留（稀疏检索仍然在 SQLite 内完成）
  → 理由：真正需要托管 ANN 时再引入，不在 MVP 阶段过度设计
```

### 12.3 为什么 P4 不需要托管向量库

1. **数据量**：单个用户半年累积 L1 记忆不过几千条。内存 cosine 暴力计算在 10000 条以内是毫秒级的——ANN 近似检索反而引入精度损失。

2. **复杂度**：托管向量库 = 新网络调用 + 新认证配置 + 新延迟来源。AutoRecall 有 5 秒超时保护——向量服务 p99 > 500ms 时反而拖慢召回。

3. **腾讯 Node.js 版用 sqlite-vec 是因为它刚好有 better-sqlite3 绑定**——不是因为它需要。Java 侧没有等价物，但不影响核心语义——FTS5 + 内存余弦在功能上完全等效。

---

## 附录

### A. 数据契约（速查）

**A.1 OffloadEntry**（磁盘 snake_case）

| 字段 | 类型 | 说明 |
|---|---|---|
| timestamp | string | ISO 8601 +08:00 |
| node_id | string? | null / wait / 002-N3 |
| tool_call | string | L1 生成的一句话描述 |
| summary | string | ≤200 字 |
| result_ref | string | refs/ 相对路径 |
| tool_call_id | string | 唯一标识 |
| score | int? | 0–10 |
| offloaded | any? | true / "deleted"（运行时写回） |

**A.2 TaskJudgment**（L1.5 五字段）

| 字段 | 说明 |
|---|---|
| taskCompleted | 当前任务是否结束 |
| isLongTask | **闸门**：false 不建画布 |
| isContinuation | 延续历史任务 |
| continuationMmdFile | 文件名，无路径 |
| newTaskLabel | kebab-case，≤30 字 |

**A.3 PluginState**（`state.json`）

持久化：`activeMmdFile`, `activeMmdId`, `mmdCounter`, `lastSessionKey`, `lastOffloadedToolCallId`, `lastL2TriggerTime`, `estimatedSystemOverhead`。

不持久化：`l15Boundaries`、confirmed/deleted 集合（切会话重建）。

**A.4 SQLite 核心表**

- `l1_records`：record_id, content, type(persona|episodic|instruction), priority, scene_name, timestamps
- `l0_conversations`：record_id, session_key, role, message_text, recorded_at
- `l1_fts` / `l0_fts`：FTS5 + UNINDEXED 原文列
- `l1_vec` / `l0_vec`：仅 embedding.dimensions>0 时创建

完整 DDL 照抄 `src/core/store/sqlite.ts`。

### B. 关键常量（对照腾讯 `config.ts`）

**offload-L1**：L1_BATCH_SIZE=5, forceTriggerThreshold=4, MAX_L1_CHUNK_RETRIES=3, PARAMS_MAX_LEN=500, RESULT_MAX_LEN=2000

**L1.5**：L15_RETRY_DELAY_MS=3000

**offload-L2**：L2_BATCH_SIZE=30, l2NullThreshold=4, l2TimeoutSeconds=300, l2WaitRetrySeconds=120

**offload-L3**：mildOffloadRatio=0.5, aggressiveCompressRatio=0.85, emergencyCompressRatio=0.95, emergencyTargetRatio=0.6, MILD_CASCADE_SCORE 7→1, EMERGENCY_TRUNCATE_MAX_CHARS=2000, mmdMaxTokenRatio=0.2, defaultContextWindow=200000

**core**：everyNConversations=5, l1IdleTimeoutSeconds=600, l2Min/MaxIntervalSeconds=900/3600, persona.triggerEveryN=50, recall.timeoutMs=5000, RRF_K=60

### C. Prompt 与注入模板索引

> **Prompt 全文不在此文档中**。以下为源码索引。每个 Prompt 的**字节级完整中文版 + User Prompt 拼装逻辑**见配套实现细节手册 `Crispix-Memory-Implementation-Cookbook.md` 的对应章节。

| Prompt | 源码路径 | Cookbook 章节 | Java 常量类 |
|---|---|---|---|
| L1_SYSTEM | `src/offload/local-llm/prompts/l1-prompt.ts` L9-29 | §P1-A | `OffloadPrompts.java` |
| L15_SYSTEM | `src/offload/local-llm/prompts/l15-prompt.ts` L9-27 | §P2-A | `OffloadPrompts.java` |
| L2_SYSTEM | `src/offload/local-llm/prompts/l2-prompt.ts` L9-54 | §P2-B | `OffloadPrompts.java` |
| core-L1 抽取 | `src/core/prompts/l1-extraction.ts` L16-102 | §P4-A | `CorePrompts.java` |
| core-L2 场景 | `src/core/prompts/scene-extraction.ts` L45-258 | §P4-B | `CorePrompts.java` |
| core-L3 画像 | `src/core/prompts/persona-generation.ts` | §P4-C | `CorePrompts.java` |
| core-L1 去重 | `src/core/prompts/l1-dedup.ts` | §P4-A | `CorePrompts.java` |

**注入模板**（源码路径；完整文本见 Cookbook 对应章）：

| 模板 | 源码路径 | Cookbook 章节 |
|---|---|---|
| `<current_task_context>` | `src/offload/mmd-injector.ts` L349-360 | §P2-D |
| `<user-persona>` / `<scene-navigation>` / `<relevant-memories>` | `src/core/hooks/auto-recall.ts` | §P4-E |
| `<memory-tools-guide>` | `auto-recall.ts` L35-48 | §P4-E |

### D. 配置 YAML（关键项）

```yaml
agent.memory:
  tencent_aligned: true
  offload:
    data_dir: ".memory/context-offload"
    temperature: 0.2
    force_trigger_threshold: 4
    default_context_window: 200000
    l2_null_threshold: 4
    l2_timeout_seconds: 300
    mild_offload_ratio: 0.5
    aggressive_compress_ratio: 0.85
    emergency_compress_ratio: 0.95
    mmd_max_token_ratio: 0.2
  core:
    data_dir: ".memory/memory-core"
    store_backend: sqlite
    pipeline:
      every_n_conversations: 5
      l1_idle_timeout_seconds: 600
      l2_min_interval_seconds: 900
      l2_max_interval_seconds: 3600
    recall:
      strategy: hybrid
      max_results: 5
      score_threshold: 0.3
      timeout_ms: 5000
    embedding:
      provider: none
# 基线关闭：context.compression_enabled, observation_mask
```

### E. 源码文件索引（腾讯参考）

| 模块 | 关键文件 |
|---|---|
| offload 存储 | `src/offload/storage.ts` |
| offload 编排 | `src/offload/index.ts` |
| hooks | `src/offload/hooks/*` · `before-agent-start.ts` |
| L2 | `src/offload/pipelines/l2-mermaid.ts` |
| MMD 注入 | `src/offload/mmd-injector.ts` |
| prompts | `src/offload/local-llm/prompts/*` |
| core 存储 | `src/core/store/sqlite.ts` |
| 抽取/场景/画像 | `src/core/prompts/*` · `src/core/scene/*` · `src/core/persona/*` |
| 召回/采集 | `src/core/hooks/auto-recall.ts` · `auto-capture.ts` |
| 调度 | `src/utils/pipeline-manager.ts` |
| 配置 | `src/config.ts` |

### F. 对齐验收检查表

1. offload + core 关键 Prompt / 注入模板与源码 diff 为空
2. PLUGIN_DEFAULTS + 运行时常量单测逐项相等
3. offload.jsonl snake_case 被腾讯解析代码校验
4. L3 压缩 20 组序列 Java vs TS oracle 对拍
5. FTS 检索 top5 对拍
6. `tencent_aligned=false` 回退可用
7. P4：core-L0 JSONL 与 SQLite 行数一致
8. P5+：aligned 路径 ContextInjector **无**记忆 MySQL Repository 调用
9. P5：SessionRegistry LRU + internal session 跳过
10. P6：新 conversation **无**六表 INSERT；618 30 轮 **零** L4 summary

---

> **文档版本**：v7-refined r2 · 基于 v7-archive 瘦身重构 · §0 新增「问题·目标·效果·L编号消歧·events.jsonl定位」（依据：腾讯官方文章 2668918/2673955、misaka 深度解析、Crispix 源码核实）· §1–§9 + 附录保留全部架构图/机制说明/数据契约/Prompt 索引。

