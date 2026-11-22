# Crispix-Agent 记忆架构实施方案（v7）

> 借鉴 [TencentDB Agent Memory](https://github.com/TencentCloud/tencentdb-agent-memory) 的分层记忆与 Context Offload 设计，
> 结合 Crispix 现有 **AGS 文件系统（本地/线上双模式）+ MySQL + Redis + MemoryPipeline** 基础设施，**分阶段可落地**演进。
>
> **v7 相对 v5 的增量**：吸收腾讯已验证机制（三形态卸载 refs/jsonl/mmd、LLM 增量画布、offload-L3 三级压缩、core 三类记忆 + FTS 召回）。
> **本版定位修正**：不是「让 Crispix 适配腾讯源码」，而是「**在现有 Java 代码上增量改造，关键行为可对齐腾讯验收**」。
> **记忆域存储决策（§1.4）**：终态 **全面对标腾讯**——记忆 oracle = **AGS + memory.db + conversations JSONL**；MySQL 记忆表 **停写停注入**。
>
> **前置**：[v5 工程骨架](../final%20context%20memory/memory-architecture-implementation-v5.md) · [现状快照](./memory-system-overview.md)

| 字段 | 值 |
|---|---|
| 文档类型 | **工程实施方案** |
| 宿主 | Crispix-Agent（Java / Spring Boot） |
| 腾讯参考 | `D:\code\TencentDB-Agent-Memory`（行为 oracle） |
| 状态 | Draft |
| 最后更新 | 2026-08-02（腾讯对齐修订：L0 双写、§2.4 命名、§7.4.11–13、附录 I） |

---

## 0. 终态架构与分阶段演进（读本文先看）

> **本节回答四件事**：① **腾讯记忆机制**长什么样；② 与 Crispix **今天 / 终态**差在哪；③ 全部改完后长什么样；④ 每个 Phase 改完多了什么。
> 文件级改动清单仍见 **§6**；机制 WHY 见 **§8**。

### 0.0 腾讯 Agent Memory vs Crispix（架构对照）

> **定位**：腾讯源码（`TencentDB-Agent-Memory`）是 **行为 oracle**，不是移植目标。Crispix 终态（P6+）在 **会话内 offload + 跨会话 core** 上与腾讯同构；差异主要在 **宿主栈**（Java/Spring、**文件系统 local/sandbox 双模式**）与 **过渡遗留**（L4、PlanSolve 并发）。

#### 0.0.1 腾讯记忆机制总架构（参考 oracle）

腾讯把记忆拆成 **Context Offload（会话内）** 与 **Memory Core（跨会话）** 两条链路，在 **注入侧** 汇入 LLM 窗口——**没有**独立的 MySQL 滑动窗口层：

```mermaid
flowchart TB
  subgraph TX_HOOK["OpenClaw Hooks · 调度时机"]
    H1["before_prompt_build"]
    H2["after_tool_call"]
    H3["agent_end"]
  end

  subgraph TX_OFF["Context Offload · session 级"]
    direction TB
    T1["L1 三形态<br/>refs + jsonl + mmd 节点"]
    T15["L1.5 TaskBoundary<br/>isLongTask 门神"]
    T2["L2 CanvasBuilder<br/>LLM patch mmd"]
    T3["L3 Compressor<br/>50/85/95% 压 messages[]"]
    T4["四层找回<br/>metadata→mmd→jsonl→refs"]
    T1 --> T15 --> T2 --> T3 --> T4
  end

  subgraph TX_DISK_OFF[".memory/context-offload/{agent}/"]
    TJ["offload-*.jsonl"]
    TR["refs/*.md"]
    TM["mmds/*.mmd"]
    TS["state.json"]
  end

  subgraph TX_CORE["Memory Core · userId 级"]
    direction TB
    C0["L0 原文采集"]
    C1["L1 episodic 抽取"]
    C2["L2 场景块 scene_blocks"]
    C3["L3 persona.md"]
    CR["AutoRecall FTS5 BM25"]
    C0 --> C1 --> C2 --> C3 --> CR
  end

  subgraph TX_DISK_CORE[".memory/memory-tdai/"]
    TD["memory.db SQLite+FTS5"]
    TL0["conversations/YYYY-MM-DD.jsonl"]
    TP["persona.md"]
    TSC["scene_blocks/"]
    TCK[".metadata/checkpoint.json"]
  end

  subgraph TX_WIN["LLM 上下文窗口"]
    SYS["stable：persona + scene + tools-guide"]
    FOC["Focus：current_task_context mmd"]
    DYN["dynamic：relevant-memories"]
    MSG["runtime messages（L3 控长）"]
  end

  H2 --> T1
  T1 --> TX_DISK_OFF
  T2 --> TM
  H1 --> T4
  T4 --> FOC
  H3 --> C0
  C0 --> TL0
  C0 --> TD
  C3 --> TP
  C2 --> TSC
  CR --> DYN
  TP --> SYS
  TSC --> SYS
  T3 --> MSG

  classDef off fill:#fffbeb,stroke:#f59e0b
  classDef core fill:#ecfdf5,stroke:#10b981
  classDef win fill:#eff6ff,stroke:#3b82f6
  class TX_OFF,T1,T15,T2,T3,T4,TJ,TR,TM,TS off
  class TX_CORE,C0,C1,C2,C3,CR,TD,TP,TSC core
  class TX_WIN,SYS,FOC,DYN,MSG win
```

**腾讯关键约束**（Crispix 对齐红线 · §7.1）：

| 维度 | 腾讯 | 无此机制的后果 |
|---|---|---|
| 会话内控长 | **仅 offload-L3** | 与 L4 滑窗双压缩冲突、指针丢失 |
| 工具卸载 | refs + jsonl +（长任务）mmd **三写** | 只能线性摘要，长任务迷路 |
| 跨 session | SQLite FTS + persona/scene **文件** | 第二 session 像陌生人 |
| 注入拆分 | stable→system，dynamic→user | token 浪费、召回干扰 system |

---

#### 0.0.2 三架构并列对比（腾讯 · Crispix P0 · Crispix P6）

```mermaid
flowchart TB
  subgraph TENCENT["🟢 腾讯 Agent Memory（oracle）"]
    direction TB
    TO["context-offload/<br/>jsonl · refs · mmd · L3"]
    TC["memory-tdai/<br/>SQLite · persona · scene"]
    TW["注入：stable + Focus + dynamic + runtime"]
    TO --- TC --- TW
  end

  subgraph CRISPIX0["🔴 Crispix P0 今天（偏离）"]
    direction TB
    C0M["MySQL 注入真相源<br/>tool_summary · fact · scene · persona"]
    C0L["L4 MySQL+Redis 滑窗<br/>+ ContextCompression"]
    C0P["PlanSolve slave 断 pipeline"]
    C0S["Sandbox offload API 未用"]
    C0M --- C0L --- C0P
  end

  subgraph CRISPIX6["🟢 Crispix P6 终态（记忆对齐）"]
    direction TB
    C6O["context-offload/<br/>同腾讯 offload 栈"]
    C6C["memory-tdai/<br/>同腾讯 core 栈"]
    C6X["L4 已退役 ❌"]
    C6O --- C6C
  end

  subgraph CRISPIX_EXT["Crispix 产品层 · 非腾讯记忆"]
    C6E["events.jsonl 产出物日志"]
    C6A["agent_file_metadata"]
  end

  TENCENT -.->|"v7 记忆对齐"| CRISPIX6
  CRISPIX0 -.->|"P1–P6"| CRISPIX6
  CRISPIX6 -.->|"并存，不纳入 oracle"| CRISPIX_EXT

  classDef aligned fill:#ecfdf5,stroke:#059669
  classDef gap fill:#fef2f2,stroke:#dc2626
  classDef target fill:#dbeafe,stroke:#2563eb
  class TENCENT,TO,TC,TW aligned
  class CRISPIX0,C0M,C0L,C0P,C0S gap
  class CRISPIX6,C6O,C6C target
```

---

#### 0.0.3 存储与职责对照表

| 职责 | 腾讯 Agent Memory | Crispix P0 今天 | Crispix P6 终态 | 对齐？ |
|---|---|---|---|---|
| **工具原文** | `refs/*.md` | MySQL 200 字 preview | `refs/*.md` | P1 起 ✅ |
| **工具摘要/指针** | `offload-*.jsonl` snake_case | MySQL `tool_summary` | jsonl | P1 起 ✅ |
| **长任务拓扑** | `mmds/*.mmd` + L1.5 门神 | 静态 events→MySQL / 无 | LLM 增量 mmd | P2 起 ✅ |
| **会话内 messages 控长** | **offload-L3** 50/85/95% | L4 滑窗 + ContextCompression | **仅 offload-L3** | P3 起 ✅；P6 去 L4 |
| **跨 session 召回** | SQLite FTS5 AutoRecall | fact_card 无 FTS 注入 | SQLite FTS5 | P4 起 ✅ |
| **core-L0 原文** | JSONL 按日 + SQLite 双写 | 无对等 | 同左 | P4 起 ✅ |
| **用户画像** | `persona.md` | MySQL `user_persona` | `persona.md` | P4 起 ✅ |
| **场景块** | `scene_blocks/*.md` | MySQL `scene` | scene 文件 | P4 起 ✅ |
| **会话历史块** | **无**（runtime + L3） | L4 summary → system 尾 | **无** | P6 ✅ |
| **宿主持久化** | 插件 workspace 目录 | 文件系统（本地 / 线上） | 同左 | 载体不同、语义同 |
| **产出物事件流 `events.jsonl`** | **不存在** | v5 曾当记忆真相源 | 可选保留 | **非记忆 · 非 oracle** |
| **媒体文件索引 AFM** | **不存在** | MySQL | 保留 | **非记忆 · 产品层** |

---

#### 0.0.3b `events.jsonl` / `artifact`：**不属于**腾讯记忆体系

> **你的判断是对的。** 已在 `TencentDB-Agent-Memory` 源码中核对：**无** `_workspace/events.jsonl`、**无** `artifact_produced` 事件类型。下列内容是 Crispix **v5 遗留**，不要与腾讯记忆 oracle 混为一谈。

**腾讯记忆的文件边界（仅此两类目录 + SQLite）**：

```
.memory/context-offload/{agent}/   ← 短期：refs + offload-{session}.jsonl + mmds/
.memory/memory-tdai/               ← 长期：memory.db + persona.md + scene_blocks/
```

**最易混淆：两种 jsonl**

| | 腾讯对齐 · `offload-*.jsonl` | Crispix 遗留 · `events.jsonl` |
|---|---|---|
| **路径** | `.memory/context-offload/{agent}/offload-{sessionId}.jsonl` | `_workspace/events.jsonl` |
| **一行是什么** | 一次 tool_call 的摘要 + `result_ref` 指针 + mmd node_id | `user_turn` / `assistant_turn` / **`artifact_produced`** 等 |
| **是否记忆真相源** | ✅ 是（短期 offload 三形态之一） | ❌ **否**（v7 明确废弃「events 为真相源」） |
| **是否进 prompt 记忆注入** | 是（经 L3 指针 / 四层找回 / mmd） | **否**（终态 MemoryPipeline **不读**） |
| **与 episodic 关系** | 无直接关系 | **无**；episodic 在 SQLite `l1_records`，不是事件流 |

**Crispix 为何有 events.jsonl（历史）**

v5 的 `MemoryServiceImpl` 注释曾写「events.jsonl 是唯一真相来源，memory.md / canvas.mmd 都是派生视图」——这是 **Crispix 自研事件溯源**，不是腾讯设计。v7 演进后：

| 组件 | v5 角色 | v7 终态 |
|---|---|---|
| `MemoryServiceImpl` replay events | 重建 canvas / fact | **移出记忆主链路** |
| `MermaidCanvasRendererImpl` 读 `artifact_produced` | 静态建画布 | **废弃** → LLM mmd（P2） |
| `MemoryWriterImpl.captureArtifact` | 写 events | **保留** → 仅服务产出物恢复 |
| `FileCatalogRendererImpl` | 读 events 生成 `<files>` | **保留** → 产品 manifest |
| `ContextInjector` / `AutoRecall` | — | **从不读** events |

**终态原则**：记忆对齐验收 **不包含** events.jsonl；它可以继续存在于 workspace 文件系统里，但属于 **Agent 产出物/文件 catalog 产品层**，与腾讯 episodic、offload jsonl **并列存在、职责分离**。

详 **§1.2** · **§7.4.7**。

#### 0.0.4 注入路径对照（think 前 · 同一轮）

```mermaid
flowchart LR
  subgraph TX_INJ["腾讯 before_prompt_build"]
    TX1["读 persona/scene 文件"] --> TX5["组装 system stable"]
    TX2["AutoRecall FTS"] --> TX6["追加 user dynamic"]
    TX3["MmdInjector 活跃子图"] --> TX7["Focus 进 messages"]
    TX4["L3 已压 runtime"] --> TX8["messages[]"]
    TX5 --> WIN1["LLM"]
    TX6 --> WIN1
    TX7 --> WIN1
    TX8 --> WIN1
  end

  subgraph CX0_INJ["Crispix P0"]
    CX1["MySQL persona/scene/fact"] --> CX5["system 占位符"]
    CX2["MySQL tool_summary"] --> CX5
    CX3["L4 hydrate + summary 块"] --> CX5
    CX4["ContextCompression"] --> CX6["messages[]"]
    CX5 --> WIN2["LLM"]
    CX6 --> WIN2
  end

  subgraph CX6_INJ["Crispix P6"]
    CX61["同腾讯 stable"] --> CX65["system"]
    CX62["同腾讯 dynamic"] --> CX66["user"]
    CX63["同腾讯 Focus"] --> CX67["messages"]
    CX64["同腾讯 L3 runtime"] --> CX67
    CX65 --> WIN3["LLM"]
    CX66 --> WIN3
    CX67 --> WIN3
  end

  classDef ok fill:#ecfdf5,stroke:#059669
  classDef bad fill:#fef2f2,stroke:#dc2626
  class TX_INJ,CX6_INJ ok
  class CX0_INJ bad
```

---

#### 0.0.5 模块映射（腾讯 TS → Crispix Java）

| 腾讯模块 / 文件 | 职责 | Crispix 落点 | Phase |
|---|---|---|---|
| `storage.ts` / OffloadStorage | jsonl + refs + state | `OffloadStorage.java` | P1 |
| `flushL1` / L1 executor | 三形态卸载 | `OffloadManagerImpl` | P1 |
| `TaskBoundaryJudge` | L1.5 isLongTask | `TaskBoundaryJudge.java` | P2 |
| `CanvasBuilder` / mmd patch | L2 无限画布 | `CanvasBuilder.java` + `MmdInjector` | P2 |
| `compressMessages` / L3 | 三级压缩 | `OffloadL3Compressor.java` | P3 |
| `OffloadStateManager` | fast-path 重放 | `OffloadStateManager.java` | P3 |
| `SqliteMemoryStore` | FTS5 存储 | `SqliteMemoryStore.java` | P4 |
| `auto-recall.ts` | 关键词召回 | `AutoRecall.java` | P4 |
| `pipeline-manager` | L0→L3 抽取调度 | `LayerExtractionPipelineImpl` | P4 |
| OpenClaw hooks | think/act 挂载 | `ReactImplAgent` / `ExecutorAgent` / `PlanningAgent` | **挂载点不变** |
| — | **无对应** | `HistoryHydratorImpl`（L4） | P6 **退役** |
| — | **无对应** | `PlanSolveHandlerImpl` + `SessionSerialExecutor` | P1 **Crispix 特有** |

详表 **§4.1**；Hook 时序 **§10**；Prompt 占位符迁移 **§4.3**。

---

#### 0.0.6 对齐结论（读后续章节的锚点）

```mermaid
flowchart LR
  subgraph ALIGN["与腾讯同构 ✅"]
    A1["三形态 offload"]
    A2["mmd 无限画布"]
    A3["offload-L3 唯一会话压缩"]
    A4["core SQLite FTS"]
    A5["stable/dynamic 注入拆分"]
  end

  subgraph DIFF["Crispix 差异（可接受）"]
    D1["文件系统双模式 local / sandbox"]
    D2["Java MemoryPipeline 门面"]
    D3["产出物 events.jsonl（非记忆）"]
    D4["PlanSolve 多 executor 串行写"]
  end

  subgraph RETIRE["过渡后删除 ❌"]
    R1["L4 MySQL+Redis 滑窗"]
    R2["MySQL 记忆表作注入真相源（§1.4）"]
    R3["ContextCompressionService"]
  end

  P0["P0 今天"] -->|"P1–P4"| ALIGN
  P0 -->|"P6"| RETIRE
  ALIGN --> P6["P6 终态 ≈ 腾讯 + DIFF"]
```

| 读者问题 | 去哪看 |
|---|---|
| 腾讯机制 WHY | **§8** |
| Crispix 今天缺什么 | **§0.3 P0** = **§3** |
| 改完长什么样 | **§0.1** |
| 每步架构变化 | **§0.3 P1–P6** |
| 文件系统 local / sandbox | **§0.1.1** · **§7.4.2** |
| events.jsonl / artifact | **§0.0.3b** · **§7.4.7** |
| memory.db / 要不要开 SQLite 云产品 | **§7.4.4b** |
| **记忆域 MySQL 表终态停写** | **§1.4** · **§7.4.5** |
| **L4 命名陷阱（Crispix vs 腾讯）** | **§2.4** |
| **腾讯机制覆盖度 / 遗漏项** | **附录 I** |
| 开 PR 改哪些文件 | **§6** · **§6.10 PR 切分** |
| 排期与 P6 结项 | **§15** |

---

### 0.1 终态目标架构（P6+ · 全部 Phase 完成）

对齐腾讯 Agent Memory 思想：**会话内靠 offload 双轨（jsonl/refs/mmd + offload-L3）**，**跨会话靠 core（SQLite FTS + persona/scene）**。**无 L4 MySQL 滑动窗口、无 system 尾 summary 块**。

#### 存储拓扑（终态）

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
    MT[".memory/memory-tdai/<br/>memory.db · conversations/<br/>persona.md · scene_blocks/"]
  end

  subgraph PROD["Crispix 产品层 · 非记忆 oracle"]
    EV["_workspace/events.jsonl<br/>产出物日志 · MemoryPipeline 不读"]
    AFM["agent_file_metadata"]
  end

  subgraph SQL["SQLite FTS5（文件系统内）"]
    DB["memory.db<br/>L0 原文 + L1 episodic"]
  end

  subgraph LEGACY["MySQL · 产品/运维"]
    CHAT["chat_message 等（可选）"]
  end

  TH -->|"stable: persona/scene/tools-guide"| MT
  TH -->|"dynamic: AutoRecall top5"| DB
  TH -->|"Focus: mmd + 四层找回"| CO
  AC -->|"L1 refs+jsonl · L1.5/L2 mmd"| CO
  AC -->|"agent_end → L0 双写"| MT
  AC -->|"agent_end → L0 FTS"| DB
  MT --> DB
  AC -.->|"captureArtifact"| EV
  AC -.->|"文件元数据"| AFM

  classDef hot fill:#fffbeb,stroke:#f59e0b
  classDef core fill:#ecfdf5,stroke:#10b981
  classDef prod fill:#f3f4f6,stroke:#9ca3af
  class CO,MT,FS hot
  class DB,SQL core
  class EV,AFM,PROD prod
```

> 记忆注入**仅**读 `.memory/context-offload/` + `.memory/memory-tdai/`（§0.0.3b）。`events.jsonl` 属于产出物 catalog，**不进** prompt 记忆链路。读写统一经 `AgsSandboxManager`；**本地 / 线上模式**对 Java 透明，见 **§0.1.1**。

#### 0.1.1 文件系统：本地模式 vs 线上模式

Crispix 记忆与 Agent 业务文件共用同一套 **workspace 文件系统**，由 `agent.workspace.mode` 切换。记忆方案**不单独建模**对象存储层——线上模式下沙箱持久化与恢复由 AGS 文件系统基础设施透明处理。

```mermaid
flowchart TB
  subgraph API["记忆模块视角（统一 API）"]
    ASM["AgsSandboxManager"]
    OPS["appendLine / readFile / writeFile / readTail"]
    ASM --> OPS
  end

  subgraph LOCAL["本地模式 · agent.workspace.mode=local"]
    LROOT["{local-root}/{workspaceId}/{relativePath}"]
    LNOTE["本机磁盘<br/>开发调试 · 重启后仍在"]
  end

  subgraph ONLINE["线上模式 · agent.workspace.mode=sandbox"]
    SBOX["AGS 沙箱 /mnt/workspace/"]
    SPERS["沙箱生命周期外：workspace 内容持久化"]
    SREST["沙箱销毁/重建后：自动恢复此前 workspace 内容"]
    SBOX --> SPERS --> SREST
  end

  OPS --> LOCAL
  OPS --> ONLINE

  subgraph PATHS_MEM["记忆路径（腾讯对齐 · 两种模式相同）"]
    P1[".memory/context-offload/{agent}/"]
    P2[".memory/memory-tdai/<br/>memory.db · conversations/ · persona · scene"]
  end

  subgraph PATHS_PROD["产品路径（Crispix · 非记忆）"]
    P3["_workspace/events.jsonl"]
  end

  LOCAL --> PATHS_MEM
  ONLINE --> PATHS_MEM
  LOCAL -.-> PATHS_PROD
  ONLINE -.-> PATHS_PROD

  classDef local fill:#eff6ff,stroke:#3b82f6
  classDef online fill:#ecfdf5,stroke:#059669
  class LOCAL,LROOT,LNOTE local
  class ONLINE,SBOX,SPERS,SREST online
```

| 项 | 本地模式 `local` | 线上模式 `sandbox` |
|---|---|---|
| **配置** | `agent.workspace.mode=local` | `agent.workspace.mode=sandbox` |
| **物理路径** | `{local-root}/{workspaceId}/…` | AGS 沙箱 `/mnt/workspace/…` |
| **典型用途** | 本地开发、单测、集成测试 | 生产 AGS 执行 |
| **持久化** | 本机目录 | 沙箱外 workspace **自动持久化**；沙箱恢复时 **自动回填** |
| **记忆模块** | 相同相对路径、相同 API | 相同相对路径、相同 API |
| **Java 是否直连对象存储** | 否 | **否**（AGS 侧透明） |

**workspaceId 规则**（记忆子系统 · 两种模式一致）：

| 子系统 | workspaceId | 路径示例 | 是否记忆 oracle |
|---|---|---|---|
| context-offload | `sessionId` | `.memory/context-offload/{agent}/offload-{sessionId}.jsonl` | ✅ |
| memory-tdai（core） | `userId` | `.memory/memory-tdai/memory.db` | ✅ |
| events.jsonl（产品层） | `sessionId` | `_workspace/events.jsonl` | ❌ 见 §0.0.3b |

详表 **§7.4.2**；集成说明 [ags-sandbox-integration.md](../文件系统/ags-sandbox-integration.md)。

#### 单次请求数据流（终态）

```mermaid
sequenceDiagram
  participant U as 用户
  participant H as Handler
  participant A as Agent
  participant MP as MemoryPipeline
  participant OF as context-offload/
  participant CR as memory-tdai/
  participant LLM as 主 LLM

  U->>H: 新消息
  H->>MP: open（一次 session 一个 pipeline）
  MP->>CR: AutoRecall FTS → dynamic memories
  MP->>OF: 读 mmd 活跃子图 + jsonl 元数据
  MP->>A: InjectionResult（stable→system, dynamic→user）
  A->>LLM: think（messages 已被 offload-L3 控长）
  LLM-->>A: tool_call
  A->>MP: captureToolResult
  MP->>OF: append jsonl + write refs +（长任务）patch mmd
  Note over MP,OF: SessionSerialExecutor 写串行
  A->>LLM: act 循环…
  H->>MP: finishTurn → core-L0 异步
```

#### 终态 Prompt 注入分层

| 层 | 来源 | 注入位置 | 职责 |
|---|---|---|---|
| **stable** | persona.md + scene_blocks + tools-guide | system | 跨轮不变的用户画像与场景 |
| **Focus** | mmd 活跃子图 + 四层找回 | messages[] / 专用块 | 当前长任务拓扑与下钻 |
| **dynamic** | SQLite FTS AutoRecall | user 尾 `<relevant-memories>` | 跨 session  episodic 召回 |
| **runtime** | Agent Memory + offload-L3 | messages[] | 本轮对话；**唯一会话内压缩** |
| ~~L4 summary~~ | ~~MySQL+Redis~~ | ~~system 尾~~ | **已退役** |

**PlanSolve 终态**：PlanningAgent / ExecutorAgent（主+slave）**共用同一 MemoryPipeline 与上表规则**；写路径经 `SessionSerialExecutor` 串行（§4.4）。

---

### 0.2 演进总览（P0 → P6）

```mermaid
flowchart LR
  P0["P0 今天<br/>MySQL 中心"]
  P1["P1 offload 落盘<br/>jsonl+refs"]
  P2["P2 无限画布<br/>mmd 注入"]
  P3["P3 offload-L3<br/>关旧压缩"]
  P4["P4 core+SQLite<br/>AutoRecall"]
  P5["P5 灰度 aligned"]
  P6["P6 L4 退役<br/>= §0.1 终态"]
  P0 --> P1 --> P2 --> P3 --> P4 --> P5 --> P6
```

| Phase | 架构关键词 | 用户可感知效果 |
|---|---|---|
| **P0** | MySQL 注入 + L4 滑窗 + MySQL offload | 能跑；长会话/tool 多易爆 token；PlanSolve slave 失忆 |
| **P1** | +沙箱 jsonl/refs；PlanSolve 修 pipeline | 工具原文可下钻；多 slave 不再丢注入 |
| **P2** | +mmd 画布 + L1.5 门神 | 长任务有「地图」；闲聊不建图 |
| **P3** | +offload-L3 三级压缩 | 30 轮不爆窗；旧 ContextCompression 关闭 |
| **P4** | +SQLite FTS + core 文件 | 第二 session 记得住用户；persona/scene 走文件 |
| **P5** | `tencent_aligned` 灰度 | 对齐用户走新链路；可一键回滚 |
| **P6** | 去 L4 | 与腾讯一致：会话内仅 runtime+L3，无 summary 块 |

---

### 0.3 各阶段架构图与改动效果

#### P0 · 今天（基线 · 无 v7 改动）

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

| 维度 | P0 状态 |
|---|---|
| **工具卸载** | 摘要进 MySQL `tool_summary`，无 refs/jsonl |
| **会话内压缩** | L4 滑动窗口 + `ContextCompressionService` 双轨并存 |
| **长期记忆** | MySQL fact/scene/persona；**无 FTS 召回进 prompt** |
| **PlanSolve** | slave `setMemoryPipeline(null)` → 注入为空 |
| **events.jsonl** | v5 曾参与 canvas/fact 重建（**非腾讯记忆**）；终态仅产出物 catalog，MemoryPipeline 不读 |
| **验收** | 现有 Full 模式可跑即为 P0 |

---

#### P1 · offload 落盘 + PlanSolve 修 pipeline（~2w）

```mermaid
flowchart TB
  subgraph P1_NEW["🆕 沙箱 offload"]
    JL["offload-{session}.jsonl"]
    RF["refs/*.md"]
    ST["state.json"]
    Q["SessionSerialExecutor"]
  end

  subgraph P1_OLD["保留 P0"]
    MY["MySQL tool_summary 可选镜像"]
    L4_1["L4 hydrate + summary"]
  end

  OM["OffloadManagerImpl"] --> JL
  OM --> RF
  OM --> Q
  OM -.-> MY
  PS["PlanSolveHandler<br/>删 setMemoryPipeline(null)"] --> MP1["共用 MemoryPipeline"]

  classDef new fill:#dbeafe,stroke:#2563eb
  class JL,RF,ST,Q,PS new
```

| 改动效果 | 说明 |
|---|---|
| **工具原文** | 大结果写 `refs/*.md`，jsonl 行存指针；Agent 可 `read_file` 下钻 |
| **写入顺序** | 多 slave 并发时 jsonl **行序稳定**（写串行） |
| **PlanSolve** | slave 与 master **同注入** persona/scene/tool 摘要 |
| **注入源** | ContextInjector **仍读 MySQL**（本 Phase 不改读路径） |
| **L4** | **不变**，仍 hydrate + summary |
| **出口** | jsonl 可被附录 A  schema 解析；PlanSolve 3 slave 注入 chars>0 |

---

#### P2 · 无限画布 + mmd 注入（~2w）

```mermaid
flowchart TB
  subgraph P2_OFF["context-offload/"]
    JL2["jsonl + refs"]
    MMD["mmds/{NNN}-{label}.mmd 🆕"]
    L15["TaskBoundaryJudge L1.5 🆕"]
  end

  subgraph P2_INJ["注入"]
    MI["MmdInjector 🆕"]
    CI["ContextInjectorImpl"]
    MI --> CI
  end

  L15 -->|"isLongTask=true"| MMD
  CB["CanvasBuilder L2 🆕"] --> MMD
  CI -->|"task_state 来自 mmd"| MI
  DEP["MermaidCanvasRendererImpl ❌"]
  DEP2["task_state MySQL ❌ 停写"]

  classDef new fill:#dbeafe,stroke:#2563eb
  classDef dead fill:#f3f4f6,stroke:#9ca3af
  class MMD,L15,MI,CB new
  class DEP,DEP2 dead
```

| 改动效果 | 说明 |
|---|---|
| **长任务** | 出现 **Mermaid 认知地图**；并行/回退/汇总可表达 |
| **短聊/单步** | L1.5 闸门 **不建 mmd**，token 不反增 |
| **注入** | `<current_task_context>` 带活跃子图进 messages |
| **废弃** | 静态 events→MySQL 画布；`task_state` 表停写 |
| **L4 / MySQL 摘要** | 仍并存（过渡） |
| **出口** | 618 长图场景有 mmd；闲聊全程无 mmd 文件 |

---

#### P3 · offload-L3 会话内压缩（~1.5w）

```mermaid
flowchart TB
  subgraph P3_RUNTIME["会话内 messages[]"]
    RT["Agent Memory 运行时"]
    L3["OffloadL3Compressor 🆕<br/>50% / 85% / 95%"]
    OSM["OffloadStateManager 🆕"]
    RT --> L3
    L3 --> OSM
    OSM -->|"指针保留"| JL3["jsonl + refs + mmd"]
  end

  OLD["ContextCompressionService ❌ aligned 时关"]
  OLD2["ObservationMasking ❌"]
  L4_3["L4 summary 块<br/>aligned 时关注入"]

  classDef new fill:#dbeafe,stroke:#2563eb
  classDef fade fill:#fef3c7,stroke:#d97706
  class L3,OSM new
  class OLD,OLD2 fade
  class L4_3 fade
```

| 改动效果 | 说明 |
|---|---|
| **会话内唯一压缩** | offload-L3 按 token 阈值三级压 messages；**保留 jsonl/refs 指针** |
| **旧压缩关闭** | `tencent_aligned=true` 时不再跑 ContextCompression / ObservationMasking |
| **L4 过渡** | 仍可 hydrate 历史；但 **aligned 用户不再注入 summary 块**（§2.3） |
| **快速恢复** | OffloadStateManager 支持 fast-path 重放 |
| **出口** | 30 轮 tool 密集 **不依赖 L4 summary** 仍可完成（与 P4 recall 叠加更佳） |

---

#### P4 · core + SQLite + AutoRecall（~2.5w）

```mermaid
flowchart TB
  subgraph P4_CORE["memory-tdai/ 🆕 长期真相源"]
    DB4["memory.db FTS5"]
    PM["persona.md"]
    SC["scene_blocks/"]
  end

  subgraph P4_PIPE["core pipeline"]
    L0["L0Recorder"]
    L1["core-L1 抽取"]
    AR["AutoRecall 🆕"]
    L0 --> DB4
    L1 --> DB4
    AR --> DB4
  end

  subgraph P4_STOP["MySQL 停写"]
    X["fact_card / scene / user_persona ❌"]
  end

  INJ4["ContextInjector<br/>stable←文件 dynamic←FTS"]
  INJ4 --> PM
  INJ4 --> SC
  INJ4 --> AR

  classDef new fill:#ecfdf5,stroke:#10b981
  classDef dead fill:#f3f4f6,stroke:#9ca3af
  class DB4,PM,SC,L0,AR new
  class X dead
```

| 改动效果 | 说明 |
|---|---|
| **跨 session** | 第二 session **FTS 召回** top5 episodic 进 user 尾 |
| **画像/场景** | persona.md + scene_blocks **替代 MySQL 注入** |
| **L0 原文** | agent_end 写入 SQLite，供 recall 与抽取 |
| **MySQL L1–L3** | **停止作为注入真相源**（可选批迁移旧数据） |
| **L4** | 过渡仍可读；新会话 increasingly 不依赖 |
| **出口** | recall 单测 top5 对拍；persona 注入来自文件 |

---

#### P5 · 灰度 `tencent_aligned`（~1w）

```mermaid
flowchart TB
  subgraph P5_FLAG["按 userId 分流"]
    F{"tencent_aligned?"}
  end

  F -->|false| OLD5["P0–P3 旧链路<br/>L4 summary 可开<br/>MySQL 注入可选"]
  F -->|true| NEW5["P1–P4 新链路<br/>offload-L3 + mmd + SQLite<br/>L4 summary 关"]

  CI5["PlanSolveMemoryIT 🆕 CI"]
  NEW5 --> CI5

  classDef new fill:#dbeafe,stroke:#2563eb
  class NEW5,CI5 new
```

| 改动效果 | 说明 |
|---|---|
| **灰度** | 按 userId 开关；**false 一键回旧链路** |
| **指标** | §19 监控：ref 成功率、dangling pointer、compress 分布、recall 超时 |
| **PlanSolve** | 多 slave 并发进 CI；jsonl 序 + 注入非空 |
| **L4** | aligned 用户 **已不注入 summary**；仍可能 hydrate（过渡） |
| **出口** | 6 项 oracle 验收 + 618 E2E |

---

#### P6 · L4 软退役（~1–2w）= §0.1 终态

```mermaid
flowchart TB
  subgraph P6_FINAL["终态 · 与 §0.1 一致"]
    CO6["context-offload/"]
    MT6["memory-tdai/"]
    AFM6["agent_file_metadata"]
  end

  subgraph P6_DEAD["退役 ❌"]
    L4D["conversation_context_memory"]
    RD["Redis L4 缓存"]
    HY["HistoryHydrator hydrate→messages"]
    AP["appendTurn / appendHistorySummaryBlock"]
  end

  H6["Handler"] --> MP6["MemoryPipeline"]
  MP6 --> CO6
  MP6 --> MT6
  L4D -.->|"只读归档可选"| P6_DEAD

  classDef final fill:#ecfdf5,stroke:#059669
  classDef dead fill:#f3f4f6,stroke:#9ca3af,stroke-dasharray: 5 5
  class CO6,MT6,AFM6 final
  class L4D,RD,HY,AP dead
```

| 改动效果 | 说明 |
|---|---|
| **停写** | `appendTurn` 不再写 L4；新会话无 MySQL 滑窗 |
| **停读** | `HistoryHydrator` NoOp；messages **不来自 L4 hydrate** |
| **停注入** | system **无** `<conversation_summary>` 块 |
| **会话内** | 仅靠 **runtime messages + offload-L3 + mmd 找回** |
| **跨会话** | 仅靠 **core AutoRecall + persona/scene** |
| **产品聊天** | `chat_message` 等可 **与记忆解耦** 保留展示 |
| **配置** | `context_memory.enabled=false` |
| **出口** | 618 场景 30 轮 **零 L4 依赖** 完成；**§1.4.2 八表终态达成** |

---

### 0.4 三架构对照速查

| 能力 | P0 今天 | P1–P5 过渡 | P6 终态 |
|---|---|---|---|
| 工具卸载存储 | MySQL preview | jsonl+refs（+mmd P2+） | 同左 |
| 会话内控长 | L4 + ContextCompression | offload-L3（P3+）；L4 渐弱 | **仅 offload-L3** |
| 跨 session 召回 | ❌ / MySQL 无 FTS | SQLite FTS（P4+） | SQLite FTS |
| system 注入 | MySQL 块 + L4 summary | stable 文件化 + summary 可选 | stable 文件；**无 L4** |
| PlanSolve | slave 无 pipeline | 共用 pipeline（P1+） | 同左 |
| MySQL 角色 | 注入真相源 | 镜像/过渡/L4 | **记忆域零依赖**（§1.4）；**仅 AFM 等产品表** |
| 记忆 MySQL 停写 | 无 | P1 tool → P2 task → P4 L1–L3 → P6 L4（§6.0） | **六表全停** |

---

## 目录（工程师优先读序）

| 章 | 内容 | 读完能做什么 |
|---|---|---|
| **§0** | **腾讯 vs Crispix 对照 + 终态/分阶段架构图** | **先看 oracle，再看今天与终态差什么** |
| **§1–§2** | 定位、**§2.4 L4 命名**、§1.4 零 MySQL、L4 过渡 | 知道原则与双轨 |
| **§3** | **现状盘点**（源码 today = P0） | 知道已有什么、缺什么 |
| **§4.4** | **PlanSolve 模式改进**（丢记忆 + prompt 对齐） | 规划/执行链路怎么改 |
| **§2.3** | **L4 过渡与终态**（滑动窗口 → 腾讯 offload-L3） | 知道 L4 何时关、谁接替 |
| **§5–§6** | **分阶段落地 + 改动/PR/MySQL 退出清单** | **立刻开 Phase、提 PR** |
| §8 | 腾讯机制参考（选读） | 理解 WHY |
| §9–§12 | 存储、Hook、模块规格、Prompt | 单模块实现时查 |
| §14–§21 | 风险、测试、灰度、**§15 排期** | 上线 |
| 附录 | 字段、Prompt、向量库扩展、**附录 I 覆盖度** | 对照 |

---

## 阅读指南

### 文档哲学（本版取舍）

| 维度 | v5 | 旧版 v7-TDD | **本版 v7** |
|---|---|---|---|
| 立场 | 为 Crispix 设计 | 1:1 复刻腾讯 | **Crispix 落地优先，腾讯作 oracle** |
| 读完后 | 立刻写代码 | 还要翻 TS 源码 | **§3–§6 映射 Java 路径** |
| 机制章 | 适中 | 很长且前置 | **§8 选读** |

**命名**：offload-L1/L1.5/L2/L3 = 短期；core-L0/L1/L2/L3 = 长期。

**Today 配置**：`context_memory.enabled=true` + `agent.memory.enabled=true` + `pipeline.enabled=true` → `MemoryPipelineImpl` Full 模式（MySQL 注入 + L4）。**架构图见 §0.3 P0**。

---

## 1. 文档定位与范围

### 1.1 要解决的问题

| 问题 | 现状（源码） | 目标 |
|---|---|---|
| 工具原文撑爆上下文 | `OffloadManagerImpl` → MySQL preview | refs + jsonl + offload-L3 |
| 卸载后丢结构 | `MermaidCanvasRendererImpl` 静态渲染 | LLM 增量 mmd + MmdInjector |
| 双压缩冲突 | `ContextCompressionService` + L4 summary + 规划 offload-L3 三套并存 | **终态仅 offload-L3**；L4 过渡期可并存（§2.3） |
| 长期记忆不召回 | `FactCardService.search()` 未接入 | SQLite FTS + AutoRecall |
| **PlanSolve 丢记忆** | slave `setMemoryPipeline(null)` | 共用 pipeline + SessionSerialExecutor（§4.4） |
| **PlanSolve prompt 不一致** | slave 无注入；Planner/Executor yml 结构不一 | §12.10 统一组装（§4.4） |

### 1.2 基线原则

**要对齐**：三形态、isLongTask 闸门、L3 三级阈值、core 三类记忆、stable/dynamic 注入拆分、**会话内历史由 offload-L3 管理（腾讯思想，非 L4 滑动窗口）**。

**过渡阶段允许（非终态）**：

| 项 | 过渡（P1–P5） | 终态（P6+） |
|---|---|---|
| L4 MySQL+Redis 滑动窗口 | 可与 offload-L3 **并存**；`tencent_aligned=true` 时 **关闭 L4 summary 注入** | **退役**（§2.3） |
| events.jsonl + artifact | 可继续写（产品层） | 保留；**不进 MemoryPipeline 注入**（§0.0.3b） |
| 主 Agent base yml | 保留 | 保留 |

**V1 不做**：第四类 fact、boundary **持久化**（内存态可接受）、events 真相源、MySQL FULLTEXT 替 FTS5、**MySQL 作为记忆注入真相源（终态）**、**腾讯 offload-L4 Skill 生成**（见 §2.4；Crispix 用现有 Agent Skills 体系替代）。

### 1.2.1 对齐腾讯的 V1 必做（架构修正 · 2026-08）

> 以下项原先文档偏弱或遗漏，**纳入 P4–P5 对齐范围**（不只「附录提及」）：

| 机制 | 说明 | 章节 |
|---|---|---|
| **core-L0 双写** | `conversations/YYYY-MM-DD.jsonl` **+** SQLite `l0_conversations` | §10.1 · §7.4.11 |
| **Checkpoint 双命名空间** | `runner_states` / `pipeline_states` 分离 + 原子 capture | §7.4.12 · §10.3 |
| **Retention / Reclaimer** | offload + core 目录 GC；`retentionDays<3` 禁 aggressive 清理 | §7.4.13 |
| **SessionRegistry LRU** | 最多 20 session 热态；`switchSession` 从 jsonl 重建 | §9.7 |
| **L1 mutex + L3 边缘** | L1 flush 互斥；QUICK-SKIP、orphan tool_use 修复 | §9.2 · §9.5 |
| **L1.5 边缘** | prompt hash 去重、`task_switch_flush`、internal session 排除 | §9.3 |
| **MMD 双时机注入** | think 前覆盖式 + `after_tool_call` fingerprint 刷新 | §9.6 |

### 1.4 记忆域存储决策：全面对标腾讯 · MySQL 记忆表终态退出

> **已拍板**：记忆体系 **数据层全面对标腾讯**——注入与抽取的 **唯一真相源** 为 **AGS 文件系统 + `memory.db`**。v5 用于记忆的 MySQL 表（`fact_card`、`scene`、`user_persona`、`conversation_task_state`、`conversation_tool_summary` 及 L4）**终态全部退出记忆链路**（停写 + 注入不读）。**不等于** 拆掉整个 MySQL 实例：产品层表（如 `agent_file_metadata`、可选 `chat_message`）可保留。

#### 1.4.1 终态真相源（= 腾讯）

| 职责 | 终态存储 | 不再使用 |
|---|---|---|
| 短期 offload | AGS `.memory/context-offload/` | MySQL `tool_summary` 作注入源 |
| L0/L1 行 + 关键词召回 | AGS `memory.db`（SQLite + FTS5）**+** `conversations/*.jsonl` 归档 | MySQL `fact_card` |
| 用户画像 | `persona.md` | MySQL `user_persona` |
| 场景 | `scene_blocks/*.md` + `scene_index.json` | MySQL `scene` |
| 长任务进度 | 活跃 `mmd` | MySQL `conversation_task_state` |
| 会话内控长 | offload-L3 | L4 滑窗 + MySQL `conversation_context_memory` |
| 产出物索引 | MySQL `agent_file_metadata`（**产品层，非记忆 oracle**） | — |

#### 1.4.2 MySQL 记忆表终态一览（给 DBA / 评审）

| 表 | 记忆 oracle？ | 终态 | 最后一环动作 |
|---|---|---|---|
| `fact_card` | 曾是 L1 注入 | ❌ **停写停读** | P4：迁移 → `l1_records`；代码删读路径 |
| `scene` | 曾是 L2 注入 | ❌ **停写停读** | P4：改 `scene_blocks/` + `scene_index.json` |
| `user_persona` | 曾是 L3 注入 | ❌ **停写停读** | P4：改 `persona.md` |
| `conversation_task_state` | 曾是任务进度 | ❌ **停写停读** | P2：改 mmd 注入 |
| `conversation_tool_summary` | 曾是工具摘要 | ❌ **停作注入源** | P1：jsonl+refs；可选异步镜像，**注入不得读** |
| `conversation_context_memory` | L4 滑窗 | ❌ **P6 停写停注入** | P1–P5 过渡；P6 hydrate/appendTurn 关闭 |
| `agent_file_metadata` | 否（产品） | ✅ **保留** | 文件 manifest，不进 prompt 记忆块 |
| `chat_message` 等 | 否（展示） | ✅ **可选保留** | 产品聊天记录，与 MemoryPipeline 解耦 |

#### 1.4.3 分 Phase 退出 MySQL 记忆表

| Phase | MySQL 记忆域变化 |
|---|---|
| **P0** | 仍读 MySQL（today） |
| **P1** | 工具摘要写 jsonl；`tool_summary` 可停写或仅镜像 |
| **P2** | `task_state` 停写 |
| **P4** | `fact_card` / `scene` / `user_persona` **停写**；注入改 SQLite + 文件 |
| **P5** | `tencent_aligned=true` 全链路不读 MySQL 记忆表 |
| **P6** | L4 **停写**；记忆域 **零 MySQL 依赖** |

详表 **§7.4.5** · 迁移 **§7.4.10** · `memory.db` 无需 SQLite 云服务 **§7.4.4b**。

### 1.3 与 v5 继承

| v5 已有 ✅ | v7 增量 |
|---|---|
| MemoryPipeline、SandboxMemoryBackend、ContextInjector | 换存储与注入源 |
| LayerExtractionPipeline、HistoryHydrator | core 换 SQLite；**L4 过渡保留 → P6 退役** |
| MySQL 五表 | **记忆域终态零依赖**（§1.4）；L1–L3/L4/tool 表 **停写**；仅 AFM 等产品表保留 |

---

## 2. 架构总览

> **终态与分阶段架构图见 §0**（本文优先阅读）。本节为原则与 L4 过渡细节补充。

### 2.1 存储分层（终态 · 摘要）

```mermaid
flowchart TB
  subgraph FS["文件系统 · AgsSandboxManager"]
    direction TB
    subgraph CO[".memory/context-offload/"]
      JL["jsonl + refs + mmd + state"]
    end
    subgraph MT[".memory/memory-tdai/"]
      DB["memory.db · FTS5"]
      L0J["conversations/*.jsonl"]
      PM["persona.md + scene_blocks/"]
      CK[".metadata/checkpoint.json"]
    end
    LM["本地 local"] --- CO
    OM["线上 sandbox"] --- CO
  end
  subgraph PROD["产品层 · 非记忆"]
    EV["_workspace/events.jsonl"]
    AFM["agent_file_metadata"]
  end
  subgraph MYSQL["MySQL · 仅非记忆域"]
    CHAT["chat_message 等（可选）"]
  end
  FS -.-> PROD
  PROD -.-> MYSQL
```

> **记忆域终态**：MySQL 记忆六表 **全部退出**（§1.4）。**core-L0** 为 JSONL+SQLite **双写**（§7.4.11），非仅 `memory.db`。

文件系统双模式详 **§0.1.1** · **§7.4.2**。events.jsonl 边界 **§0.0.3b**。

### 2.2 双轨与消息历史（腾讯思想）

- **offload**：session 级，`.memory/context-offload/` — 含 **offload-L3 对 messages[] 的压缩**（会话内「滑动窗口」的腾讯替代）
- **core**：userId 级，`.memory/memory-tdai/` — **跨 session** 召回（**core-L0 双写** + L1 记忆 + persona/scene）
- **Crispix L4（过渡）**：conversation 级 MySQL+Redis 滑窗 — v5 遗留；**≠ 腾讯 offload-L4**；见 **§2.3 · §2.4**

存储细节见 **§7.4**。

### 2.3 L4 滑动窗口：过渡与终态（对齐 Tencent 思想）

> **立场**：L4（`conversation_context_memory` + Redis + `appendHistorySummaryBlock`）本质是 **另一套会话内压缩/滑窗**，与腾讯 **offload-L3** 职责重叠。终态应 **去掉 L4 注入与写路径**，不是永久保留的「第四轨」。

#### 腾讯怎么管「会话内 vs 跨会话」

| 需求 | 腾讯做法 | Crispix 终态 |
|---|---|---|
| 会话内 messages 太长 | **offload-L3** 压 runtime messages（保留 jsonl/refs 指针） | 同左 |
| 跨轮/跨 session 「还记得用户说过啥」 | **core-L0** 存原文 + **AutoRecall** FTS | 同左 |
| 用户画像/场景 | persona.md + scene_blocks | 同左 |
| 独立 MySQL 滑动窗口 + system 尾 summary 块 | **无** | **去掉** |

#### 三阶段路线

```mermaid
flowchart LR
  T1["过渡 P1–P5<br/>L4 与 offload-L3 并存<br/>tencent_aligned 时关 L4 注入"]
  T2["软退役 P6<br/>停 appendTurn<br/>仅 hydrate 旧会话"]
  T3["终态 P6+<br/>删 L4 读路径<br/>messages 仅 runtime + L3"]
  T1 --> T2 --> T3
```

| 阶段 | `context_memory.enabled` | `appendTurn` / hydrate | system 里 L4 summary 块 | messages[] 来源 |
|---|---|---|---|---|
| **过渡** | true | 双写可开 | `tencent_aligned=false` 时追加；**true 时不追加** | hydrate(L4) + 当前轮 |
| **软退役** | true | **停写** | 不注入 | 仅当前 session runtime；旧会话可读一次 L4 |
| **终态** | **false**（或模块删除） | 无 | 无 | Agent `Memory` + offload-L3；跨会话靠 core recall |

**过渡验收**：`tencent_aligned=true` 时，30 轮工具密集会话 **不依赖** L4 summary 块仍可完成任务（offload-L3 + mmd + recall）。

**终态代码处置**：`HistoryHydratorImpl` / `appendHistorySummaryBlock` 移除或 NoOp；`chat_message` 等 **用户可见聊天记录** 可与记忆解耦，单独保留供产品展示（不进 system prompt）。

**配置（过渡）**：

```yaml
autobots:
  autoagent:
    context_memory:
      enabled: true              # 过渡期为 true
      inject_summary_block: true # tencent_aligned=true 时改为 false
    agent:
      memory:
        tencent_aligned: false
```

---

### 2.4 命名对照：两套「L0–L4」（必读 · 防混淆）

腾讯与 Crispix 存在 **同名不同义** 的层级编号。**读任何章节前先对表**：

| 名称 | 腾讯 Agent Memory | Crispix v7 | V1 对齐？ |
|---|---|---|---|
| **offload-L0** | `refs/*.md` 工具原文 | 同（§8.8） | ✅ P1 |
| **offload-L1** | jsonl 摘要行 | 同 | ✅ P1 |
| **offload-L1.5** | TaskBoundary 门神 | 同 | ✅ P2 |
| **offload-L2** | mmd 画布 | 同 | ✅ P2 |
| **offload-L3** | **messages[] 三级压缩** | 同 | ✅ P3 |
| **offload-L4** | **Skill 生成** → `skills/{name}/SKILL.md` | **不做**（用 Crispix Agent Skills） | ⚪ V1 跳过 |
| **core-L0** | 对话原文：**JSONL 按日 + SQLite** | 同（§7.4.11） | ✅ P4 |
| **core-L1** | episodic/instruction 抽取 | 同 | ✅ P4 |
| **core-L2** | scene_blocks | 同 | ✅ P4 |
| **core-L3** | persona.md | 同 | ✅ P4 |
| **Crispix L4** | **不存在** | MySQL `conversation_context_memory` 滑窗 | ❌ **P6 退役**（≠ offload-L4） |

```mermaid
flowchart LR
  subgraph OFF["Offload 短期 · session"]
    O0["L0 refs"]
    O1["L1 jsonl"]
    O15["L1.5"]
    O2["L2 mmd"]
    O3["L3 压缩"]
    O4["L4 skill<br/>腾讯有 · V1 不做"]
  end
  subgraph CORE["Core 长期 · userId"]
    C0["L0 对话双写"]
    C1["L1 记忆"]
    C2["L2 场景"]
    C3["L3 画像"]
  end
  subgraph LEGACY["Crispix 遗留"]
    L4["L4 滑窗<br/>≠ offload-L4"]
  end
  L4 -.->|"P6 删"| X["退役"]
```

> **红线**：文档/代码评审中若出现「L4」，必须标明 **offload-L4（Skill）** 还是 **Crispix L4（滑窗）**。

---

## 3. 现状盘点（对照源码 2026-07 · = §0.3 P0 基线）

根包：`src/main/java/com/jd/genie/agent/memory/`（101 文件）

### 3.1 包结构

```
agent/memory/
├── pipeline/       MemoryPipelineImpl, LayerExtractionPipelineImpl
├── injection/      ContextInjectorImpl, MemoryPromptPlaceholders
├── write/          MemoryWriterImpl, ArtifactCapture
├── read/           MemoryReaderImpl
├── history/        HistoryHydratorImpl, ContextMemoryRepositoryImpl
├── layer/l1|l2|l3/ FactExtractor, SceneExtractor, PersonaGenerator, ToolSummaryService
├── infra/offload/  OffloadManagerImpl, OffloadSummarizerImpl
├── infra/backend/  SandboxMemoryBackend
├── infra/canvas/   MermaidCanvasRendererImpl（终态弃用）
├── runtime/        MemoryServiceImpl, MemoryTurnWriter
└── llm/            MemoryLlmClient, *LlmExecutor, *Prompts
```

外部依赖：`AgsSandboxManager`（`manager/`）、`GenieConfig`、`ReactImplAgent` / `ExecutorAgent`、Handler 层。

### 3.2 关键类实现状态

| 类 | Today | v7 |
|---|---|---|
| `MemoryPipelineImpl` | ✅ 三模式 | 保留门面 |
| `OffloadManagerImpl` | ✅ → **MySQL** | 🔧 jsonl+refs |
| `SandboxMemoryBackend` | ✅ API；offload **未调** | 🔧 OffloadStorage |
| `ContextInjectorImpl` | ✅ 读 MySQL | 🔧 mmd/SQLite |
| `LayerExtractionPipelineImpl` | ✅ L1→L3 | 🔧 + L0、SQLite |
| `HistoryHydratorImpl` | ✅ L4 | **过渡保留 → P6 退役** |
| `MermaidCanvasRendererImpl` | ✅ 静态→MySQL | 弃用 |
| OffloadStorage / MmdInjector / AutoRecall / **SqliteMemoryStore** | ❌ | Phase 1–4 新增（**memory.db 无独立云库，走 AGS 文件** · §7.4.4b） |

### 3.3 Agent 注入点（已接线）

| 时机 | 类 | 方法 |
|---|---|---|
| 开 session | `ReactHandlerImpl` / `PlanSolveHandlerImpl` | `history().hydrate()` |
| think | `ReactImplAgent` / `ExecutorAgent` | `prompt().build()` |
| act | 同上 | `captureToolResult()` |
| 结束 | Handler | `finishTurn()` ∥ `appendTurn()` |
| PlanSolve 并发 | `PlanSolveHandlerImpl` | ⚠️ slave `setMemoryPipeline(null)` **P1 必删** |

### 3.4 MemoryPipeline 三模式

```
memory + context_memory 全开 → Full（today application.yml）
仅 context_memory        → History-only
全关                     → NoOp
```

### 3.5 MySQL 表终态（记忆域 vs 产品层）

> **决策摘要**：§1.4。**记忆 oracle 终态 = AGS + memory.db**，MySQL 记忆表 **全部停写**。

| 表 | 域 | Today | 终态 |
|---|---|---|---|
| tool_summary / fact_card / scene / user_persona / task_state | **记忆** | 注入源 | **停写 + 注入不读** |
| conversation_context_memory | **记忆（L4）** | L4 滑窗 | P1–P5 过渡 → **P6 停写停注入** |
| agent_file_metadata | **产品** | AFM 常用 | **保留** |
| chat_message 等 | **产品** | 展示/fallback | **可选保留** |

### 3.6 配置键（GenieConfig + application.yml）

`context_memory.*` · `agent.memory.*` · `agent.workspace.mode` · **`agent.memory.tencent_aligned`（待加）**

---

| `agent.memory.pipeline.*` | L1/L2/L3 间隔 | enabled=true |
| `agent.memory.offload.*` | batch_size=4 | |
| `agent.workspace.mode` | local / sandbox | |
| `agent.memory.tencent_aligned` | **待新增** | false |

---

## 4. 组件映射与注入点

### 4.1 Tencent → Crispix

| 腾讯 | Crispix 落点 | Phase |
|---|---|---|
| OffloadStorage | `infra/offload/OffloadStorage.java` | P1 |
| OffloadStateManager | 新增 + 改 OffloadManagerImpl | P2–P3 |
| MmdInjector | 新增；改 ContextInjectorImpl | P2 |
| SqliteMemoryStore | `core/store/SqliteMemoryStore.java` | P4 |
| auto-recall | `core/recall/AutoRecall.java` | P4 |
| PipelineManager | 演进 LayerExtractionPipelineImpl | P4 |
| OpenClaw hooks | ReactImplAgent / ExecutorAgent | **不改挂载点** |

### 4.2 think / act 顺序（= 腾讯 hook）

```
run(query) → before_agent_start(L1.5)
  → think() → before_prompt_build → llm_input → askTool
  → act() → before_tool_call → 工具 → after_tool_call
  → finishTurn ∥ appendTurn
```

详表见 **§10**。

### 4.3 Prompt 占位符 Today → 目标

| 占位符 | Today | 目标 |
|---|---|---|
| `{{user_persona}}` | MySQL user_persona | persona.md |
| `{{scene}}` | MySQL scene | scene_index.json |
| `{{task_state}}` | MySQL task_state | `<current_task_context>` mmd |
| `{{recalled_memory}}` | fact_card 全量 | AutoRecall FTS |
| `{{session_context}}` | tool_summary | jsonl tail |
| L4 summary 块 | `appendHistorySummaryBlock` → system 尾 | **过渡**：`tencent_aligned` 时关闭；**终态**：删除（§2.3） |

主 Agent 组装见 **§12.10**；内务 Prompt 见附录 C/G。

---

### 4.4 PlanSolve 模式改进（痛点专章）

> **痛点**：多子任务并发时 **slave Executor 丢记忆** + **Planner / Master / Slave 注入不一致**，表现为 system prompt 结构混乱、子任务「失忆」。
>
> **结论**：PlanSolve 与 React **共用同一套 MemoryPipeline 与 §12.10 组装规则**；差异仅在「PlanningAgent 规划 + 多 Executor 并发」，通过 **P1 修 pipeline**、**P2 修 prompt** 解决。

#### 4.4.1 根因（源码）

```155:164:src/main/java/com/jd/genie/service/impl/PlanSolveHandlerImpl.java
for (String task : planningResults) {
    ExecutorAgent slaveExecutor = new ExecutorAgent(agentContext);
    slaveExecutor.setMemoryPipeline(null);   // ← 故意关掉记忆
    slaveExecutor.getMemory().addMessages(executor.getMemory().getMessages());
```

| 现象 | 原因 |
|---|---|
| slave 无 persona/scene/tool 摘要 | `memoryPipeline==null` → `InjectionResult.EMPTY` |
| slave 工具结果不进 offload | `act()` 不 capture |
| slave 无 L4 summary（过渡期） | `appendHistorySummaryBlock()` 直接 return |
| Planner 与 Executor prompt 形状不同 | 各读不同 yml + 同一占位符但 slave 为空 |

#### 4.4.2 目标行为

```mermaid
sequenceDiagram
  participant H as PlanSolveHandler
  participant P as PlanningAgent
  participant M as ExecutorAgent 主
  participant S as ExecutorAgent slave
  participant MP as MemoryPipeline
  participant Q as SessionSerialExecutor

  H->>MP: openMemoryPipeline（一次）
  P->>MP: prompt().build() + finishTurn
  M->>MP: prompt / capture / finishTurn
  par 多 slave 并发 think/act
    S->>MP: 共用 agentContext.memoryPipeline
    S->>MP: captureToolResult
    MP->>Q: 写 jsonl/refs 串行入队
  end
  H->>MP: appendTurn（过渡）∥ finishTurn
```

**原则**：

1. **一个 session 一个 MemoryPipeline**（挂在 `AgentContext`，不 new、不 null）。
2. **slave 只复制 messages 快照不够**——每轮 think 必须 **重新 build 注入**（与 master 相同）。
3. **写路径串行、读路径并发**：`SessionSerialExecutor` 只包 offload/core **写**，think 读无锁。
4. **PlanningAgent 已接 MemoryPipeline**（`PlanningAgent.think()`），PlanSolve 全链路对齐 §12.10。

#### 4.4.3 分 Phase 改动

| Phase | PlanSolve 交付 | MySQL 记忆域 | 说明 |
|---|---|---|---|
| **P1** | 删 `setMemoryPipeline(null)` + `SessionSerialExecutor` | tool **主写 jsonl** | **丢记忆必修复** |
| **P2** | `MemoryPromptAssembler`（或统一 ContextInjector）供 Planner/Executor/React | **task_state 停写** | system/messages/user 分层一致 |
| **P3** | `tencent_aligned=true` 时 slave/master 同走 offload-L3；关 L4 summary 注入 | 同 P2 | 与 §2.3 过渡一致 |
| **P5** | PlanSolve 多 slave 并发集成测试进 CI | **aligned 零读记忆 MySQL** | jsonl 行序、注入非空断言 |

#### 4.4.4 Prompt 组装（PlanSolve 终态）

与 React 相同分层（§12.10），**不再**把 `recalled_memory` / L4 summary 随机堆进 system：

| Agent | system | messages[] | user |
|---|---|---|---|
| PlanningAgent | Base + stable（persona/scene/tools-guide） | 规划对话 +（可选）mmd | `<relevant-memories>` + 规划指令 |
| ExecutorAgent（主/slave） | **同 Planning** 的 stable 规则 | 任务执行历史 + mmd + 压缩后 tool 对 | memories + `{{task}}` |

**slave 特记**：不单独一套 yml；共用 Executor snapshot + 同一 `MemoryPromptPlaceholders` / 未来 `MemoryPromptAssembler`。

#### 4.4.5 改动文件（汇总到 §6.7）

| 文件 | 改动 |
|---|---|
| `PlanSolveHandlerImpl.java` | 删 null；可选：slave 完成后 merge tool 摘要回 master messages |
| `ExecutorAgent.java` | 无 pipeline 分支保持 EMPTY 仅用于单测；生产必有 pipeline |
| `PlanningAgent.java` | P2 起改用统一 Assembler，与 Executor 同序 append Skills/L4（过渡） |
| `BaseAgent.appendHistorySummaryBlock` | P3：`tencent_aligned` 时 NoOp |
| `SessionSerialExecutor.java` | P1 新增 |

#### 4.4.6 验收场景

1. Plan 拆 3 子任务并发：每个 slave 的 log 中 `userPersonaChars` / `sessionContextChars` **>0**。
2. 同一 session offload.jsonl **行序完整**、无重复 node_id。
3. 子任务 2 依赖子任务 1 的工具摘要：master messages 合并后或 jsonl 可下钻 refs。
4. `tencent_aligned=true`：system **无** L4 summary 块，30 轮 PlanSolve 仍完成 618 场景。

---

## 5. 分阶段落地

> **各 Phase 架构图、改动效果、对照表**：**§0.2–§0.4**（优先看图）。本节为工期、**MySQL 记忆域退出**与出口摘要。
> **记忆域终态决策**：§1.4 · **逐 Phase 工程清单**：§6 · **PR 切分**：§6.10。

| Phase | 交付 | 出口 | 核心类 | MySQL 记忆域（§1.4.3） | 架构图 |
|---|---|---|---|---|---|
| **P0** | 今天可跑 | MySQL Full 模式 | 无改动 | 六表仍读写（注入真相源） | §0.3 P0 |
| **P1** 2w | jsonl+refs+串行 | jsonl 可解析；slave 注入非空 | OffloadStorage, PlanSolveHandlerImpl | `tool_summary` **主写改 jsonl**；表可停写或异步镜像；**注入仍可读 MySQL（过渡）** | §0.3 P1 |
| **P2** 2w | L1.5+L2+mmd 注入 | 长任务有画布 | MmdInjector, ContextInjectorImpl | **`task_state` 停写**；注入改读 mmd | §0.3 P2 |
| **P3** 1.5w | offload-L3 | 关旧压缩；30 轮不依赖 L4 summary | OffloadL3Compressor, BaseAgent | L4 **仍 hydrate**；aligned 时 **关 summary 注入** | §0.3 P3 |
| **P4** 2.5w | SQLite+Recall | FTS top5；persona/scene 文件化 | SqliteMemoryStore, AutoRecall | **`fact_card` / `scene` / `user_persona` 停写**；注入改 SQLite+文件 | §0.3 P4 |
| **P5** 1w | 灰度 | §19 指标；PlanSolve CI | tencent_aligned flag | **aligned 用户注入不读任何记忆 MySQL 表** | §0.3 P5 |
| **P6** 1–2w | **L4 软退役** | 记忆域 **零 MySQL**；618 零 L4 | History NoOp；停 appendTurn | **`conversation_context_memory` 停写停注入** | §0.3 P6 = §0.1 |

**跨 Phase 不变**：`agent_file_metadata`（AFM）、`chat_message` 等 **产品表** 全程保留，不进记忆 oracle。

---

## 6. 各阶段改动清单

> **用法**：开 PR 前查 **§6.0 总表** → 对应 **§6.1–§6.6** 文件列表 → **§6.9 MySQL 退出检查项** → **§6.10 PR 切分**。

### 6.0 总览：注入读路径 × MySQL 停写（§1.4 工程化）

| Phase | ContextInjector / MemoryReader **读** | Layer 抽取 **写** | L4 hydrate/summary | 记忆 MySQL 表状态 |
|---|---|---|---|---|
| **P0** | 全读 MySQL 六表 | 写 fact/scene/persona/tool/task | 开 | 注入真相源 |
| **P1** | 仍读 MySQL（含 tool_summary） | tool 主写 **jsonl**；MySQL 镜像可选 | 开 | tool **主写迁出** |
| **P2** | task_state → **mmd**；其余仍 MySQL | **停写** task_state | 开 | task_state **停写** |
| **P3** | 同 P2 | 同 P2 | hydrate 开；**aligned 关 summary 注入** | 同 P2 |
| **P4** | persona/scene/recall → **文件+SQLite**；session 仍可读 MySQL tool（未 aligned） | **停写** fact/scene/persona；写 memory.db | 过渡 | L1–L3 **停写** |
| **P5** | **aligned=true：零读记忆 MySQL**；false 回 P0 读路径 | aligned 仅写 AGS+SQLite | aligned 关 summary；hydrate 过渡 | aligned **注入不读** |
| **P6** | 同 P5 aligned | 同 P5 | **停 hydrate/appendTurn** | **记忆域零 MySQL** |

**产品层 MySQL（全程保留）**：`agent_file_metadata`、`chat_message`（可选）、其他非 `agent.memory` 包写的表。

```mermaid
flowchart LR
  P0["P0<br/>MySQL 注入"] --> P1["P1<br/>写 jsonl"]
  P1 --> P2["P2<br/>task_state 停"]
  P2 --> P3["P3<br/>L3 替 L4 压缩"]
  P3 --> P4["P4<br/>core 替 L1–L3"]
  P4 --> P5["P5<br/>aligned 零读 MySQL"]
  P5 --> P6["P6<br/>L4 停 · 终态"]
```

### 6.1 Phase 1 · offload 落盘（优先）

| 文件 | 类型 | 说明 |
|---|---|---|
| `agent/memory/infra/offload/OffloadStorage.java` | **新增** | writeRefMd / appendOffloadEntries / state.json |
| `agent/memory/infra/offload/SessionSerialExecutor.java` | **新增** | per-session 写队列 |
| `agent/memory/infra/offload/impl/OffloadManagerImpl.java` | **修改** | 写 refs+jsonl；**默认停写** `conversation_tool_summary`（或 `@Async` 镜像，见 §7.4.5） |
| `agent/memory/layer/l2/impl/ToolSummaryServiceImpl.java` | **修改** | 从 OffloadManager 调用链 **移除主写**；保留镜像 adapter（可选） |
| `agent/memory/infra/backend/SandboxMemoryBackend.java` | **修改** | 路径 `.memory/context-offload/{agent}/` |
| `agent/memory/dto/OffloadEntry.java` | **修改** | snake_case 字段（附录 A.1） |
| `service/impl/PlanSolveHandlerImpl.java` | **修改** | 删除 slave `setMemoryPipeline(null)` |
| `config/GenieConfig.java` | **修改** | `tencent_aligned`、`offload.data_dir`、`offload.mysql_mirror_enabled` |
| `manager/AgsSandboxManager.java` | **复用** | appendLine / readFile / writeFile |

**MySQL（本 Phase）**：

| 表 | 写 | 读（注入） |
|---|---|---|
| `conversation_tool_summary` | **主写 → jsonl**；表停写或异步镜像 | **仍读**（过渡，至 P5 aligned） |
| 其余记忆表 | 不变 | 不变 |
| L4 | 不变 | 不变 |

**本 Phase 不改**：`ContextInjectorImpl` 读路径、L4、core 抽取、fact/scene/persona。

**验收**：

1. 附录 A schema 解析 `offload-*.jsonl`；`refs/*.md` 与 jsonl `result_ref` 一致。
2. PlanSolve 3 slave：`userPersonaChars` / `sessionContextChars` **>0**（§4.4.6）。
3. 同一 session jsonl **行序完整**、无重复 `node_id`。
4. **DBA**：aligned 未开时，若启用镜像，`tool_summary` 行仅来自异步任务，**不在 think 热路径**。

### 6.2 Phase 2 · 画布

| 文件 | 类型 | 说明 |
|---|---|---|
| `agent/memory/offload/TaskBoundaryJudge.java` | **新增** | L1.5 |
| `agent/memory/offload/CanvasBuilder.java` | **新增** | offload-L2 LLM patch mmd |
| `agent/memory/offload/MmdInjector.java` | **新增** | `<current_task_context>` |
| `agent/memory/injection/impl/ContextInjectorImpl.java` | **修改** | `{{task_state}}` / `<current_task_context>` **改读 mmd**；其余占位符仍 MySQL |
| `agent/memory/injection/MemoryPromptPlaceholders.java` | **修改** | task_state 来源切换 |
| `agent/memory/infra/canvas/MermaidCanvasRendererImpl.java` | **废弃** | 静态 events→MySQL |
| `agent/memory/layer/l2/impl/TaskStateServiceImpl.java` | **废弃** | **停写** `conversation_task_state` |
| `agent/memory/pipeline/extraction/impl/LayerExtractionPipelineImpl.java` | **修改** | 移除 task_state 持久化分支 |

**MySQL（本 Phase）**：

| 表 | 写 | 读（注入） |
|---|---|---|
| `conversation_task_state` | **停写** | **不读**（改 mmd） |
| 其余 | P1 状态 | 仍读 MySQL |

**验收**：

1. `isLongTask=false` 全程无 mmd 文件创建。
2. 618 长任务：`<current_task_context>` 含 Flowchart TD + `node_mapping`。
3. **`conversation_task_state` 无新 INSERT**（集成测试断言或 DB 审计）。
4. `MermaidCanvasRendererImpl` 无新调用。

### 6.3 Phase 3 · offload-L3

| 文件 | 类型 | 说明 |
|---|---|---|
| `agent/memory/offload/OffloadL3Compressor.java` | **新增** | 50/85/95% 三级 |
| `agent/memory/offload/OffloadStateManager.java` | **新增** | fast-path；L1 lock；QUICK-SKIP 状态 |
| `agent/agent/BaseAgent.java` | **修改** | `tencent_aligned` 时 skip `ContextCompressionService` |
| `agent/memory/infra/compression/impl/MemoryCompressorImpl.java` | **修改** | aligned 时 NoOp 或不被调用 |
| `service/impl/ContextCompressionService` 调用链 | **修改** | `tencent_aligned=true` 关闭旧压缩 |
| `agent/memory/history/impl/HistoryMessageInjectorImpl.java` | **修改** | aligned 时 **不注入** L4 summary 块 |

**MySQL（本 Phase）**：表读写与 P2 相同；**行为变化**在 L4 **summary 注入**关闭（hydrate 仍可开）。

**验收**：

1. 20 组 L3 序列与 TS oracle 对拍（§15）。
2. `tencent_aligned=true`：30 轮 tool 密集 **system 无** L4 summary 块仍可完成。
3. `compress_level_distribution` 仅 offload-L3 有值；旧压缩计数为 0。

### 6.4 Phase 4 · core + SQLite

| 文件 | 类型 | 说明 |
|---|---|---|
| `agent/memory/core/store/SqliteMemoryStore.java` | **新增** | FTS5；`upsertL0` |
| `agent/memory/core/recall/AutoRecall.java` | **新增** | `provider=none` → keyword FTS |
| `agent/memory/core/l0/L0Recorder.java` | **新增** | agent_end 编排双写 |
| `agent/memory/core/l0/L0JsonlWriter.java` | **新增** | `conversations/YYYY-MM-DD.jsonl`（§7.4.11） |
| `agent/memory/core/checkpoint/CheckpointManager.java` | **新增** | runner/pipeline 双命名空间（§7.4.12） |
| `agent/memory/core/scene/SceneBlockStore.java` | **新增** | scene_blocks + scene_index.json |
| `agent/memory/core/persona/PersonaFileStore.java` | **新增** | persona.md 读写 |
| `agent/memory/read/impl/MemoryReaderImpl.java` | **修改** | stable/dynamic 拆分；读文件+SQLite |
| `agent/memory/injection/impl/ContextInjectorImpl.java` | **修改** | persona/scene/recall **改文件+FTS**；session_context 仍可读 MySQL tool（未 aligned） |
| `pipeline/extraction/impl/LayerExtractionPipelineImpl.java` | **修改** | 写 SQLite+文件；**移除 MySQL L1–L3 写** |
| `layer/l1/impl/FactExtractorImpl.java` | **修改** | 停写 `fact_card` → `l1_records` |
| `layer/l1/impl/FactCardServiceImpl.java` | **废弃/NoOp** | 注入侧不再读 |
| `layer/l2/impl/SceneExtractorImpl.java` | **修改** | 停写 `scene` → scene_blocks |
| `layer/l3/impl/PersonaGeneratorImpl.java` | **修改** | 停写 `user_persona` → persona.md |
| `layer/l3/impl/UserPersonaServiceImpl.java` | **废弃/NoOp** | 注入侧不再读 |
| `pom.xml` / `build.gradle` | **修改** | 增加 `sqlite-jdbc`（**非**云 SQLite 服务 · §7.4.4b） |

**MySQL（本 Phase）**：

| 表 | 写 | 读（注入） |
|---|---|---|
| `fact_card` / `scene` / `user_persona` | **停写** | **改 SQLite+文件** |
| `tool_summary` | P1 状态 | 未 aligned 仍可读 |
| L4 | 过渡 | hydrate +（未 aligned 可 summary） |

**迁移（§13.4）**：批处理 `fact_card` → `l1_records`；scene/persona 导出到 AGS；**不要求** MySQL 表物理 DROP。

**验收**：

1. FTS top5 与 TS oracle 对拍。
2. 第二 session：`<relevant-memories>` 含 episodic/instruction，**不读** `fact_card`。
3. `persona.md` / `scene_index.json` 存在且注入 chars>0。
4. **`fact_card` / `scene` / `user_persona` 无新 INSERT**。
5. **L0 双写**：同一 finishTurn，JSONL 行数 = SQLite 新增 l0 行数（抽样）。

### 6.5 Phase 5 · 灰度

| 项 | 说明 |
|---|---|
| `GenieConfig` / Feature flag | `agent.memory.tencent_aligned` 按 userId 5%→100% |
| `ContextInjectorImpl` | **aligned 分支**：session_context 读 **jsonl tail**，**零读**记忆 MySQL 表 |
| `MemoryReclaimer` + `MemoryCleaner` | retention GC（§7.4.13） |
| `SessionRegistry.java` | LRU 20（§9.7） |
| CI | `PlanSolveMemoryIT`（§4.4.6）；MySQL 零读断言 |
| 回滚 | `tencent_aligned=false` 恢复 P0 读 MySQL（§18） |
| 监控 | §19 六项 + §17 指标 |

**MySQL（本 Phase）**：

| 条件 | 记忆 MySQL |
|---|---|
| `tencent_aligned=true` | **注入路径零读**（六表均不进入 ContextInjector） |
| `tencent_aligned=false` | 回退 P0–P3 读路径（L4 summary 可开） |

**验收**：对齐 oracle 6 项（§15）+ PlanSolve 并发 + **aligned 用户 DB 审计无记忆表 SELECT 进注入**。

### 6.6 Phase 6 · L4 退役（过渡结束后）

| 文件 | 类型 | 说明 |
|---|---|---|
| `history/HistoryHydratorImpl.java` | 修改/NoOp | 新会话不再 hydrate L4 进 messages |
| `history/impl/HistoryTurnAppenderImpl.java` | 停写 | 停止 `appendTurn` |
| `history/impl/ContextMemoryRepositoryImpl.java` | 修改 | 新 conversationId **拒绝写** L4 |
| `BaseAgent.appendHistorySummaryBlock` | **删除** | 不再向 system 追加 summary |
| `ReactHandlerImpl` / `PlanSolveHandlerImpl` | 修改 | 收尾去掉 `appendTurn()` / 可选去掉 `hydrate()` |
| `MemoryPipelineImpl` | 修改 | Full 模式不再依赖 `context_memory.enabled` 做 L4 |
| `conversation_context_memory` 表 | 归档 | 可选只读保留历史；**新会话不写** |

**MySQL（本 Phase）**：

| 表 | 终态 |
|---|---|
| 六表记忆域 | **P6 起：记忆链路零依赖**（§1.4） |
| AFM / chat | **保留** |

**前置门禁**（缺一不可）：

1. P3 offload-L3 + P4 recall **验收通过**。
2. P5 `tencent_aligned` **全量 2 周**无 L4 依赖告警（§21 #6）。
3. 618 E2E **零** `<conversation_summary>` 块完成。

**验收**：新 session **无** L4 INSERT；30 轮 618 **零 L4**；记忆域代码路径 **无** 六表 Repository 调用。

### 6.7 PlanSolve 专清单（§4.4 索引）

| 文件 | Phase | 说明 |
|---|---|---|
| `PlanSolveHandlerImpl.java` | P1 | 删 `setMemoryPipeline(null)` |
| `SessionSerialExecutor.java` | P1 | 记忆写串行 |
| `PlanningAgent.java` / `ExecutorAgent.java` | P2 | 统一 Prompt 组装 |
| `BaseAgent.java` | P3 | L4 summary NoOp when aligned |
| 集成测试 `PlanSolveMemoryIT` | P5 | 并发 slave 注入 + jsonl 序 + MySQL 零读（aligned） |

### 6.8 配置增量（YAML）

```yaml
autobots:
  autoagent:
    agent:
      memory:
        tencent_aligned: false
        offload:
          data_dir: ".memory/context-offload"
          mysql_mirror_enabled: false   # P1：true 仅运维镜像，注入不得读
        core:
          data_dir: ".memory/memory-tdai"
          l0:
            jsonl_enabled: true          # conversations/ 双写
          checkpoint:
            file: ".metadata/checkpoint.json"
          retention:
            l0l1_retention_days: 0       # 0=不删；<3 强制当 0
        offload:
          retention_days: 0              # MemoryReclaimer
          default_system_overhead_ratio: 0.12
          l3_token_count_mode: tiktoken  # tiktoken | heuristic
          l3_tiktoken_encoding: cl100k_base
          embedding:
            provider: none
    context_memory:
      enabled: true              # 过渡 P1–P5；P6 起 false
      inject_summary_block: true # tencent_aligned=true 时 false（§2.3）
```

完整项附录 D；向量库附录 H（非优先）。

### 6.9 MySQL 记忆域退出 · 逐 Phase 检查清单（DBA / Code Review）

| # | Phase | 检查项 | 通过标准 |
|---|---|---|---|
| 1 | P1 | OffloadManager 主写 jsonl | 热路径无同步 `tool_summary` INSERT |
| 2 | P1 | ContextInjector 未提前切读 | 未 aligned 时 session_context 仍可用（MySQL 或 jsonl 二选一，P5 前允许 MySQL） |
| 3 | P2 | task_state 停写 | 7 天无新行；注入来自 mmd |
| 4 | P4 | L1–L3 停写 | fact/scene/persona 无新 INSERT |
| 5 | P4 | 注入读 SQLite+文件 | 集成测试 mock MySQL Layer Service **零调用** |
| 5b | P4 | **L0 双写一致** | JSONL 与 SQLite 同轮消息 id 对齐 |
| 6 | P5 | aligned 零读 | APM/SQL 审计：aligned user 无记忆表 SELECT 进 `ContextInjectorImpl` |
| 6b | P5 | Reclaimer 默认不删 | retention=0 时 GC **no-op**；配置变更单才能 <3 天 |
| 7 | P6 | L4 停写 | 新 conversation 无 `conversation_context_memory` INSERT |
| 8 | P6 | 终态对照 §1.4.2 | 八表状态与文档一致；AFM/chat 仍可用 |

**物理表处置（建议）**：P6 后记忆六表 **保留空表或归档**，不强制 DROP；避免误伤报表与回滚。若 DBA 要求 DROP，须在 P6 全量 1 月后单独变更单。

### 6.10 PR 切分建议（可并行度）

| PR | Phase | 范围 | 依赖 | 预估 |
|---|---|---|---|---|
| **PR-1a** | P1 | OffloadStorage + OffloadEntry + SandboxMemoryBackend | — | 3d |
| **PR-1b** | P1 | OffloadManagerImpl 三写 + 停写 tool_summary | PR-1a | 3d |
| **PR-1c** | P1 | SessionSerialExecutor + PlanSolveHandlerImpl | PR-1b | 2d |
| **PR-2a** | P2 | TaskBoundaryJudge + CanvasBuilder + SessionRegistry 骨架 | PR-1b | 4d |
| **PR-2b** | P2 | MmdInjector + MmdFingerprintUpdater + ContextInjector task_state | PR-2a | 3d |
| **PR-3a** | P3 | OffloadL3Compressor + OffloadStateManager（含 L1 lock、QUICK-SKIP） | PR-1b | 4d |
| **PR-3b** | P3 | 关 ContextCompression + L4 summary NoOp | PR-3a | 2d |
| **PR-4a** | P4 | SqliteMemoryStore + sqlite-jdbc | — | 4d |
| **PR-4b** | P4 | AutoRecall + L0 双写 + CheckpointManager + MemoryReader | PR-4a | 5d |
| **PR-4c** | P4 | Persona/Scene 文件化 + Layer 停写 MySQL + fact 迁移 | PR-4b | 5d |
| **PR-5** | P5 | tencent_aligned + SessionRegistry + Reclaimer + PlanSolveMemoryIT | PR-4c, PR-3b | 4d |
| **PR-6** | P6 | L4 退役全套 + `context_memory.enabled=false` 默认 | PR-5 全量 2w | 5d |

**合并策略**：每 PR 须带 Phase 验收子集（§6.1–§6.6）；**禁止**单 PR 跨 Phase 改 MySQL 读写的「半对齐」状态无 flag 保护。

---

## 7. 对齐红线与术语（验收用）

### 7.1 对齐红线

| 项 | 要求 |
|---|---|
| 三形态 | refs + jsonl +（长任务）mmd |
| L1.5 | isLongTask=false 不建画布 |
| L3 | 50/85/95% |
| core | persona / episodic / instruction |
| jsonl | snake_case（附录 A） |
| **core-L0** | **JSONL + SQLite 双写**（§7.4.11） |
| **checkpoint** | runner / pipeline **双命名空间**（§7.4.12） |
| **session 热态** | SessionRegistry **LRU 20**（§9.7） |

### 7.2 术语速查

| 术语 | 含义 |
|---|---|
| 三形态 | tool_call → refs + jsonl + mmd 节点 |
| 无限画布 | 磁盘存全量 mmd；窗口只注入活跃任务 |
| stable/dynamic | persona/scene→system；memories→user |
| episodic | core-L1 事件句（≠ events.jsonl） |

向量库 / TCVDB：**非 V1**，附录 H。

---
## 8. 核心机制深读（腾讯参考 · 选读）

> ⚠️ **选读章**：日常编码以 **§1–§6** 为准。本章解释腾讯机制的 WHY；Prompt/字段见附录。
> **架构总图与 Crispix 对照**见 **§0.0**（文档开头优先阅读）。
>
> Crispix 要对齐的不只是「几个 API 和常量」，而是腾讯记忆系统里**最突出、也最有实验收益**的一套机制组合。
> 下面六项——**无限画布、Mermaid 图结构、任务状态、四层找回、分层记忆抽取、事件记忆（episodic）**——缺任何一项，公开实验区间里的 token 节省与任务完成率 uplift 都会显著打折（见 §8.7）。
>
> **与后续章节的分工**：本章回答「是什么、为什么有效、机制如何协同」；§11–§12 回答「行为契约与实现对齐点」；附录回答「字段/Prompt/常量」。

### 8.0 六大机制如何拼在一起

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

---

### 8.1 无限画布 = 上下文卸载 × 图结构

#### 6.1.1 腾讯的核心公式

腾讯在公开材料里把短期记忆压缩总结为：

**短期记忆压缩 = Context Offload（上下文卸载）+ Mermaid Infinite Canvas（无限画布）**

这不是两个独立功能，而是**同一问题的两个互补面**：

| 面 | 解决什么 | 单独做的效果（腾讯消融实验） |
|---|---|---|
| **只做卸载** | 工具原文太长，撑爆窗口 | 省 ~15% token，任务通过率 +~5% |
| **卸载 + 画布** | 卸载后只剩线性摘要，**丢结构** | 省 **31–33%** token，SWEbench 完成率 **58.4%→64.2%** |

**结论**：卸载让上下文变轻；画布让变轻之后的信息**仍然可导航**。两者缺一，长任务后半段要么仍然爆窗，要么「记得做过什么但不知道现在在哪」。

#### 6.1.2 一次工具调用的「三形态」——记忆的最小原子

腾讯不把工具结果当成「一条消息」，而是拆成**三种形态、三个位置**（`storage.ts` + `flushL1`）：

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

Crispix 现状断裂点：只写了 MySQL 200 字符 preview（半个 L1），**L0 没落盘、L2 没有 LLM 维护的画布**——对齐 Phase 1–2 的核心就是把三写接起来。

#### 6.1.3 「无限画布」的真意：上下文之外仍可见、可定位、可恢复

**无限 ≠ 上下文无限大**。它的意思是：信息可以移出有限窗口，但**仍有指针、仍有图、仍能秒级展开**。

```mermaid
flowchart TB
  subgraph CTX["LLM 上下文窗口（有限）"]
    SYS["system prompt 稳定前缀"]
    MMD["<current_task_context><br/>活跃任务一张 mmd · ~几百 token"]
    REC["<relevant-memories><br/>当轮召回 · 易变"]
    MSG["最近 N 轮消息<br/>工具结果已被 L3 替换成指针"]
  end

  subgraph DISK["沙箱磁盘（可视为无限）"]
    ALL_MMD["mmds/*.mmd<br/>每个长任务一张"]
    ALL_OFF["offload-*.jsonl<br/>全部工具摘要+score"]
    ALL_REF["refs/*.md<br/>全部原文"]
  end

  MMD -->|"node_id / tool_call_id"| ALL_OFF
  ALL_OFF -->|"result_ref"| ALL_REF
  ALL_MMD -->|"切任务时折叠成 metadata<br/>aggressive 删消息后历史 mmd 补偿"| CTX

  classDef hot fill:#fef3c7,stroke:#f59e0b;
  classDef cold fill:#e0e7ff,stroke:#6366f1;
  class SYS,MMD,REC,MSG hot;
  class ALL_MMD,ALL_OFF,ALL_REF cold;
```

- **平时**：上下文里只有**活跃任务那一张**画布 + 少量摘要指针；
- **切换任务**：旧画布折叠成 metadata（taskGoal + 状态 + 文件路径），不占正文；
- **需要细节**：`node_id → offload.jsonl → refs/` 四层渐进展开（§8.4）；
- **删了正文**：offload-L3 aggressive 删消息后，**历史画布补偿**注入精简版 mmd，方向感不丢。

这就是腾讯说的「折叠不是丢弃」。

#### 6.1.4 画布由 LLM 增量维护，不是确定性渲染

v5/Crispix 曾设想 `replay(events) → canvas.mmd` 的**确定性渲染**——腾讯**不是**这条路。

腾讯 offload-L2 是小模型 LLM 做**认知聚合**（`CanvasBuilder` / `runL2WithBackend`）：

- 连续 5 次 `read_file` → 合成一个宏观节点（**弹性聚合**）；
- 走不通的方案 → `status: blocked` 警示节点（**认知墓碑**）；
- 更新方式：`replace_blocks` 行号 patch（频繁微调）或 `write` 全量（大改）；
- 硬约束：**每个新 `tool_call_id` 必须在 `node_mapping` 里有归宿**。

确定性渲染做不到「弹性聚合」和「认知墓碑」——这正是画布相对线性摘要多出来的 ~15–18 个百分点收益来源。Crispix `MermaidCanvasRendererImpl` **基线弃用**。

---

### 8.2 Mermaid 图结构：短期记忆的「认知地图」

无限画布在工程上落地为 **Mermaid Flowchart TD**——不是装饰，而是 Agent 的**任务拓扑认知地图**。

#### 6.2.1 为什么是 Flowchart，不是 StateDiagram

腾讯在 L2 prompt 里明确要求 `flowchart TD`，实验对比 StateDiagram——**Flowchart 效果好 ~15%**。

原因：Agent 的执行不是严格状态机，而是**并行分支 + 回退 + 交叉引用**的探索过程：

```mermaid
flowchart TD
  N1["搜港大学费<br/>status: done"] --> N4["精确学费确认<br/>status: done"]
  N2["搜港中文学费<br/>status: done"] --> N4
  N3["搜港科大学费<br/>status: done"] --> N4
  N4 --> N5["汇总对比表<br/>status: doing"]
  N1 -.->|"参考"| N6["blocked: 某 API 限流<br/>认知墓碑"]
```

线性摘要只能表达「做过 A、B、C」，**表达不了**「三校并行 → 汇总」的拓扑，也表达不了「死胡同要绕开」（`blocked` 节点）。

#### 6.2.2 节点语义与图更新模式

**标准节点格式**（L2 prompt 工程底线）：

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

**node_mapping**：每个 `tool_call_id` 必须映射到一个 Node ID（**一对多**：多个 tool call 可进同一宏观节点）。这是「全员归宿」的语义来源——靠 prompt 约束 + `wait` 120s 重试 + 众数兜底，**不是**代码硬抛错。

#### 6.2.3 电商长任务示例（618 主图）

```mermaid
flowchart TD
  META["taskGoal: 天猫618主图方案<br/>progress: 65%"]
  N1["002-N1: 竞品调研<br/>status: done<br/>summary: 价带39-89，暖色为主"] --> N3
  N2["002-N2: 尺寸规范确认<br/>status: done<br/>summary: 800x800 JPG"] --> N3
  N3["002-N3: 主图 v3 定稿<br/>status: doing"] --> N4
  N4["002-N4: 合规校验<br/>status: todo"]
  N5["002-N5: blocked API限流<br/>status: blocked"]
  N1 -.-> N5
  META ~~~ N1
```

Agent 每轮在 `<current_task_context>` 里看到这张图的**当前快照**；`doing` 节点是近期焦点（允许与下方未汇总 tool use 有延迟）。

---

### 8.3 任务状态机制：门神、边界游标与折叠/恢复

任务状态是腾讯短期记忆里**最容易被低估、也最影响体验**的一环。它由三部分组成：

```mermaid
flowchart LR
  A["offload-L1.5 门神<br/>TaskBoundaryJudge"] --> B["PluginState 游标<br/>activeMmd / boundary"]
  B --> C["MMD 注入生命周期<br/>l15Settled + 覆盖式注入"]
  classDef core fill:#fef2f2,stroke:#ef4444;
  class A,B,C core;
```

#### 6.3.1 两类「遗忘」与任务状态的职责

| 遗忘类型 | 典型表现 | 谁负责 |
|---|---|---|
| **任务中遗忘** | 618 主图做到第 15 轮，忘了前面确认的尺寸规范、重复搜竞品 | 短期：画布 + 卸载 + offload-L3 |
| **任务间遗忘** | 老客户第二次来，不记得品牌色和输出规范 | 长期：persona/episodic/instruction + 召回 |

**任务状态机制**专门解决**任务中**的结构与进度——「当前在哪个长任务、做到哪一步、要不要新开一张图」。

#### 6.3.2 L1.5 任务生命周期门神

每轮新用户消息进入时，小模型交叉读**三源**（`l15-prompt.ts`）：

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

**`isLongTask` 是最关键的闸门**（v6 初版曾漏写）：

| isLongTask | 含义 | 系统行为 |
|---|---|---|
| **false** | 闲聊、单轮问答、简单查一句 | **永不建画布**；全程只有 L0 原文 + L1 摘要两层 |
| **true** | 多步工程（调研→分析→出图→合规） | 创建或续写 `.mmd`；offload-L2 开始把 offload 条目归入节点 |

没有这闸门，系统会误以为「每条工具调用最终都会进某张画布」——实际上大量会话根本不需要画布。

#### 6.3.3 五字段 → 任务状态转移

```mermaid
stateDiagram-v2
  [*] --> Idle: 无活跃任务
  Idle --> ActiveLong: isLongTask=true 且 newTaskLabel
  Idle --> ActiveCont: isContinuation=true
  ActiveLong --> ActiveLong: taskCompleted=false 延续
  ActiveCont --> ActiveCont: taskCompleted=false 延续
  ActiveLong --> Idle: taskCompleted=true 且 !isLongTask
  ActiveCont --> Idle: 任务完成
  ActiveLong --> ActiveCont: taskCompleted=true 且 isContinuation
  note right of Idle: 闲聊/短任务\n不建 mmd
  note right of ActiveLong: activeMmdFile 指向\n001-xxx.mmd
```

应用规则（`handleTaskTransition`）：

1. **延续旧任务** → 重新激活 `continuationMmdFile`；
2. **新长任务** → `createNewMmd(newTaskLabel)`，空壳旧 mmd（≤3 行且无元数据）可删；
3. **短任务/完工** → `activeMmd = null`，flush 残留 summarized 条目进旧画布后收口；
4. 每次成功判定 → `pushBoundary({startIndex, result:"long"|"short", targetMmd})`。

**`boundary.startIndex`** 是任务游标：offload-L2 **只消费**此下标之后、`node_id=null` 的 offload 条目，**避免把上一个任务的工具调用画进新画布**。

#### 6.3.4 PluginState 与画布注入生命周期

`state.json` 里与任务状态直接相关的字段：

| 字段 | 语义 | 对 Agent 的意义 |
|---|---|---|
| `activeMmdFile` | 当前活跃 `.mmd` 文件名 | 决定注入哪张图 |
| `activeMmdId` | 任务标签 | 人类可读标识 |
| `mmdCounter` | 新任务序号 | `003-xxx.mmd` 前缀 |
| `lastL2TriggerTime` | 上次 L2 成功时间 | 300s 超时触发 |
| `lastOffloadedToolCallId` | L3 游标 | 压缩进度 |

**注意**：`l15Boundaries`（边界历史）是**内存态、切会话清空**——腾讯接受「重启后边界丢一段」；Crispix 基线同样接受。

任务状态最终体现在 LLM **每轮看到的** `<current_task_context>` 块：

```mermaid
sequenceDiagram
  participant U as 用户新消息
  participant L15 as L1.5 门神
  participant L2 as offload-L2 画布
  participant INJ as MmdInjector
  participant LLM

  U->>L15: before_agent_start
  Note over L15: l15Settled=false<br/>保留上一轮画布注入
  L15->>L15: 判定 TaskJudgment
  L15->>L2: 可能切换 activeMmd / flush 边界
  L15->>INJ: l15Settled=true, injectionReady=true

  Note over INJ: think() 前
  INJ->>INJ: removeMmdMessages（删旧 _mmdContextMessage）
  INJ->>LLM: 插入唯一一条新画布消息（覆盖式）
  Note over LLM: 全局只有一条活跃画布<br/>L3 压缩跳过此标记
```

**用户体验映射**：

| 场景 | 任务状态机制的表现 |
|---|---|
| 用户：「继续刚才的 618 主图」 | L1.5 判 `isContinuation=true` → 打开 `002-618主图.mmd` → 看到卡在「合规校验」doing 节点 |
| 用户插一句：「先帮我看详情页竞品」 | 主任务画布折叠；详情页若是短任务则不建画布 |
| 用户：「回到主图」 | metadata / availableMmds → 秒级重激活 → 接着 doing 节点做 |

---

### 8.4 层次化注意力与四层找回

腾讯把 Agent 使用短期记忆的方式总结为**三层注意力**；配合存储形态，实际是**四层渐进下钻**。

#### 6.4.1 注入侧：三层注意力

```mermaid
flowchart TB
  L1["① 鸟瞰 Overview<br/>任务级 metadata<br/>做过哪些任务、什么状态、文件路径"] --> L2
  L2["② 聚焦 Focus<br/>活跃任务 MMD 画布<br/>结构 + 进度 + doing 焦点"] --> L3
  L3["③ 下钻 Drill-down<br/>node_id → offload.jsonl → refs 原文<br/>需要细节时才走"]

  classDef o fill:#f0f9ff,stroke:#0284c7;
  class L1,L2,L3 o;
```

| 层 | 注入载体 | 典型 token | 变化频率 |
|---|---|---|---|
| Overview | 历史任务 metadata、availableMmds 摘要 | 低 | 任务切换时变 |
| Focus | `<current_task_context>` 内 mmd 全文 | 中（预算 4000 字符 / 20% 窗） | 每轮 L2 更新 |
| Drill-down | 不主动注入；模型持 pointer 自行 read | 按需 | 按需 |

**与长期记忆召回的分工**：`<relevant-memories>` 块必须标注**「不代表当前任务进程，仅作参考」**——召回是按语义相似度捞的，可能混进几个月前的旧决定；**当前进程的唯一权威是画布**。

#### 6.4.2 存储侧：四层找回路径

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

**设计意图**：MMD 节点自带 summary，**大多数情况不用下钻**——避免两个极端：

- 全塞上下文 → 窗口腐烂；
- 压太狠 → 反复重调工具（腾讯用 score + 指针 + 画布防这个）。

#### 6.4.3 offload-L3 压缩与找回的协同

三级压缩不是「删完就忘」，而是**删正文、留指针、补画布**：

```mermaid
flowchart TB
  subgraph mild["mild ≥50%"]
    M1["用 L1 摘要替换 tool_result 正文<br/>消息还在，只换内容"]
    M2["offloaded=true 记入 confirmed"]
  end
  subgraph agg["aggressive ≥85%"]
    A1["one-shot 删最旧整条消息"]
    A2["历史画布补偿 _mmdInjection"]
  end
  subgraph emg["emergency ≥95%"]
    E1["头部删 → 尾部分组删 → 原地截断"]
  end

  mild --> agg --> emg
  agg --> COMP["buildHistoryMmdInjection<br/>meta-only 退化"]
  COMP --> INJ["注入历史任务精简 mmd"]
```

任何级别都留指针行：`[已卸载] web_search → node_id=…（可取回 result_ref）`——**死指针零容忍**（验收指标 `memory_dangling_pointer_count = 0`）。

---

### 8.5 分层记忆抽取：L0→L3 金字塔与情境切分

长期记忆是**跨会话**的另一套子系统（`src/core/`），与短期 offload **目录分离、调度分离**（§7）。

#### 6.5.1 金字塔总览：写入路径 vs 读取路径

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
    L0 --> TOOL["tdai_conversation_search<br/>按需搜原文"]
    L1R --> TOOL2["tdai_memory_search<br/>按需搜结构化记忆"]
  end

  classDef w fill:#ecfdf5,stroke:#10b981;
  classDef r fill:#eff6ff,stroke:#3b82f6;
  class L0,L1E,L1R,L2S,L3P w;
  class INJ_S,INJ_D,TOOL,TOOL2 r;
```

| 层 | 存什么 | 典型内容 | 怎么进 LLM |
|---|---|---|---|
| **L0** | 对话原文 | 用户/助手每句话 | 一般不注入；`conversation_search` 按需 |
| **L1** | 结构化记忆 | 偏好、事件、规则 | 语义召回 → `<relevant-memories>` |
| **L2** | 场景块 | 「我和卖家做 618 主图」的完整经过 | 导航索引 + `read_file` 读全文 |
| **L3** | 用户画像 | 身份、习惯、长期稳定指令 | `<user-persona>` 每 session 注入 |

#### 6.5.2 情境切分（Scene Segmentation）——抽取的第一道门

core-L1 **不是**「从对话里随便摘句子」，而是先切**情境**（`l1-extraction.ts` 任务一）：

```
命名规则："我（AI）在和 xxx（用户身份）做 xxx（目标活动）"
         约 30–50 字，单句，全局唯一
切换条件：明确换话题 / 意图转变 / 独立新目标
```

```mermaid
flowchart LR
  MSG["待提取的新消息<br/>msg_101..msg_120"] --> SEG["情境切分"]
  SEG --> S1["情境 A：我和天猫卖家做 618 主图<br/>msg_101-115"]
  SEG --> S2["情境 B：我和同一卖家聊物流模板<br/>msg_116-120"]
  S1 --> M1["memories: persona/episodic/instruction"]
  S2 --> M2["memories: …"]
```

**为什么先切情境**：记忆检索和场景导航都按 `scene_name` 分组——没有切分，L1 记忆会混成一锅，召回精度下降，L2 场景块也无法对齐。

#### 6.5.3 三类记忆与 priority 丢弃——抽取效果的「质量控制」

| type | 定义 | 典型例子 | priority 档次 | **低于阈值直接丢弃** |
|---|---|---|---|---|
| **persona** | 稳定属性、偏好、习惯 | 「卖家主做天猫、偏好暖色调」 | 80–100 核心；50–70 一般 | **<50 丢弃** |
| **episodic** | 客观事件、决定、计划 | 「2026-06-02 确认了主图方案 v3」 | 80–100 重要；60–70 一般 | **<60 丢弃** |
| **instruction** | 对 AI 的长期行为规则 | 「以后出图必须带尺寸标注」 | **-1 死命令**；90–100 核心；70–80 重要 | **<70 丢弃** |

**`-1` 死命令**：用户说「以后别再加尺寸标注了」时，抽取器产出 priority=-1 的删除指令 → 写入侧软删冲突条目——记忆系统支持**更新与遗忘**，不是只增不减。

#### 6.5.4 抽取节奏：warmup + idle + 只降不升

```mermaid
gantt
  title 长期记忆 Pipeline 节奏（新 session 示例）
  dateFormat X
  axisFormat %s

  section core-L1 抽取
  第1轮阈值1     :a1, 0, 1
  第2轮阈值2     :a2, 1, 2
  第4轮阈值4     :a3, 2, 4
  稳态每5轮      :a4, 4, 10
  idle 600s 收口 :a5, 6, 7

  section core-L2 场景
  L1后延迟10s    :b1, 5, 6
  定时900-3600s  :b2, 6, 10

  section core-L3 画像
  首场景落地     :c1, 7, 8
  每50条新记忆   :c2, 8, 10
```

| 机制 | 作用 | 对「抽取效果」的影响 |
|---|---|---|
| **warmup 1→2→4→5** | 新 session 前几轮就出记忆 | 第二次对话就能召回，不用等 5 轮 |
| **idle 600s** | 用户切走再回来前强制收口 | 减少「半轮对话没抽完」的遗漏 |
| **L2 只降不升定时器** | 900–3600s 内必跑场景归纳 | 冷 session 也有场景块可读 |
| **dedup** | 写入前 LLM 去重合并 | 避免「品牌色」重复 10 条污染召回 |
| **maxMemoriesPerSession=20** | 单次抽取上限 | 防 burst 写入撑爆 FTS |

#### 6.5.5 召回注入：为什么分「稳定块 / 易变块」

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

若把召回、画布、工具指南**混在一个块**里注入，只要 `<relevant-memories>` 变（几乎每轮都变），前面可 cache 的 persona/场景也会被判为「新内容」——这是纯工程收益点，腾讯在 `auto-recall.ts` 里明确拆分。

---

### 8.6 事件记忆（episodic）与三类记忆的设计逻辑

#### 6.6.1 「事件记忆」在腾讯体系里指什么

中文语境里「事件记忆」容易和 Crispix 的 `events.jsonl` 混淆——**腾讯长期记忆里的 episodic 不是事件流**。

| 概念 | 腾讯实现 | Crispix 现状 | v7 基线 |
|---|---|---|---|
| **episodic 记忆** | `l1_records.type=episodic`，一句完整事件陈述 | 部分落在 `fact_card` | 迁入 SQLite L1，句式对齐 |
| **L0 对话原文** | **`conversations/*.jsonl` + `l0_conversations`** 双写 | 无对等 | P4 双写对齐 | §7.4.11 |
| **events.jsonl** | **不存在** | artifact/tool 事件 | 仅保留 artifact 恢复 |

**episodic 的句式硬约束**（`l1-extraction.ts`）：

> 「用户（姓名）在 [绝对时间] 于 [地点] [做了某事（可含起因、经过、结果）]」

必须是**独立完整**的——跳出当前对话也能看懂；纯主观感受、AI 自身输出、一次性「这次帮我翻译」都不抽。

#### 6.6.2 三类记忆如何分工（电商设计场景）

```mermaid
mindmap
  root((长期记忆 L1))
    persona
      天猫渠道卖家
      偏好暖色简约风
      习惯先确认方案再执行
    episodic
      2026-06-02 确认主图 v3
      2026-06-15 竞品调研结论价带 39-89
    instruction
      priority -1 死命令
      出图必须带尺寸标注
      主图 800x800 JPG
```

| 用户说的话 | 应抽类型 | 为什么不抽错 |
|---|---|---|
| 「我是做天猫手机壳的」 | persona | 稳定身份 |
| 「这版主图定稿了，就用 v3」 | episodic | 带时间的事件 |
| 「以后每次都要先给我两个方向选」 | instruction | 「以后」= 长期规则 |
| 「这次帮我改成红色」 | **不抽** | 一次性操作 |
| 「算了，以后别加角标了」 | instruction, **priority=-1** | 撤销旧规则 |

#### 6.6.3 L2 场景块：episodic 的「文件夹」

多条 episodic + 对话上下文被 core-L2 归纳进 `scene_blocks/618主图方案.md`，索引里只暴露**路径 + 摘要 + 热度**：

```
## 可用场景（scene-navigation 注入）
- /path/to/scene_blocks/618主图方案.md  🔥🔥  （3 条记忆，更新 2026-06-15）
- /path/to/scene_blocks/物流模板咨询.md  🔥   （1 条记忆）
```

LLM 判断需要细节 → `read_file` 读场景全文——**渐进式披露**，与短期记忆的四层找回同构。

#### 6.6.4 L3 画像：从场景里「长出来」的 stable 块

Persona 不是每轮从对话硬抽，而是**场景积累到阈值**后由 LLM 综合生成（四类触发：显式请求 / 冷启动 / 首场景 / ≥50 条新记忆）：

```
persona.md 示例（注入 <user-persona>）：
电商设计师，专做天猫/京东主图，5 年经验。
工作习惯：先确认方案再执行；偏好给 2–3 个方向供选择。
沟通风格：直接、结构化。
```

**晋升逻辑**：多次被召回的 instruction（`recentHitCount ≥ 5`）可合并进 persona 正文，从动态召回池移除——减少 `<relevant-memories>` 与 `<user-persona>` 重复注入。

---

### 8.7 抽取效果与质量保障

#### 6.7.1 公开实验收益区间（应对标的目标）

| 维度 | 基线 | 卸载+画布后 | 来源 |
|---|---|---|---|
| 长任务 token | 随轮次线性涨 | 省 **31–33%**（SWEbench）；WideSearch 最高 **61%** | 腾讯公开实验 |
| 长任务完成率 | — | SWEbench **58.4%→64.2%**；Toolathlon **20%→35%** | 同上 |
| 跨会话个性化 | PersonaMem **48%** | **76%**（+59% 相对） | 长期记忆接入后 |
| 消融：只卸载不画布 | 省 ~15% token，+~5% | — | 证明画布不可省 |

Crispix 场景更收敛（电商设计、事实型信息占比高），理论上卸载收益和 episodic/instruction 召回收益**不应低于**上述区间——但**必须用同一套机制**，否则数字不可比。

#### 6.7.2 质量保障：三条不变式

```mermaid
flowchart TB
  subgraph INV["三条不变式"]
    I1["I1 稳定块不丢<br/>persona / scene-nav / 工具指南<br/>每轮进 system · L3 不碰"]
    I2["I2 卸载必留指针<br/>refs 在则 result_ref 必有效<br/>dangling_pointer_count = 0"]
    I3["I3 幂等去重<br/>同工具+同参数 → 返回缓存 ref<br/>防重复 image_gen 等"]
  end

  subgraph MON["监控指标"]
    M1["memory_ref_write_success_rate"]
    M2["compress_level_distribution"]
    M3["canvas_inject_tokens / node_count"]
    M4["retrieval_budget_exceeded_count"]
  end

  INV --> MON
```

#### 6.7.3 Crispix 要对齐的「体验验收场景」

| # | 场景 | 机制组合 | 通过标准 |
|---|---|---|---|
| 1 | 618 主图做 30 轮 | 三形态 + 画布 + L3 | 尺寸/卖点仍可从 instruction/episodic 或画布节点看到；token 不线性爆炸 |
| 2 | 做到一半切去详情页再回来 | L1.5 延续 + metadata | 「回到主图」秒级接到 doing 节点，不重新搜竞品 |
| 3 | 老客户第二周来做新品 | L3 persona + L1 召回 | 品牌色/输出规范自动进 stable/dynamic 块，不重问 |
| 4 | 用户问「为什么这张不对」 | refs 下钻 + blocked 节点 | 能指到具体 tool_call 原文或画布上的失败节点 |
| 5 | 并发 Plan 多子任务 | per-session 串行 | slave 工具调用进同一 offload.jsonl，画布/node 不丢 |

#### 6.7.4 机制完整性检查表（缺一项 = 效果打折）

| 机制 | 缺了会怎样 | 本章 |
|---|---|---|
| 三形态写入（refs+jsonl+mmd） | 无法下钻，压缩后信息永久丢失 | §8.1.2 |
| isLongTask 闸门 | 闲聊也建画布，token 反增 | §8.3.2 |
| LLM 增量画布（非 events 渲染） | 丢聚合/墓碑，结构收益 -15% | §8.1.4、§8.2 |
| L1.5 边界游标 | 新任务画布混入旧 tool_call | §8.3.3 |
| 四层找回 | 模型要么重调工具要么幻觉 | §8.4.2 |
| 历史画布补偿 | aggressive 后方向感丢失 | §8.4.3 |
| 情境切分 + 三类 + 丢弃阈值 | 记忆噪音大，召回精度差 | §8.5.2–6.5.3 |
| stable/dynamic 注入拆分 | cache 失效，成本涨 | §8.5.5 |
| episodic 句式 + L2 场景 | 跨会话只有碎片没有故事线 | §8.6 |
| L3 persona 触发 | 第二 session 仍像陌生人 | §8.6.4 |

---

### 8.8 三形态产物详解：refs / jsonl / mmd 怎么产生、结构是什么

> **命名澄清**：三形态指 **L0 refs + L1 jsonl + L2 mmd**。offload-L1 负责写 refs+jsonl；offload-L2 负责维护 mmd；三者通过 `tool_call_id` / `node_id` / `result_ref` 互指。

#### 6.8.1 产生流水线（一次工具调用走完整路径）

```mermaid
sequenceDiagram
  participant U as 用户/Agent
  participant Act as act() 工具执行
  participant L1 as offload-L1
  participant Disk as 沙箱磁盘
  participant L15 as offload-L1.5
  participant L2 as offload-L2
  participant Think as think() 组 prompt

  U->>Act: web_search("天猫手机壳竞品")
  Act->>L1: after_tool_call → ToolPair 入 buffer
  Note over L1: ① 先写 L0（不等 LLM）
  L1->>Disk: refs/2026-07-30T14-12-03p08-00.md
  Note over L1: ② 批≤5 调小模型摘要
  L1->>Disk: append offload-{sessionId}.jsonl 一行
  Note over Disk: node_id=null（待入画布）

  U->>L15: 下轮新 user 消息
  L15->>L15: isLongTask=true → activeMmd=002-618.mmd

  L2->>Disk: null 条目≥4 → LLM patch mmd
  Note over Disk: jsonl 行 node_id → 002-N3

  Think->>Disk: 读 active mmd + jsonl 指针
  Think->>U: 注入 current_task_context + 压缩后消息
```

| 步骤 | 组件 | 写入什么 | 关键字段 |
|---|---|---|---|
| ① | offload-L1 **先** `writeRefMd` | **L0** `refs/{iso}.md` | 工具原文全文 |
| ② | offload-L1 **再** LLM 摘要 | **L1** `offload-{session}.jsonl` 追加一行 | `summary`, `score`, `result_ref`, `tool_call_id`, `node_id=null` |
| ③ | offload-L1.5 | `state.json` | `activeMmdFile`, boundary |
| ④ | offload-L2 | **L2** `mmds/{NNN}-{label}.mmd` | 更新节点；jsonl 行 `node_id` 回填 |
| ⑤ | MmdInjector | **不新建文件** | 把 mmd **注入** LLM 上下文 |

#### 6.8.2 落盘目录示例（长任务跑 15 轮后）

```
.memory/context-offload/design-agent/
├── state.json                              # 游标：activeMmdFile、mmdCounter、L3 游标…
├── sessions-registry.json
├── offload-sess-20260730-618.jsonl         # 本会话全部 L1 摘要（每工具一行）
├── refs/
│   ├── 2026-07-30T10-05-12p08-00.md        # L0：web_search 原文
│   ├── 2026-07-30T10-08-33p08-00.md        # L0：read_file 原文
│   └── 2026-07-30T10-12-03p08-00.md        # L0：image_gen 原文
└── mmds/
    └── 002-618-tmall-main-image.mmd        # L2：活跃长任务画布
```

#### 6.8.3 L0 · refs 文件结构（原文层）

**怎么产生**：`flushL1` 在调 LLM **之前**，对每个 ToolPair 调用 `writeRefMd(timestamp, toolName, content)`。

**文件名规则**：`isoToFilename(timestamp)` —— `:`→`-`，`.`→`-`，`+`→`p`，扩展名 `.md`。

**文件内容模板**（`storage.ts` `writeRefMd`）：

```markdown
# Tool Result: web_search

**Timestamp:** 2026-07-30T10:05:12+08:00

---

**Tool:** web_search
**Call ID:** toolu_01CompetitorSearch

**Result:**
```
（此处为工具返回全文，可能数千–数万字符）
竞品 A 售价 39 元，主图暖色简约；竞品 B 售价 89 元……
```
```

**相对路径写入 jsonl**：`result_ref: "refs/2026-07-30T10-05-12p08-00.md"`。

#### 6.8.4 L1 · offload.jsonl 行结构（摘要层）

**怎么产生**：offload-L1 小模型按批（≤5 对 ToolPair）输出 JSON 数组 → 工程回填 `result_ref` → `appendOffloadEntries` 追加一行（**snake_case**，按 `tool_call_id` 去重）。

**单行示例（L2 消费前，`node_id=null`）**：

```json
{
  "timestamp": "2026-07-30T10:05:12+08:00",
  "node_id": null,
  "tool_call": "web_search: 搜天猫手机壳竞品主图",
  "summary": "竞品价带39-89元，暖色简约为主流，白底占比高",
  "result_ref": "refs/2026-07-30T10-05-12p08-00.md",
  "tool_call_id": "toolu_01CompetitorSearch",
  "score": 9
}
```

**L2 归入画布后同一行（`node_id` 已回填）**：

```json
{
  "timestamp": "2026-07-30T10:05:12+08:00",
  "node_id": "002-N1",
  "tool_call": "web_search: 搜天猫手机壳竞品主图",
  "summary": "竞品价带39-89元，暖色简约为主流，白底占比高",
  "result_ref": "refs/2026-07-30T10-05-12p08-00.md",
  "tool_call_id": "toolu_01CompetitorSearch",
  "score": 9
}
```

**offload-L3 mild 替换消息后追加运行时字段**：

```json
{
  "...": "...",
  "offloaded": true
}
```

**aggressive 删消息对应行**：

```json
{
  "...": "...",
  "offloaded": "deleted"
}
```

#### 6.8.5 L2 · mmd 文件结构（图结构层）

**怎么产生**：offload-L2 读取 `node_id=null|wait` 的 jsonl 行 + 现有 mmd 全文 → LLM 输出 `replace_blocks` 或 `write` → `MmdPatcher` 写回 `mmds/{NNN}-{label}.mmd`。

**完整文件示例**（`002-618-tmall-main-image.mmd`）：

```markdown
%%{ "taskGoal": "完成天猫618手机壳主图方案", "progress": "65", "createdTime": "2026-07-30T09:50:00+08:00", "updatedTime": "2026-07-30T10:15:00+08:00" }%%
flowchart TD
  002-N1["竞品调研: 搜天猫竞品主图<br/>status: done<br/>summary: 价带39-89，暖色简约为主<br/>Timestamp: 2026-07-30T10:05:12+08:00"]
  002-N2["规范确认: 确认800x800 JPG<br/>status: done<br/>summary: 用户确认主图尺寸与格式<br/>Timestamp: 2026-07-30T10:10:00+08:00"]
  002-N3["主图 v3: 出图与微调<br/>status: doing<br/>summary: 正在按暖色方案生成第三版<br/>Timestamp: 2026-07-30T10:15:00+08:00"]
  002-N1 --> 002-N3
  002-N2 --> 002-N3
```

**注入 LLM 时**：`MmdInjector` 读取该文件，包进 `<current_task_context>`（见 §8.10.2），**不是**让模型直接读磁盘路径。

#### 6.8.6 三形态互指关系

```mermaid
flowchart LR
  TC["tool_call_id<br/>toolu_01CompetitorSearch"]
  TC --> J["jsonl 行<br/>node_id=002-N1<br/>result_ref=refs/…"]
  J --> R["refs/*.md<br/>7000字原文"]
  J --> N["mmd 节点 002-N1<br/>status/summary"]
  N --> M["002-618….mmd 整文件"]
```

| 从 | 查 | 得到 |
|---|---|---|
| mmd 节点 `002-N1` | jsonl 中 `node_id=002-N1` 或 `tool_call_id` | 摘要 + `result_ref` |
| jsonl `result_ref` | read_file refs | L0 原文 |
| jsonl `tool_call_id` | node_mapping（L2 产出） | 所属宏观节点 |

---

### 8.9 core-L1 / L2 / L3 三层抽取：提示词（与腾讯一致）与效果

> **注意层级**：这里的 L1/L2/L3 指 **长期记忆 Memory Core** 的抽取金字塔（`src/core/`），**不是** offload 的 L1 摘要/L2 画布/L3 压缩。
>
> **实现要求**：以下 System Prompt 必须**字节级照抄**进 Java 常量；`maxScenes=15` 等参数与腾讯 `config.ts` 默认一致。完整原文亦收录于 **附录 G**（便于 diff）。

#### 6.9.1 core-L1 · 情境切分 + 记忆提取

| 项 | 内容 |
|---|---|
| **源码** | `src/core/prompts/l1-extraction.ts` → `EXTRACT_MEMORIES_SYSTEM_PROMPT` |
| **触发** | pipeline-manager：warmup 1→2→4→5 轮、idle 600s、agent_end notify |
| **输入** | 上一情境名 + 背景消息（只读）+ 待提取新消息（带 id/timestamp） |
| **一次 LLM 完成** | 情境切分 + persona/episodic/instruction 抽取 |
| **产出** | SQLite `l1_records` + `l1_fts`；可选 dedup |
| **效果** | 跨会话可召回结构化记忆；第二次对话起即可命中（warmup） |

**产出 JSON 结构示例**：

```json
[
  {
    "scene_name": "我（AI）在和天猫卖家做618手机壳主图",
    "message_ids": ["msg_101", "msg_102", "msg_103"],
    "memories": [
      {
        "content": "用户（李老板）是天猫手机壳卖家，偏好暖色简约风主图",
        "type": "persona",
        "priority": 85,
        "source_message_ids": ["msg_101"],
        "metadata": {}
      },
      {
        "content": "用户（李老板）在 2026-07-30 于天猫店铺确认了主图尺寸为 800x800 JPG",
        "type": "episodic",
        "priority": 90,
        "source_message_ids": ["msg_102"],
        "metadata": {
          "activity_start_time": "2026-07-30T10:10:00+08:00",
          "activity_end_time": "2026-07-30T10:12:00+08:00"
        }
      },
      {
        "content": "用户要求 AI 以后出主图时必须带尺寸标注",
        "type": "instruction",
        "priority": 95,
        "source_message_ids": ["msg_103"],
        "metadata": {}
      }
    ]
  }
]
```

**System Prompt 全文**（与腾讯源码一致，见 `l1-extraction.ts` L16-102）→ **附录 G.1**。

#### 6.9.2 core-L2 · 场景块整合（L1 碎片 → 叙事文档）

| 项 | 内容 |
|---|---|
| **源码** | `src/core/prompts/scene-extraction.ts` → `buildSceneSystemPrompt(maxScenes)` |
| **触发** | L1 完成后延迟 10s；定时器 900–3600s **只降不升** |
| **执行方式** | LLM + 沙箱工具（read/write/edit），**只能**操作 `scene_blocks/` |
| **产出** | `memory-tdai/scene_blocks/{场景名}.md` + `.metadata/scene_index.json` |
| **效果** | episodic 碎片融合成**连贯故事线**；scene-navigation 注入绝对路径供 read_file |

**场景文件产出结构示例**（`618-Tmall-Main-Image.md`）：

```markdown
-----META-START-----
created: 2026-07-30T10:20:00+08:00
updated: 2026-07-30T14:30:00+08:00
summary: 与李老板协作完成天猫618手机壳主图，确认暖色方案与800x800规格
heat: 4
-----META-END-----

## 用户核心特质
李老板是天猫手机壳卖家，决策风格偏谨慎，习惯先看 2–3 个方向再定稿……

## 核心叙事
（Trigger→Action→Result）6 月初启动 618 主图项目 → 竞品调研价带 39–89 → 确认 800x800 JPG → v3 定稿……
```

**策略优先级**：UPDATE > MERGE > CREATE；场景总数上限 **15**（`persona.maxScenes`）。

**System Prompt 全文**（`maxScenes=15` 代入）→ **附录 G.2**。

#### 6.9.3 core-L3 · 用户画像（场景 → persona.md）

| 项 | 内容 |
|---|---|
| **源码** | `src/core/prompts/persona-generation.ts` → `PERSONA_SYSTEM_PROMPT` |
| **触发** | ① 显式请求 ② 冷启动 ③ 首场景落地 ④ 新记忆 ≥50 条 |
| **执行方式** | LLM + write/edit **仅** `persona.md`（≤2000 字符） |
| **产出** | `memory-tdai/persona.md` |
| **效果** | 跨 session **stable 块**注入 `<user-persona>`；PersonaMem 48%→76% 的主要贡献 |

**persona.md 产出示例**（注入前工程不追加 scene-nav）：

```markdown
# User Narrative Profile

> **Archetype**: 谨慎型天猫视觉卖家，重规范、重方向选择

> **Basic Information**
 - 天猫手机壳类目卖家
 - 主做 618 大促主图

> **Long-term Preferences**
    - 偏好暖色、简约、白底主图
    - 习惯先确认方案再执行

## 📖 Chapter 1: Context & Current State
……

## 🤖 Chapter 3: Interaction & Cognitive Protocol
### 3.1 How to Speak
直接、结构化；先给 2–3 个方向……
```

**System Prompt 全文** → **附录 G.3**。

#### 6.9.4 三层抽取效果对照

```mermaid
flowchart LR
  subgraph L1["core-L1"]
    A["对话碎片"] --> B["l1_records<br/>三类+priority"]
  end
  subgraph L2["core-L2"]
    B --> C["scene_blocks/*.md<br/>叙事+heat"]
  end
  subgraph L3["core-L3"]
    C --> D["persona.md<br/>stable 画像"]
  end
  B --> R["auto-recall<br/>dynamic 块"]
  D --> S["auto-recall<br/>stable 块"]
```

| 层 | 没有这一层 | 有这一层（腾讯效果） |
|---|---|---|
| **core-L1** | 只有原始对话，检索靠碰运气 | 结构化召回；priority 丢弃控噪音 |
| **core-L2** | 记忆是散点 episodic 列表 | 有「618 主图」完整故事；scene-nav 渐进披露 |
| **core-L3** | 每轮重复召回相同 instruction | persona 稳定注入；第二 session 不重问品牌规范 |

---

### 8.10 实例：短会话 vs 长会话下的磁盘与 LLM Prompt

以下用同一电商 Agent（`design-agent`）对比。**假设 base system prompt** 为 Crispix 原有 Agent 指令（省略），记忆块按腾讯模板追加。

#### 6.10.1 短会话：单轮问答「天猫主图一般多大？」

**会话特征**：1 轮 user + 1 次 `web_search`；L1.5 判 `isLongTask=false` → **不建 mmd**。

**磁盘（仅短期三形态中的两层）**：

```
.memory/context-offload/design-agent/
├── state.json                    # activeMmdFile: null
└── offload-sess-quick.jsonl      # 1 行
└── refs/
    └── 2026-07-30T15-00-01p08-00.md
（无 mmds/ 目录或为空）
```

**jsonl 唯一一行**：

```json
{"timestamp":"2026-07-30T15:00:01+08:00","node_id":null,"tool_call":"web_search: 查天猫主图尺寸规范","summary":"天猫主图推荐800x800，JPG/PNG，≤3MB","result_ref":"refs/2026-07-30T15-00-01p08-00.md","tool_call_id":"toolu_sizeFAQ","score":8}
```

**长期记忆**：若为首 session 且仅 1 轮，core-L1 可能尚未触发（warmup 阈值 1 时会在 agent_end 抽 1 次）；第二 session 起才可能看到 persona。

**LLM 实际看到的 system prompt 尾部（stable 块 · 短会话典型）**：

```text
…（Crispix base system prompt）…

<memory-tools-guide>
## 记忆工具调用指南
…（全文见 auto-recall.ts，与腾讯一致）…
</memory-tools-guide>
```

> 短会话无 `<user-persona>`、无 `<scene-navigation>`、无 `<current_task_context>`。

**LLM 实际看到的 user 消息（dynamic 块 · 若第二轮同类问题且已有 L1）**：

```text
<relevant-memories>
以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：

- [instruction] 用户要求 AI 以后出主图时必须带尺寸标注
- [episodic] 用户（李老板）在 2026-07-30 咨询了天猫主图尺寸规范
</relevant-memories>

天猫主图一般多大？
```

**运行时消息列表**：tool_result **仍为原文**（token 占用低，未触发 offload-L3）；无 `_mmdContextMessage`。

---

#### 6.10.2 长会话：618 主图方案第 18 轮（多工具 + 画布 + 压缩）

**会话特征**：L1.5 `isLongTask=true`；15+ 次工具；offload-L3 mild 已替换部分 tool_result；aggressive 可能已删早期消息；历史 mmd 补偿可能存在。

**磁盘**：

```
.memory/context-offload/design-agent/
├── state.json                         # activeMmdFile: "002-618-tmall-main-image.mmd"
├── offload-sess-618.jsonl             # 18+ 行，多数 node_id 已回填
├── refs/                              # 18 个原文 md
└── mmds/002-618-tmall-main-image.mmd  # 见 §8.8.5 示例
```

**LLM 实际看到的 system prompt 尾部（stable 块 · 长会话 + 跨 session 记忆）**：

```text
…（Crispix base system prompt）…

<user-persona>
# User Narrative Profile

> **Archetype**: 谨慎型天猫视觉卖家，重规范、重方向选择
…（persona.md 正文，≤2000 字）…
</user-persona>

<scene-navigation>
## 可用场景
- /home/user/.memory/memory-tdai/scene_blocks/618-Tmall-Main-Image.md  🔥🔥🔥  （4 条记忆，更新 2026-07-30）
- /home/user/.memory/memory-tdai/scene_blocks/Logistics-Template.md  🔥  （1 条记忆）
</scene-navigation>

<memory-tools-guide>
## 记忆工具调用指南
…
</memory-tools-guide>
```

**消息列表中插入的活跃画布（Focus 层 · 覆盖式唯一一条）**：

```text
<current_task_context>
【当前活跃任务的mermaid流程图】这是你最近正在执行的任务的阶段性记录（此条下方的tool use未被汇总，进程可能有延迟，仅供参考）。
**任务目标:** 完成天猫618手机壳主图方案
**任务文件:** 002-618-tmall-main-image.mmd
**节点索引:** 可通过 node_id 在 offload.{sessionid}.jsonl 中查找对应的工具调用记录。如需查看某个节点对应的原始工具调用与完整结果，请在 offload.{sessionid}.jsonl 中找到对应条目的 result_ref 并读取该文件。
```mermaid
%%{ "taskGoal": "完成天猫618手机壳主图方案", "progress": "65", ... }%%
flowchart TD
  002-N1["竞品调研: ... status: done ..."]
  002-N2["规范确认: ... status: done ..."]
  002-N3["主图 v3: ... status: doing ..."]
  002-N1 --> 002-N3
  002-N2 --> 002-N3
```
标记为 "doing" 的节点是近期焦点（注：可能有延迟，下方的tool use未被统计，仅供参考），"done" 的已完成。请参考此保持方向感，避免重复已完成的工作。
</current_task_context>
```

**user 消息前缀（dynamic 块）**：

```text
<relevant-memories>
以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：

- [instruction] 用户要求 AI 以后出主图时必须带尺寸标注
- [episodic] 用户（李老板）在 2026-07-30 确认了主图方案 v3 定稿
- [persona] 用户（李老板）偏好暖色简约风、先给 2–3 方向再执行
</relevant-memories>

继续把 v3 主图的卖点文案再突出一点
```

**已被 offload-L3 mild 替换的 tool_result 示例**（消息仍在，正文变短）：

```text
[已卸载至记忆] web_search → node_id=002-N1，tool_call_id=toolu_01CompetitorSearch
摘要：竞品价带39-89元，暖色简约为主流，白底占比高
（完整结果见 result_ref: refs/2026-07-30T10-05-12p08-00.md）
```

#### 6.10.3 短 vs 长：一眼对照

| 维度 | 短会话 | 长会话 |
|---|---|---|
| **mmd** | 无（isLongTask=false） | 有；每轮注入 `<current_task_context>` |
| **jsonl 行数** | 0–几行 | 十数行+；node_id 大多已回填 |
| **refs** | 0–几个 | 与工具次数同量级 |
| **offload-L3** | 通常不触发 | mild/agg/emergency 逐级生效 |
| **stable system 块** | 通常仅 tools-guide | persona + scene-nav + tools-guide |
| **dynamic user 块** | 可有可无 | 几乎每轮有 `<relevant-memories>` |
| **Agent 行为** | 直接答或单次搜 | 看 doing 节点续作；压掉的细节走四层找回 |

```mermaid
flowchart TB
  subgraph SHORT["短会话 prompt 组成"]
    S1["base system"]
    S2["memory-tools-guide"]
    SU["user 问题"]
  end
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

---


## 9. 技术方案总览

### 7.1 双轨架构

腾讯是**两套完全独立**的子系统：各自数据目录、调度器、LLM 管线；仅共享插件入口与配置。

```mermaid
flowchart TB
  subgraph HOST["Crispix Agent 运行时"]
    TH["think：组 prompt → askTool"]
    AC["act：执行工具"]
    FT["finishTurn / close"]
    TH --> AC --> TH --> FT
  end

  subgraph OFFLOAD["短期 · Context Offload"]
    O1["offload-L1 摘要"]
    O15["offload-L1.5 边界"]
    O2["offload-L2 画布"]
    O3["offload-L3 压缩"]
    FS[".memory/context-offload/{agent}/"]
    O1 --> FS
    O2 --> FS
  end

  subgraph CORE["长期 · Memory Core"]
    C0["core-L0 采集"]
    C1["core-L1 抽取"]
    C2["core-L2 场景"]
    C3["core-L3 画像"]
    DB[".memory/memory-tdai/<br/>SQLite + persona.md + scene_blocks/"]
    C0 --> C1 --> C2 --> C3
    C1 --> DB
  end

  AC -->|after_tool_call| O1
  AC -->|after_tool_call| O3
  TH -->|before_prompt_build| OFFLOAD
  TH -->|before_prompt_build| CORE
  FT -->|agent_end| C0
```

**三个心智模型**：

1. **两套调度器互不相干**：offload-L2（null≥4 / 300s）≠ core pipeline-manager（warmup / idle 600s / 场景 900–3600s）。
2. **两套数据目录分离**：`context-offload/` vs `memory-tdai/`。
3. **压缩只留 offload-L3**：关停 `ContextCompressionService` + `ObservationMaskingService`（§14.3）。

### 7.2 存储布局（契约 · 速查）

> **完整存储层说明见 §7.4**（MySQL 各表、文件系统双模式、读写矩阵、迁移共存）。本节只列磁盘路径契约。

```
<sandbox>/.memory/context-offload/{agentName}/
  state.json                      # PluginState（附录 A.3）
  offload-{sessionId}.jsonl       # 每行 OffloadEntry，snake_case
  refs/{iso-sanitized}.md         # offload-L0 工具原文
  mmds/{NNN}-{label}.mmd          # 每长任务一张画布
  sessions-registry.json          # sessionKey → sessionId；LRU 热态索引（§9.7）
  skills/{name}/SKILL.md          # 腾讯 offload-L4；**V1 不做**（§2.4）

<sandbox>/.memory/memory-tdai/    # 见 §7.4.4：Crispix 用 userId 作 workspaceId
  memory.db                       # SQLite：l0/l1 + FTS5（附录 A.4）
  conversations/                  # core-L0 按日 JSONL 归档（§7.4.11）
    YYYY-MM-DD.jsonl              # 一行一消息；与 SQLite 双写
  persona.md
  scene_blocks/*.md
  .metadata/
    scene_index.json
    checkpoint.json               # runner_states + pipeline_states（§7.4.12）
  .backup/                        # persona 重写前备份（保留 3 份）
  records/                        # core-L1 按 session JSONL（可选镜像，腾讯有）
```

**sessionKey**：`agent:{agentName}:{sessionId}`。命名清洗规则照抄 `storage.ts`（附录 B.1）。

**Crispix 载体**：基线 **sqlite-jdbc + FTS5**（与腾讯 BM25 行为一致）；MySQL FULLTEXT 标注为偏离项。

### 7.3 职责边界

```
本轮运行时 messages[]  ←  offload-L3（腾讯 · 终态唯一会话内压缩）
跨轮「还记得什么」      ←  core L0 + AutoRecall（腾讯 · 终态）
跨轮 messages 滑窗      ←  L4 MySQL+Redis（v5 · 仅过渡 P1–P5，P6 退役 §2.3）
PlanSolve 多 executor   ←  共用 MemoryPipeline + 写串行（§4.4）
媒体产物 / 文件 manifest ←  events.jsonl + AFM（Crispix 产品层 · 非记忆 · §0.0.3b）
```

---

### 7.4 数据存储层（专章）

> **读者目标**：照着本章能回答——「一次 tool_call 写哪几个文件/表？」「MySQL 还要不要？」「本地开发和 AGS 生产路径差在哪？」

#### 7.4.1 四层存储总览

对齐腾讯后，Crispix 记忆数据**不再以 MySQL 为真相源**，而是「**文件系统**（offload + core 文件 + SQLite）+ MySQL 运维索引 + Redis L4 过渡缓存」分工：

```mermaid
flowchart TB
  subgraph FS["① 文件系统 · 记忆真相源（local / sandbox 双模式）"]
    CO[".memory/context-offload/<br/>jsonl / refs / mmd / state"]
    MT[".memory/memory-tdai/<br/>memory.db + conversations/<br/>persona.md / scene_blocks/"]
  end

  subgraph PROD["Crispix 产品层 · 非记忆 oracle"]
    EV["_workspace/events.jsonl"]
    M2["agent_file_metadata"]
  end

  subgraph SQL["② SQLite · 长期召回引擎（位于文件系统内）"]
    DB["memory.db<br/>l0/l1 + FTS5 BM25"]
  end

  subgraph MYSQL["③ MySQL · 运维 / 索引（非记忆真相源）"]
    M1["conversation_context_memory"]
    M3["（可选）conversation_tool_summary 双写"]
    M4["（停写）fact_card / scene / user_persona / task_state"]
  end

  subgraph CACHE["④ Redis · L4 读加速（过渡 P1–P5）"]
    R["conversationId → ContextMemory JSON"]
  end

  MT --> DB
  M1 --> R
  M1 --> MYSQL
  FS -.-> PROD
```

| 层 | 技术 | 对齐后角色 | 谁读 | 谁写 |
|---|---|---|---|---|
| **文件系统** | `AgsSandboxManager` · local 或 sandbox | **offload + core 文件唯一真相源**；相对路径两种模式相同 | offload/core 模块、`read_file` 工具 | OffloadStorage、SqliteMemoryStore、SceneBlockWriter |
| **SQLite** | `memory.db`（FTS5，位于 `.memory/memory-tdai/`） | **长期召回排序引擎**（与腾讯一致） | AutoRecall、记忆工具 query | core-L0/L1 pipeline |
| **MySQL** | InnoDB | **L4 历史（过渡）** + 可选运维镜像；**停写** v5 结构化表；AFM 为**产品索引** | HistoryHydrator、FileManifest | appendTurn、ArtifactCapture |
| **Redis** | 缓存 | L4 热读（过渡） | HistoryHydrator | appendTurn 后 invalidate/set |

> **线上模式持久化**：沙箱 workspace 在沙箱生命周期外由 AGS **自动持久化**；沙箱销毁/重建后 **自动恢复** 此前内容。记忆模块 Java **不直连** 对象存储，也不将其作为独立架构层建模。详 **§7.4.2**。

**与 v5 最大差异**：v5 把 L1/L2/L3/工具摘要/任务状态都放 MySQL；v7 对齐腾讯后，**注入读路径以沙箱 + SQLite 为准**，MySQL 中 `fact_card` / `scene` / `user_persona` / `conversation_task_state` / `conversation_tool_summary` **停止作为真相源**（§13.2）。

---

#### 7.4.2 文件系统：本地模式与线上模式

Crispix 已有统一入口 `AgsSandboxManager`（见 [ags-sandbox-integration.md](../文件系统/ags-sandbox-integration.md)）。记忆模块**复用同一套文件 API**，不另开 HTTP 通道；**不将对象存储作为记忆架构的独立一层**。

| 配置 | 模式 | 物理路径 | 持久化行为 |
|---|---|---|---|
| `agent.workspace.mode=local` | **本地模式** | `{local-root}/{workspaceId}/{relativePath}` | 本机磁盘；开发/单测用 |
| `agent.workspace.mode=sandbox` | **线上模式** | AGS 沙箱 `/mnt/workspace/` | workspace 在沙箱外**自动持久化**；沙箱销毁/重建后 **自动恢复** 此前文件 |

**对记忆模块的契约**：无论 local 还是 sandbox，**记忆 oracle 路径仅** `.memory/context-offload/` + `.memory/memory-tdai/`。`_workspace/events.jsonl` 由产出物链路读写，**MemoryPipeline / ContextInjector / AutoRecall 不读**（§0.0.3b）。

**记忆模块调用的 API**（与 File Tool 相同）：

| 操作 | API | 典型场景 |
|---|---|---|
| 追加一行 | `appendLine(workspaceId, path, line)` | `offload-*.jsonl`（记忆）；`events.jsonl`（产品） |
| 读全文 | `readFile(workspaceId, path)` | 读 mmd、refs、persona.md |
| 读尾部 N 行 | `readTail(workspaceId, path, n)` | L1 冲刷前读 pending |
| 覆盖写 | `writeFile(workspaceId, path, content)` | state.json、mmd patch、scene_blocks |

**workspaceId 隔离规则（重要）**：

| 子系统 | workspaceId | 理由 |
|---|---|---|
| **context-offload** | `sessionId`（= 当前会话工作区） | 与腾讯一致：同 agent 下每 session 独立 `offload-{sessionId}.jsonl`；refs/mmds/state **同 agent 目录共享** |
| **memory-tdai（core）** | `userId`（**非** sessionId） | 与腾讯 `~/.openclaw/memory-tdai` 等价：跨 session 用户级；多会话共享同一 `memory.db` |
| **events.jsonl** | `sessionId` | 产出物事件日志；**非记忆 oracle**（§0.0.3b） |

```mermaid
flowchart LR
  subgraph SessionWS["workspaceId = sessionId"]
    W1[".memory/context-offload/design-agent/"]
    W2["_workspace/events.jsonl ⚪ 产品层"]
    W3["src/ output/ … Agent 业务文件"]
  end

  subgraph UserWS["workspaceId = userId"]
    U1[".memory/memory-tdai/memory.db"]
    U2["persona.md / scene_blocks/"]
  end

  TH["think() / act()"] --> SessionWS
  REC["auto-recall"] --> UserWS
  CORE["core pipeline"] --> UserWS
```

**路径对照：现状代码 vs v7 目标**

| 用途 | 现状（v5.2 代码） | v7 对齐目标 |
|---|---|---|
| offload 索引 | `_workspace/offload/offload.jsonl`（单文件） | `.memory/context-offload/{agent}/offload-{sessionId}.jsonl` |
| 工具原文 | `_workspace/refs/{nodeId}.md` | `.memory/context-offload/{agent}/refs/{iso}.md` |
| 事件流 | `_workspace/events.jsonl` | **保留**（产品层 · 非记忆 oracle · §0.0.3b） |
| 长期记忆 | MySQL `fact_card` 等 | `.memory/memory-tdai/` + SQLite |

Phase 1 实施时 `OffloadStorage` **整体迁路径**；`SandboxMemoryBackend` 常量需从 `_workspace/offload/` 改为 §9.2 契约路径。

---

#### 7.4.3 短期记忆：context-offload 怎么存

**目录结构**（agent 级共享 + session 级 jsonl）：

```
.memory/context-offload/{agentName}/
├── state.json                    # 活跃 mmd、counter、lastSessionKey…
├── sessions-registry.json        # sessionKey 注册表
├── offload-{sessionId}.jsonl     # 每 session 独立 append-only
├── refs/
│   └── 2026-07-30T14-30-00-000Z.md   # isoToFilename 清洗
└── mmds/
    ├── 001-618-main-image.mmd
    └── 002-logistics-template.mmd
```

**写入时机与文件**：

| 阶段 | 触发 | 写入 | 格式 |
|---|---|---|---|
| 工具返回 | `after_tool_call` | `refs/{ts}.md` | 工具原文 Markdown |
| offload-L1 | buffer≥5 或 pending≥4 或 think 前 flush | `offload-*.jsonl` 追加一行 | snake_case JSON（附录 A.1） |
| offload-L1 | 同上 | jsonl 行内 `result_ref` 指向 refs | 指针，不嵌原文 |
| offload-L1.5 | 任务转移判定 | 更新 `state.json` | activeMmdFile 切换 |
| offload-L2 | null≥4 / 300s / wait 120s | `mmds/{NNN}-{label}.mmd` | Mermaid 增量 patch |
| offload-L3 | token 比例超阈 | **仅内存** messages 压缩；可选回写 jsonl `offloaded` 标记 | 不改 refs 原文 |

**读取时机**：

| 读者 | 读什么 | 用途 |
|---|---|---|
| MmdInjector | `state.json` + 活跃 mmd 全文 | 注入 `<current_task_context>` |
| offload-L2 | 全部 `offload-*.jsonl` | 聚合节点、补边 |
| offload-L3 | jsonl tail + refs 按需 | 折叠 tool_result |
| 主 Agent `read_file` | refs / mmd | 用户或模型主动深读 |

**并发**：同一 `sessionId` 内所有写操作经 `SessionSerialExecutor` 串行（§13.3），避免 jsonl 行序乱序。

---

#### 7.4.4 长期记忆：memory-tdai + SQLite 怎么存

腾讯 host 上为 `~/.openclaw/memory-tdai/`；Crispix 映射为 **user 级 workspace** 下的相对路径：

```
.memory/memory-tdai/                    # workspaceId = userId
├── memory.db                           # SQLite 主库（检索 oracle）
├── conversations/                        # core-L0 JSONL 按日归档（§7.4.11）
│   └── YYYY-MM-DD.jsonl                # 一行一消息；grep/审计/迁移
├── persona.md                          # core-L3 产出
├── scene_blocks/
│   ├── 618-Tmall-Main-Image.md
│   └── Logistics-Template.md
├── .metadata/
│   ├── scene_index.json                # 热度 / 摘要 / 路径索引
│   └── checkpoint.json                 # runner_states + pipeline_states（§7.4.12）
├── .backup/                            # persona 重写前备份（3 份）
└── records/                            # core-L1 按 session JSONL（可选，腾讯默认有）
```

**core-L0 双写原则**（对齐 `auto-capture.ts` + `l0-recorder.ts`）：

| 路径 | 角色 | 读者 |
|---|---|---|
| `conversations/*.jsonl` | **审计/流式/archive**；按日合并全 session | 运维 grep、批迁移、`tdai_conversation_search` 可降级读 |
| `l0_conversations`（SQLite） | **检索 oracle**（FTS/向量） | AutoRecall L0 路径、core-L1 抽取 cursor |

**SQLite 表职责**（完整 DDL 照抄腾讯 `src/core/store/sqlite.ts`，摘要见附录 A.4）：

| 表 | 存什么 | 写入者 | 读者 |
|---|---|---|---|
| `l0_conversations` | 消毒后的 user/assistant 原文 | core-L0（agent_end）**与 JSONL 双写** | core-L1 切分、conversation_search |
| `l1_records` | 三类记忆：persona / episodic / instruction | core-L1 抽取 | AutoRecall、记忆工具 |
| `l1_fts` | BM25 检索索引 | 与 l1 同步 | hybrid/keyword recall |
| `l0_fts` | L0 关键词检索（可选） | L0 同步 | 调试 / seed |
| `l1_vec` | 向量列（仅 embedding 开启时） | embedding pipeline | semantic recall |

**文件 vs DB 分工**：

| 产物 | 存储 | 注入方式 |
|---|---|---|
| 场景正文 | `scene_blocks/*.md` | `<scene-navigation>` 只注入 path+摘要；详情 `read_file` |
| 用户画像 | `persona.md` | `<user-persona>` 全文注入 system |
| 结构化记忆行 | `l1_records` + FTS | `<relevant-memories>` 注入 user |

core-L2 **只写文件 + scene_index**；core-L3 **只写 persona.md**（LLM 带工具直接写盘）。**不再写 MySQL `scene` / `user_persona`**。

#### 7.4.4b memory.db 是什么 · 要不要单独开通 SQLite 云服务（FAQ）

> **结论（给架构/运维）**：**不需要** 向任何云厂商「开通 SQLite 服务」或再申请一套独立数据库实例。`memory.db` 是 AGS workspace 里的 **一个普通文件**；持久化与 `persona.md` 相同，走 **§7.4.2 文件系统（local / sandbox）**。云端基础设施 **已具备**，缺的是 **P4 应用代码**（`SqliteMemoryStore` + `sqlite-jdbc`），不是新购存储产品。

**Q：`memory.db` 是只有表结构，还是不存数据？**

**A：存真实数据。** 它是嵌入式 SQLite 单文件库，里面既有表定义，也有行数据：

| 表 | 存的数据（示例） |
|---|---|
| `l0_conversations` | 每条 user/assistant 消息一行（对话原文） |
| `l1_records` | 每条记忆一句一行（episodic / instruction 等） |
| `l1_fts` / `l0_fts` | 对上述文本的 **FTS5 关键词索引**（不是另一套业务表，是搜索引擎） |
| `l1_vec` / `l0_vec` | 仅 `embedding.provider≠none` 时才有（向量） |

**不在 `memory.db` 里**：`persona.md`、`scene_blocks/*.md`、offload 的 jsonl/refs/mmd（都在 AGS 文件路径上）。

**Q：要不要像 MySQL 一样单独搞一个 SQLite 数据库 / 云服务？**

**A：不要。** 对比如下：

| | MySQL（今天记忆部分在用的） | SQLite `memory.db`（v7 P4） |
|---|---|---|
| 形态 | 云 RDS / 集群 **服务** | workspace 内 **单个 `.db` 文件** |
| 开通 | 需要实例、账号、网络 | **不需要**；写文件即可 |
| 持久化 | DBA / RDS | **AGS 文件系统**（线上自动持久化 + 沙箱恢复） |
| Java 访问 | JDBC → MySQL Server | `sqlite-jdbc` → 本地文件路径 |

腾讯开源插件在笔记本上也是 `~/.openclaw/memory-tdai/memory.db` **一个文件**，没有单独的「SQLite 服务器」。

**Q：云端基础设施是否已经够用，还要加什么？**

**A：存储层不用加；代码层 P4 要加。**

| 项 | 状态 | 说明 |
|---|---|---|
| `AgsSandboxManager`（read/write/append） | ✅ 已有 | 与 File Tool 同 API |
| `SandboxMemoryBackend` | ✅ 已有 | 记忆走 workspace 相对路径 |
| `agent.workspace.mode=sandbox` 持久化/恢复 | ✅ 已有 | `memory.db` 随 workspace 一起持久化 |
| MySQL / Redis | ✅ 已有 | v7 终态 **记忆注入不再依赖**；AFM、L4 过渡等仍用 |
| **`SqliteMemoryStore` + `sqlite-jdbc`** | ❌ P4 待建 | 打开 `.memory/memory-tdai/memory.db` 建表读写 |
| **`AutoRecall` 读 FTS** | ❌ P4 待建 | 替代读 MySQL `fact_card` |
| 云向量库（TCVDB / VikingDB 等） | ⚪ 非 V1 | 仅 semantic hybrid 需要时见 **附录 H**；**不是** SQLite 替代品 |

```mermaid
flowchart LR
  subgraph HAVE["云端已有 ✅"]
    AGS["AGS 文件系统<br/>local / sandbox"]
    MY["MySQL / Redis<br/>产品·过渡"]
  end

  subgraph P4["P4 要写的代码 ❌"]
    SM["SqliteMemoryStore"]
    AR["AutoRecall"]
  end

  subgraph NO["不需要 ❌"]
    SVC["SQLite 云服务 / 新 RDS"]
    VEC["向量库（V1 默认不开）"]
  end

  AGS -->|"memory.db 就是一个文件"| SM
  SM --> AR
```

**Q：今天线上已经在用 `memory.db` 了吗？**

**A：还没有。** 当前（P0）长期记忆 **写在 MySQL**（`fact_card`、`user_persona`、`scene` 等），仓库内 **尚无** `sqlite-jdbc` / `SqliteMemoryStore`。P4 上线后才会在 user 级 workspace 生成并写入 `memory.db`，并可从 MySQL **批迁移** L1 行（§7.4.10）。

**Q：线上唯一要注意的运维点？**

| 点 | 要求 |
|---|---|
| **单写者** | 同一 `userId` 的 `memory.db` **避免多 Pod 并发写**（SQLite 单写；可 per-userId 串行或会话亲和） |
| **备份** | 随 workspace 持久化即可；可选定期复制 `.memory/memory-tdai/` 目录 |
| **容量** | 单用户 L1 通常远小于 MySQL 实例；百万级 L1 再评估迁云向量库（附录 H） |

**存储分工速记（修正版）**：

| 类型 | 放哪 |
|---|---|
| 文件（offload / persona / scene） | **AGS** |
| 记忆结构化行 + 关键词召回 | **AGS 内 `memory.db`（SQLite+FTS5）** |
| 语义向量（可选） | sqlite-vec 同文件 **或** 云向量库 |
| 产品/运维表（AFM、聊天展示） | **MySQL**（**非记忆 oracle**；L4 过渡亦在 P6 退出记忆域） |

---

#### 7.4.5 MySQL 各表：现状 vs 对齐后（记忆域零依赖）

> **与 §1.4 一致**：下列 **记忆表** 终态 **停写 + 注入不读**；仅 **产品层** 表保留 MySQL。

| 表 | v5 现状（真相源？） | v7 对齐后 | 读写变化 |
|---|---|---|---|
| **`conversation_tool_summary`** | ✅ 工具摘要唯一存储（`OffloadManagerImpl` 只写 MySQL） | ❌ **停作注入源**；P1 起写 jsonl；可选 **异步镜像** 供运维 | 写：OffloadStorage→jsonl；读：MmdInjector/jsonl，**注入不得读此表** |
| **`fact_card`** | ✅ L1 注入 `<recalled_memory>` | ❌ **停写停读**；P4 一次性迁移 → SQLite `l1_records`（§13.4） | 读：AutoRecall 改读 FTS |
| **`scene`** | ✅ L2 索引 + 沙箱 MD 正文 | ❌ **停写停读**；索引改 `scene_index.json` | 读：scene-navigation 改读 `.metadata/` |
| **`user_persona`** | ✅ L3 注入 | ❌ **停写停读**；改 `persona.md` | 读：`<user-persona>` 读文件 |
| **`conversation_task_state`** | ✅ Mermaid 任务进度 | ❌ **P2 停写停读**；改活跃 mmd 注入 | 读：MmdInjector 读 mmd，不读此表 |
| **`conversation_context_memory`** | ✅ L4 滑动窗口 + summary | ❌ **P6 停写停注入**（P1–P5 过渡） | hydrate/appendTurn 逐步关闭 |
| **`agent_file_metadata`** | ✅ 产出文件索引 | ✅ **保留（产品层，非记忆 oracle）** | FileManifest、artifact 跨轮引用 |
| **`chat_message` / 历史表** | legacy fallback | ✅ **保留（产品层）** | `context_memory.enabled=false` 时 fallback |

```mermaid
flowchart LR
  subgraph STOP["P6+ 记忆域停写（注入不读）"]
    FC[fact_card]
    SC[scene]
    UP[user_persona]
    TS[conversation_task_state]
    TO[conversation_tool_summary]
    L4[conversation_context_memory]
  end

  subgraph KEEP["MySQL 保留 · 非记忆"]
    AFM[agent_file_metadata]
    CHAT[chat_message 等]
  end

  subgraph NEW["记忆唯一真相源"]
    JL[offload jsonl + refs + mmd]
    SQ[memory.db + persona + scene_blocks]
  end

  STOP -.->|P1–P6 分阶段迁移| NEW
  TO -.->|可选运维镜像| JL
```

**Phase 1 双写建议**（开放问题 #1）：默认 **仅 jsonl**；若运维强依赖 MySQL 看板，可对 `conversation_tool_summary` 做**异步镜像双写**，但注入路径**不得**读 MySQL。回滚 `tencent_aligned=false` 时恢复读 MySQL。

---

#### 7.4.6 Redis 与 L4 History（过渡 · P6 退役）

> **终态对齐腾讯**：会话内不靠 MySQL 滑动窗口；**offload-L3** 管 messages[] 长度，**core** 管跨 session 语义记忆。L4 为 v5 遗留，**仅过渡**。

**过渡阶段（P1–P5）** — 沿用 v5 实现，但与 offload-L3 **互斥注入**：

| 项 | 说明 |
|---|---|
| 表 | `conversation_context_memory.memory_json`（recentTurns + summaryBlocks） |
| 缓存 | Redis；hydrate 时 Redis → MySQL |
| 写入 | Handler 结束 `history().appendTurn()` ∥ `finishTurn()` |
| 读取 | `history().hydrate()` → 填入 `Memory.messages`；`appendHistorySummaryBlock()` 追加 system 尾 |
| 与 offload-L3 | **重叠职责**；`tencent_aligned=true` 时 **关闭** summary 注入与 `ContextCompressionService` |
| PlanSolve | 同 React；slave 必须有 pipeline（§4.4） |

**软退役（P6）**：停 `appendTurn`；hydrate 仅服务旧 conversationId；新会话不再写 L4。

**终态（P6+）**：

| 原 L4 能力 | 接替 |
|---|---|
| 会话内 message 过长 | offload-L3 mild/aggressive/emergency |
| system 尾 summary 块 | **删除**；信息在 messages[] 指针 + jsonl/refs |
| 跨 session 「上次聊过啥」 | core-L0 + AutoRecall + persona |
| 产品聊天记录展示 | 可选保留 `chat_message` 表，**不进 prompt** |

**配置**：`context_memory.enabled` + `inject_summary_block`（§2.3）；P6 后 `enabled=false`。

---

#### 7.4.7 events.jsonl 与 agent_file_metadata（Crispix 产品层 · 非记忆）

> 完整边界说明见 **§0.0.3b**。本节为存储层速查。

**events.jsonl**

| 项 | 说明 |
|---|---|
| 腾讯是否有 | **无**（已核对 TencentDB-Agent-Memory 源码） |
| 路径 | `_workspace/events.jsonl`（session workspace） |
| 典型事件 | `artifact_produced`、`user_turn`、`assistant_turn`（v5 遗留） |
| 用途 | **媒体/文件产出物跨轮恢复**；`FileCatalogRendererImpl` → `<files>` manifest |
| 与 offload jsonl | **完全不同文件**：offload 在 `.memory/context-offload/.../offload-{sessionId}.jsonl` |
| 与 episodic | **无关**：episodic 在 SQLite `l1_records`，不是 events 流 |
| MemoryPipeline 读？ | **否**（ContextInjector / AutoRecall / MmdInjector 均不读） |
| v5「events 为真相源」 | **v7 废弃**；`MemoryServiceImpl` replay 移出记忆主链路 |

**agent_file_metadata**

| 字段 | 用途 |
|---|---|
| `file_id` / `file_path` | 连接文件系统路径与产出索引 |
| 是否记忆 oracle | **否** |
| 写入 | 图片/视频工具回调 `ArtifactCapture` |
| 读取 | `<files>` manifest、用户下载 |

---

#### 7.4.8 读写矩阵（实现速查）

**一次 `after_tool_call`**

| 步骤 | 写 | 读 |
|---|---|---|
| 1. 捕获 ToolPair | — | 内存 buffer |
| 2. 写原文 | `refs/{iso}.md` | — |
| 3. L1 批次完成 | `offload-{sessionId}.jsonl` +1 行 | 已有 jsonl（去重） |
| 4. （可选镜像） | MySQL `conversation_tool_summary` | — |
| 5. artifact（产品层） | `_workspace/events.jsonl` + `agent_file_metadata` | — |

**一次 `think()` / `before_prompt_build`**

| 步骤 | 写 | 读 |
|---|---|---|
| flush L1 | jsonl | pending buffer |
| offload-L3 | 内存 messages；可能 jsonl 标记 | jsonl + token 计数 |
| MmdInjector | — | `state.json` + 活跃 mmd |
| AutoRecall | — | `memory.db` FTS + `persona.md` + `scene_index.json` |
| L4 hydrate | — | Redis → `conversation_context_memory` |

**一次 `agent_end` / core pipeline**

| 步骤 | 写 | 读 |
|---|---|---|
| core-L0 | `l0_conversations` | 本轮消毒消息 |
| core-L1 | `l1_records` + FTS | L0 窗口 |
| core-L2 | `scene_blocks/*.md` + `scene_index.json` | L1 增量 |
| core-L3 | `persona.md` | scene_index + blocks |
| L4 appendTurn | MySQL + Redis | 本轮 messages |

---

#### 7.4.9 与 v5「三层存储」对照

| v5 概念 | v7 对齐后 |
|---|---|
| 主存储层 MySQL（L1/L2/L3/工具/任务） | **降级**：停写或仅镜像；注入改读文件系统+SQLite |
| 沙箱 HTTP（canvas/offload/events） | **升级**：offload/core **真相源**就在 `.memory/` |
| Redis 缓存 | **不变**（L4 过渡） |
| 文件系统 local/sandbox | **统一 API**；线上模式持久化/恢复由 AGS 透明处理 |
| events.jsonl 作记忆真相源 | **明确删除**（§0.0.3b）；产品层可保留 artifact 恢复 |

---

#### 7.4.11 core-L0 双写（JSONL + SQLite）

> **架构修正**：腾讯 **始终**双写；v7 终态与腾讯一致，**不是**「只写 memory.db」。

```mermaid
flowchart LR
  AE["agent_end / finishTurn"] --> SAN["sanitizeText"]
  SAN --> JSONL["conversations/YYYY-MM-DD.jsonl<br/>一行一消息"]
  SAN --> SQL["memory.db · l0_conversations + l0_fts"]
  JSONL --> AUD["审计 / grep / 批迁移"]
  SQL --> FTS["FTS / vec · AutoRecall · L1 抽取"]
```

| 步骤 | 行为 | 腾讯参考 |
|---|---|---|
| 1 | `sanitizeText` 剥离 `<relevant-memories>` 等注入标签 | `sanitize.ts` |
| 2 | `shouldCaptureL0()` 过滤 heartbeat/过短/纯命令 | `l0-recorder.ts` |
| 3 | **先** append JSONL（增量：`afterTimestamp` cursor） | `recordConversation()` |
| 4 | **再** `upsertL0` SQLite（可选 deferred embedding） | `auto-capture.ts` |
| 5 | `captureAtomically` 推进 checkpoint（§7.4.12） | `checkpoint.ts` |

**JSONL 行格式**（flat，一行一消息）：

```json
{"sessionKey":"agent:main:abc","sessionId":"abc","recordedAt":"2026-07-30T10:00:00+08:00","id":"msg_...","role":"user","content":"...","timestamp":1722300000000}
```

**Crispix 实现**：`L0Recorder.java` = JSONL writer；`SqliteMemoryStore.upsertL0()` = DB writer；同一 `finishTurn` 事务边界内顺序调用。

---

#### 7.4.12 Checkpoint · 双命名空间（防 split-brain）

> 腾讯 **分离** runner cursor 与 pipeline 调度状态；Crispix **禁止**混在一个 JSON 里互相覆盖。

**文件**：`.metadata/checkpoint.json`

| 命名空间 | 字段（摘要） | 用途 |
|---|---|---|
| **`runner_states`** | `l0_after_timestamp`、`original_user_message_count`、`last_l1_cursor` | L0 增量采集、L1 抽取输入切片 |
| **`pipeline_states`** | `conversation_count`、`warmup_threshold`、`last_l2_at`、`last_l3_persona_at` | PipelineManager 调度 |

| 机制 | 说明 |
|---|---|
| **原子 capture** | 读 cursor → 写 L0 → 推进 cursor **同一文件锁**（腾讯 `captureAtomically`） |
| **冷启动地板** | `pluginStartTimestamp`：插件启用前的历史 **不**一次性灌入 L0 |
| **分离写入** | pipeline notify **只**改 `pipeline_states`；L0 recorder **只**改 `runner_states` |

**Java 落点**：`CheckpointManager.java`（P4）；单测：并发 agent_end 不丢消息、不重复 INSERT。

---

#### 7.4.13 Retention · Reclaimer（运维闭环）

> 腾讯长期跑 agent 依赖 **目录 GC**；v7 纳入 **P5**（可与灰度同 PR）。

| 组件 | 职责 | 默认 |
|---|---|---|
| **`MemoryReclaimer`** | 过期 offload jsonl/refs/mmd；截断过大 log；prune `sessions-registry` | `offloadRetentionDays=0`（不删） |
| **`MemoryCleaner`** | 按日清理 `conversations/`、`records/`、SQLite 过期 `l0/l1` 行 | `l0l1RetentionDays=0` |
| **安全阀** | `retentionDays ∈ (0,3)` **强制视为 0**（与腾讯一致，防误删） | — |

**触发**：定时任务（如 24h）+ 可选 `@PreDestroy` shutdown flush（pipeline 3s 超时）。

**AGS 注意**：reclaimer **只删 `.memory/` 下**过期文件；不触碰 `_workspace/events.jsonl`（产品层）。

---

#### 7.4.10 迁移、共存与回滚

> **工程清单**：§6.0–§6.9 · **排期门禁**：§15.3 · **DBA 终态表**：§1.4.2

| 阶段 | 策略 | MySQL 记忆域 |
|---|---|---|
| **Phase 1** | 新建 `.memory/context-offload/` 写路径；旧 `_workspace/offload/` 不自动迁移 | tool_summary **主写 jsonl**；表停写或异步镜像（§7.4.5） |
| **Phase 2–3** | mmd/state 上线 | **停写** task_state；L4 summary 可对 aligned 关闭 |
| **Phase 4** | core 上线；`fact_card` → SQLite 批迁移（§13.4）；**L0 双写** | **停写** scene/user_persona/fact_card |
| **Phase 5 灰度** | `tencent_aligned=true` 按 userId 开；**MemoryReclaimer** | aligned：**注入零读**记忆六表 |
| **Phase 6** | L4 软退役（§6.6） | **记忆域零 MySQL**；表可归档不 DROP |
| **回滚** | flag=false（§18.3） | 恢复 MySQL 读路径；**不删** `.memory/` |

**验收检查**（与 §6.9 对齐）：

1. 同一 tool_call 后，`refs/` 有文件且 jsonl 行 `result_ref` 指向正确
2. **P5+ aligned**：注入 prompt **不查** `conversation_tool_summary` 及五 layer 表
3. 第二 session 同一 userId 能 recall 到 `memory.db` 中 episodic/instruction
4. `tencent_aligned=true` 时 **不注入 L4 summary**，30 轮会话仍过 618 场景（P5）
5. **P6**：新 conversation **无**六表 INSERT；§1.4.2 八表终态签字

---

## 10. Hook 映射与数据流

腾讯以 OpenClaw 插件挂 hook；Crispix 在 Agent 循环**固定位置显式调用**，触发时机与顺序必须一致。

### 8.1 短期记忆（6 个 hook）

| # | 腾讯 hook | 行为摘要 | Crispix 挂载点 |
|---|---|---|---|
| 1 | `before_tool_call` | 缓存 params | `act()` 执行工具**前** |
| 2 | `after_tool_call` | ToolPair 入 buffer；**maybeUpdateMmdInMessages**；快速 L3 估算；pending≥4 强制 L1 | `act()` 工具返回**后** |
| 3 | `llm_output` | 日志 | 可选 |
| 4 | `llm_input` | 缓存文本与 overhead（**不做 L3**） | `think()` 发起 LLM 前 |
| 5 | `before_agent_start` | L1.5 任务转移；**offload-L4 skill（腾讯 backend 模式 · V1 跳过）** | 每轮 `run(query)` 开始 |
| 6 | `before_prompt_build` | 冲刷 L1；**L1.5（非 llm_input）**；完整 L3；MMD 注入 | `think()` 组 prompt **前** |

### 8.2 长期记忆（4 个 hook）

| # | 腾讯 hook | 行为摘要 | Crispix 挂载点 |
|---|---|---|---|
| 1 | `before_prompt_build` | auto-recall（5s 超时） | 与 offload #6 同段，**先 recall** |
| 2 | `before_message_write` | sanitize 剥离注入标签 | 消息落库前 |
| 3 | `agent_end` | L0 落库 + pipeline notify | `finishTurn()` |
| 4 | `shutdown` | 停机 flush（3s 超时） | `close()` / `@PreDestroy` |

### 8.3 think() 内顺序（关键）

```
1. auto-recall（≤5s，超时跳过）
2. fire-and-forget 冲刷 pending offload-L1（acquireL1Lock）
3. offload-L1.5 TaskBoundary（**仅此处 + assemble**，不在 llm_input）
4. 完整 offload-L3（fast-path 重放优先；QUICK-SKIP 见 §9.5）
5. MmdInjector 覆盖式注入（think 前）
6. memoryPipeline.prompt().build()
7. 缓存 system/user + overhead（llm_input 语义）
```

> **after_tool_call** 另路：`maybeUpdateMmdInMessages` fingerprint 刷新（§9.6），与 think 前注入 **互补**。

### 8.4 注入位置映射

| 腾讯 | Crispix |
|---|---|
| appendSystemContext → system 尾 | `InjectionResult.append` → `{{user_persona}}` / `{{scene}}` |
| prependContext → user 前缀 | `InjectionResult.prepend` → `{{recalled_memory}}` |

---

## 11. 短期记忆子系统规格（Context Offload）

> **本章写法**：每个模块统一回答 **为什么做 · 怎么做 · 做了什么效果**。机制原理与图解见 §6；数据契约见附录 A/B；**内务 LLM 提示词**见附录 C.1（不进主 Agent system prompt）。
>
> **命名提醒**：本章 offload-L1/L1.5/L2/L3 ≠ 第十章 core-L1/L2/L3。

### 9.0 模块总览与协作关系

```mermaid
flowchart TB
  subgraph INPUT["输入"]
    TP["ToolPair<br/>工具名+参数+结果+timestamp"]
    UM["用户新消息"]
  end

  subgraph PIPE["短期记忆流水线"]
    S["OffloadStorage<br/>refs/jsonl/mmd/state"]
    L1["offload-L1 摘要"]
    L15["offload-L1.5 门神"]
    L2["offload-L2 画布"]
    L3["offload-L3 压缩"]
    INJ["MmdInjector"]
    ST["OffloadStateManager"]
  end

  TP --> L1
  L1 --> S
  UM --> L15
  L15 --> ST
  L15 --> L2
  S --> L2
  L2 --> S
  S --> L3
  ST --> INJ
  S --> INJ
  L3 --> INJ

  INJ --> OUT["主 Agent 可见：<br/>current_task_context + 压缩后 messages"]
```

| 模块 | 为什么需要 | 效果一句话 |
|---|---|---|
| OffloadStorage | 工具原文不能常驻上下文 | L0/L1/L2 三形态落盘，可下钻 |
| offload-L1 | 原文 token 太大 | 一行摘要 + score + 指针 |
| offload-L1.5 | 多任务/闲聊需分流 | 长任务才建画布；boundary 防错绑 |
| offload-L2 | 线性摘要丢拓扑 | mmd 图结构；+15~18pp 完成率 |
| offload-L3 | 窗口仍会满 | 省 31–33% token；留指针不丢信息 |
| MmdInjector | 磁盘上的图 LLM 看不到 | 每轮 Focus 层注入 doing 节点 |
| OffloadStateManager | 压缩决策需跨轮记忆 | fast-path 重放；切 session 重建 |

---

### 9.1 OffloadStorage · 三形态落盘

#### 为什么做

主 Agent 的 `messages[]` 不能无限 append 工具原文。必须把**全文、摘要、图结构**拆到磁盘，上下文里只留指针和活跃画布——这是「无限画布」的工程基础。

#### 怎么做

```mermaid
flowchart LR
  W1["writeRefMd<br/>refs/{iso}.md"] --> W2["appendOffloadEntries<br/>offload-{session}.jsonl"]
  W2 --> W3["writeMmd / patchMmd<br/>mmds/{NNN}-{label}.mmd"]
  W4["writeState<br/>state.json"] --> W4
  W2 --> W4
```

| 操作 | API 语义 | 关键点 |
|---|---|---|
| 写 L0 | `writeRefMd` | **L1 调 LLM 之前**必写；返回 `refs/...` 相对路径 |
| 写 L1 | `appendOffloadEntries` | 逐行 JSON；`tool_call_id` 去重；snake_case |
| 写 L2 | `writeMmd` / patch | 每长任务一文件；元数据行 `%%{taskGoal...}%%` |
| 读 | `readOffloadEntries` / `readRefMd` | jsonl 容错解析；死行跳过 |

#### 做了什么效果

- 任意工具结果可 **O(1) 定位**到 refs 原文；
- jsonl 行与 runtime message 通过 `tool_call_id` 对齐，供 L3 mild 替换；
- 与腾讯数据格式互操作，可用对方脚本校验。

**Crispix 落点**：`AgsSandboxManager` 映射 `appendLine/readFile/writeFile`；目录 `.memory/context-offload/{agent}/`。**完整路径、workspaceId 规则、MySQL 停写策略见 §7.4**。

---

### 9.2 offload-L1 · 工具结果摘要

#### 为什么做

单次 `web_search` / `read_file` 常返回 **数千–数万 token**。若不摘要，10 轮工具调用即可撑爆 200k 窗口；但若只删不留指针，模型无法再核对细节。

#### 怎么做

```mermaid
sequenceDiagram
  participant Act as after_tool_call
  participant Buf as OffloadBuffer
  participant Ref as writeRefMd
  participant LLM as 内务 LLM（非主 Agent）
  participant JL as offload.jsonl

  Act->>Buf: ToolPair 入 buffer
  alt pending ≥ 4 或 think 前 flush
    Buf->>Ref: 每 pair 先写 refs/*.md
    Buf->>LLM: 批≤5 + recentMessages 上下文
    Note over LLM: System: L1_SYSTEM_PROMPT<br/>附录 C.1
    LLM-->>Buf: JSON[{tool_call,summary,score,...}]
    Buf->>JL: append 一行 OffloadEntry
  end
```

| 参数 | 值 | 说明 |
|---|---|---|
| 强制触发 | pending ≥ **4** | `forceTriggerThreshold` |
| LLM 单批 | **5** | `L1_BATCH_SIZE`（≠ flush 取走上限 20） |
| 截断 | params 500 / result 2000 | 超长标 `[NEEDS_COMPRESS]` |
| 重试 | 3 次 / chunk | 失败降级 `[L1 degraded]`，score=0 |
| **L1 mutex** | `acquireL1Lock()` | 防 `after_tool_call` 与 `before_prompt_build` **双 flush** |
| **HEARTBEAT 过滤** | 含 `HEARTBEAT.md` 的 pair **丢弃** | 对齐腾讯 `index.ts` |
| **JSONL 四层防御** | sanitize → validateEntry → parseJsonlSafe | 坏行 skip，不 corrupt 全文件 |

**内务 Prompt**：`L1_SYSTEM_PROMPT` + `buildL1UserPrompt` → **附录 C.1**（主 Agent **不**看到此 prompt）。

#### 做了什么效果

| 指标 | 无 L1 | 有 L1 |
|---|---|---|
| 单条 tool_result 在上下文 | 数千 token | mild 后 ~50 token + 指针 |
| 细节可恢复性 | 删即没 | `result_ref` → refs 全文 |
| 压缩决策 | 无 score | score 0–10 驱动 mild 级联 |

---

### 9.3 offload-L1.5 · 任务边界判定

#### 为什么做

同一会话会穿插**闲聊、短问答、多个长任务**。若无门神，要么每条工具都进画布（token 反增），要么新任务画布混入旧 tool_call（进度混乱）。

#### 怎么做

```mermaid
flowchart TB
  START["每轮 run(query) 开始"] --> IN["组装三源输入"]
  IN --> R1["recentMessages"]
  IN --> R2["currentMmd 全文"]
  IN --> R3["availableMmds ≤10"]
  R1 & R2 & R3 --> LLM["内务 LLM<br/>L15_SYSTEM_PROMPT 附录 C.1"]
  LLM --> J["TaskJudgment 五字段"]
  J --> APP["handleTaskTransition"]
  APP --> A1["延续 → 激活 continuationMmdFile"]
  APP --> A2["新长任务 → createNewMmd"]
  APP --> A3["短任务/完工 → activeMmd=null"]
  APP --> B["pushBoundary(startIndex)"]
  B --> SET["l15Settled=true"]
```

**`isLongTask=false`** → 永不 `createNewMmd`；全程仅 refs+jsonl 两层。

**内务 Prompt**：`L15_SYSTEM_PROMPT` → **附录 C.1**。

#### 做了什么效果

| 场景 | 无 L1.5 | 有 L1.5 |
|---|---|---|
| 「你好」 | 可能误建 mmd | 不建画布 |
| 「继续 618 主图」 | 重搜竞品 | `isContinuation` 激活旧 mmd |
| 新任务边界 | 旧 tool 进新图 | `boundary.startIndex` 隔离 |

**失败兜底**：1 次重试（3s）→ failSafe：`pushBoundary(short)`、`activeMmd=null`、`l15Settled=true`。

**边缘行为（对齐腾讯 · P2 必实现）**：

| 行为 | 说明 |
|---|---|
| **`l15PromptHash` 去重** | 同轮三源输入 hash 不变 → **跳过**重复 L1.5 LLM |
| **`task_switch_flush`** | 任务切换时旧 MMD 残留 null entries → **强制 L2** `task_switch_flush` |
| **`l15ConsecutiveNullCount`** | 连续 null 判次追踪；辅助 failSafe |
| **L2 门控** | L2 必须 `l15Settled`；**60s** 超时强制 settle |
| **internal session 排除** | sessionKey 匹配 `/memory-.*-session-\d+/` → **跳过** offload+core |

**`l15Boundaries`**：仍 **内存态**（V1 不持久化 boundary）；切 session 清空 — 与腾讯一致。

---

### 9.4 offload-L2 · Mermaid 画布维护

#### 为什么做

L1 摘要是**线性的**；长任务需要**并行分支、汇总节点、blocked 墓碑**表达进度拓扑。腾讯实验：相对「只卸载」再提升 ~15–18pp 完成率。

#### 怎么做

```mermaid
flowchart TB
  TR["checkL2Trigger"] --> C1{"null 条目 ≥4?"}
  TR --> C2{"距上次 L2 ≥300s?"}
  C1 -->|是| RUN
  C2 -->|是且默认有新 null| RUN
  RUN["runL2WithBackend"] --> MARK["null → wait 领取"]
  MARK --> LLM["内务 LLM<br/>L2_SYSTEM_PROMPT 附录 C.1"]
  LLM --> PATCH["replace_blocks 从后往前<br/>或 write 全量"]
  PATCH --> MAP["node_mapping 回填 jsonl.node_id"]
```

| 项 | 值 |
|---|---|
| 前置条件 | boundary=**long** 且有 targetMmd |
| 批上限 | 30 条 / 次 |
| wait 重试 | ≥ **120s** |
| 硬约束 | 每个新 tool_call_id 进 node_mapping（prompt 约束） |

**内务 Prompt**：`L2_SYSTEM_PROMPT` → **附录 C.1**。

#### 做了什么效果

- 主 Agent 每轮看到 **doing 焦点节点**（经 MmdInjector）；
- jsonl 行与 mmd 节点 **1:N 归属**；
- 磁盘 mmd ≤4000 字符，控制 Focus 层 token。

---

### 9.5 offload-L3 · 三级上下文压缩

#### 为什么做

即使有摘要，**messages[] 条数**仍随轮次增长。必须在不删指针、不删画布的前提下把占用率压回守卫线以下。

#### 怎么做

```mermaid
flowchart TB
  START["before_prompt_build / after_tool_call"] --> FP["fast-path 重放<br/>confirmed/deleted"]
  FP --> EST{"token 占用?"}
  EST -->|≥85%| AGG["aggressive one-shot 删头"]
  AGG --> COMP["历史 mmd 补偿 _mmdInjection"]
  EST -->|≥50%| MILD["mild score 级联 7→1<br/>扫描前 70% 消息"]
  EST -->|≥95% 或 stalled| EMG["emergency 三级兜底"]
  MILD --> W["jsonl.offloaded=true"]
  AGG --> D["offloaded=deleted"]
```

| 级别 | 触发 | 核心行为 | 效果 |
|---|---|---|---|
| mild | ≥50% | 摘要替换 tool_result 正文 | 消息还在，token 大降 |
| aggressive | ≥85% | 删最旧整条 + 历史 mmd 补偿 | 方向感不丢 |
| emergency | ≥95% | 头删→尾删→截断 2000 字 | 极端兜底 |

**L3 边缘行为（对齐腾讯 · P3）**：

| 行为 | 参数/说明 |
|---|---|
| **QUICK-SKIP** | 估 token < mild 阈值且非 aligned 紧急 → 跳过精确 tiktoken；**连续 5 次**强制精确计数 |
| **orphan tool_use 修复** | aggressive 删 assistant 时 strip 已删 message 内 **悬空 tool_use** block |
| **user 消息保护** | aggressive 遇 user 消息 stall → **强制 emergency** |
| **`defaultSystemOverheadRatio`** | **0.12** — token 估算加 system 开销 |
| **`l2TimeTriggerRequiresNewOffload`** | **true** — 300s L2 触发需有新 offload 行 |
| **`mildCurrentTaskRatio`** | 腾讯 **未接线**；v7 **不对齐**（附录 E#5） |

**Token 计数**：默认 `tiktoken` · `cl100k_base`（非 o200k）；可选 heuristic `中文/1.7 + 其余/4`。

**豁免**：`_mmdContextMessage` / `_mmdInjection` 永不作为删改候选。

#### 做了什么效果

- 长任务 token **省 31–33%**（与画布联用）；
- `dangling_pointer_count = 0`：删正文但 refs/jsonl 仍有效；
- 多数轮次 fast-path **零 LLM 调用**。

---

### 9.6 MmdInjector · 活跃画布注入

#### 为什么做

mmd 在磁盘上，主 Agent **默认看不见**。必须把活跃任务图注入 `messages[]`，且全局**唯一**、与 L1.5 生命周期同步，避免闪烁或空窗。

#### 怎么做

```mermaid
sequenceDiagram
  participant L15 as L1.5 完成
  participant INJ as MmdInjector
  participant MSG as messages[]

  Note over INJ: l15Settled=false 时保留旧画布
  L15->>INJ: l15Settled=true
  INJ->>MSG: removeMmdMessages（删旧标记）
  INJ->>MSG: 插入一条 _mmdContextMessage
  Note over MSG: 内容=附录 C.2<br/>current_task_context 模板
```

| 规则 | 说明 |
|---|---|
| 覆盖式 | 先删后插，全局仅一条活跃画布 |
| 插入点 | 最新 user 之后；不切断 tool 对 |
| 模板 | **附录 C.2**（逐字照抄） |
| **after_tool_call 刷新** | `maybeUpdateMmdInMessages()`：fingerprint 比对磁盘 mmd → **同轮**更新 messages 内快照（不等 think） |
| **aggressive 补偿** | 删旧消息后 `buildHistoryMmdInjection()` 注入 meta-only 历史 mmd（§8.4.3） |

#### 做了什么效果

主 Agent **每轮 Focus 在 doing 节点**上续作；与 `<relevant-memories>` 分工明确——**进程权威是画布**。

---

### 9.7 OffloadStateManager · SessionRegistry · 会话切换

#### 为什么做

L3 的 confirmed/deleted 集合、boundary、pending buffer 等是**内存态**；多 session 热切换时必须 **LRU 限内存** + 从 jsonl **重建**压缩状态，否则决策错乱或 OOM。

#### 怎么做

**SessionRegistry**（对齐 `session-registry.ts`）：

| 项 | 值 |
|---|---|
| LRU 上限 | **20** 个 session 热态 `OffloadStateManager` |
| 注册表 | `sessions-registry.json` 持久 sessionKey → sessionId |
| 切换 | `switchSession(sessionKey)` → 命中 LRU 或 evict 最久未用 |

**`switchSession` 重建序列**：

1. 重建 `StorageContext`（agent 级目录不变）
2. 从 `offload-{sessionId}.jsonl` 重建 `confirmedOffloadedIds` / `deletedOffloadedIds` / `processedToolCallIds`
3. **清空** `l15Boundaries`（boundary 不持久化）
4. `entryCounter` = jsonl 行数

**SessionSerialExecutor**：同 sessionId 全部写操作进单线程队列（等价腾讯 Node 单线程 + L1 mutex）。

**internal session**：匹配 `/memory-.*-session-\d+/` 的 sessionKey — **跳过** offload 写与 core capture（记忆模块自调用会话）。

#### 做了什么效果

- 并发 Plan slave 不写丢 jsonl；
- fast-path 重放 O(n) 决定多数轮是否跑完整 L3。

---

### 9.8 内务 LLM 通道（MemoryLlmClient）

| 项 | 腾讯 | Crispix |
|---|---|---|
| 用途 | offload-L1 / L1.5 / L2 的小模型调用 | 同 |
| temperature | **0.2** | 由 0.01 改为 0.2 |
| timeout | **120s** | 由 60s 改为 120s |
| 重试 | **不在 client**；L1 chunk×3、L1.5×1 | 同 |

**与主 Agent 关系**：内务 LLM 是**后台摘要/判边界/维护画布**的独立调用；其 Prompt 见附录 C.1，**不会**拼进主 Agent 的 system prompt。

---

## 12. 长期记忆子系统规格（Memory Core）

> 每个 core 模块同样按 **为什么 · 怎么做 · 效果** 说明。**core-L1/L2/L3 的 System Prompt 全文**见 **附录 G**；本章 §12.10 说明它们如何变成**主 Agent 可见**的 prompt 块。

### 10.0 模块总览

```mermaid
flowchart TB
  subgraph WRITE["写入路径（agent_end 后异步）"]
    CAP["AutoCapture"] --> L0["core-L0 原文落库"]
    L0 --> PM["PipelineManager"]
    PM --> L1["core-L1 抽取<br/>附录 G.1"]
    L1 --> DED["L1Deduper"]
    DED --> DB["l1_records + FTS"]
    PM --> L2["core-L2 场景<br/>附录 G.2"]
    L2 --> SB["scene_blocks/*.md"]
    PM --> L3["core-L3 画像<br/>附录 G.3"]
    L3 --> P["persona.md"]
  end

  subgraph READ["读取路径（每轮 think 前）"]
    AR["AutoRecall ≤5s"] --> DB
    AR --> P
    AR --> SB
    AR --> INJ["注入主 Agent prompt"]
  end
```

---

### 10.1 core-L0 · 对话原文采集（JSONL + SQLite 双写）

#### 为什么做

结构化记忆（L1）会丢细节；需要 **可检索的全文存档** 供 `tdai_conversation_search` 按需下钻，也作为 L1 抽取的输入源。腾讯用 **双路径**：JSONL 便于 audit/grep；SQLite 便于 FTS/向量。

#### 怎么做

- Hook：`agent_end`（`finishTurn` 成功）→ **顺序双写**（§7.4.11）：
  1. `conversations/YYYY-MM-DD.jsonl` — 一行一 message（flat JSONL）
  2. `memory.db` · `l0_conversations` + `l0_fts`
- **不注入**主 Agent 上下文（除非用户/tool 主动 search）
- cursor：`runner_states.l0_after_timestamp` + `pluginStartTimestamp` 冷启动地板
- `before_message_write`：剥离 `<relevant-memories>` 等再落 L0（§10.7）

#### 做了什么效果

- 跨 session 可查「某句原话怎么说的」（FTS 或 JSONL grep）
- L1 抽取有完整 `message id` / timestamp 可对齐
- 运维可 **只拷 JSONL** 做合规归档，不拆 SQLite

---

### 10.2 core-L1 · 情境切分 + 记忆提取

#### 为什么做

对话是流式的，直接全文检索噪音大。必须先**切情境**、再抽 **persona/episodic/instruction**，并用 priority 丢弃低价值条目——否则 `<relevant-memories>` 充满碎片。

#### 怎么做

```mermaid
flowchart LR
  MSG["新消息 msg_101..120"] --> LLM["内务 LLM 一次调用"]
  LLM --> OUT["JSON 数组 per scene"]
  OUT --> S1["scene_name + message_ids"]
  OUT --> M["memories[]<br/>type/priority/content"]
  M --> FILT["priority 阈值丢弃"]
  FILT --> DED["L1Deduper 可选"]
  DED --> DB["INSERT l1_records"]
```

| 触发 | warmup 1→2→4→5；idle **600s**；每 **5** 轮 |
|---|---|
| **System Prompt** | **附录 G.1**（`EXTRACT_MEMORIES_SYSTEM_PROMPT`） |
| **User Prompt** | `formatExtractionPrompt`（上一情境+背景+待提取） |

#### 做了什么效果

| 无 core-L1 | 有 core-L1 |
|---|---|
| 第二 session 像陌生人 | 品牌色/规范可召回 |
| 记忆噪音大 | priority<50/60/70 丢弃 |
| 无 scene_name | L2 场景块可对齐 |

PersonaMem **48%→76%** 的主要输入层。

---

### 10.3 PipelineManager · 抽取调度与 Checkpoint

#### 为什么做

L1/L2/L3 都是 **CPU/LLM 重操作**，不能每轮同步跑。需要 warmup 早出记忆、idle 收口、L2 **只降不升** 防饿死；且 **L0 cursor 与 pipeline 计数器不能互相覆盖**（§7.4.12）。

#### 怎么做

**调度**（`pipeline_states`）：

```mermaid
gantt
  title Pipeline 调度（见 §8.5.4）
  dateFormat X
  axisFormat %s
  section L1
  warmup 1→2→4→5 :a1, 0, 10
  idle 600s :a2, 6, 7
  section L2场景
  L1后+10s :b1, 5, 6
  900-3600s只降不升 :b2, 6, 10
  section L3画像
  首场景/≥50条 :c1, 7, 10
```

#### 做了什么效果

- 新 session **第 2 轮**即可有 L1 记忆（warmup）；
- 用户切走再回来前 idle 强制抽完；
- 冷 session 仍会在 900–3600s 内生成场景块。

---

### 10.4 core-L2 · 场景块整合

#### 为什么做

L1 是**碎片化**条目；跨多轮 episodic 需要融合成**连贯叙事**（scene diary），否则 recall 只有句子没有故事线。

#### 怎么做

- 触发：Pipeline L2 runner（L1 后 10s；900–3600s 窗口）；
- LLM + 沙箱工具（read/write/edit），**仅能**操作 `scene_blocks/`；
- **System Prompt**：**附录 G.2**（`buildSceneSystemPrompt(15)`）；
- 策略：UPDATE > MERGE > CREATE；合并后旧文件 `write [DELETED]`；
- 产出：`scene_blocks/{名}.md` + `scene_index.json`（工程 sync）。

#### 做了什么效果

- `<scene-navigation>` 注入**绝对路径 + 热度**；
- LLM 用 read_file 读场景全文——与短期四层找回同构；
- 场景 ≤15，控 stable 块体积。

---

### 10.5 core-L3 · 用户画像

#### 为什么做

`<relevant-memories>` 每轮都变，不适合放稳定身份/习惯。需要 **persona.md** 作为 stable 块注入 system 尾，服务 Prompt Cache。

#### 怎么做

| 触发（优先级从高到低） | 条件 |
|---|---|
| 显式请求 | `request_persona_update` |
| 冷启动 | 有场景、无 persona |
| 首场景 | scenes_processed=1 |
| 批量 | memories_since_last ≥ **50** |

- LLM write/edit **仅** `persona.md`（≤2000 字符）；
- **System Prompt**：**附录 G.3**（`PERSONA_SYSTEM_PROMPT`）。

#### 做了什么效果

- 第二 session **不重问**品牌色、输出规范；
- instruction 多次命中后可**晋升**进 persona，减 dynamic 块重复。

---

### 10.6 AutoRecall · 召回与注入

#### 为什么做

不能把所有 l1_records 塞进 prompt。每轮按 user 问题 **hybrid 检索 Top5**，且必须 **stable/dynamic 拆分** 保 Cache。

#### 怎么做

```mermaid
flowchart TB
  U["user 本轮文本"] --> SAN["sanitizeText 剥标签"]
  SAN --> HY["hybrid: FTS5 + optional vec"]
  HY --> RRF["RRF k=60 融合"]
  RRF --> TH["scoreThreshold 0.3"]
  TH --> SPLIT["注入拆分"]
  SPLIT --> ST["appendSystemContext<br/>persona+scene-nav+tools-guide"]
  SPLIT --> DY["prependContext<br/>relevant-memories"]
```

| 块 | 注入位置 | 模板 |
|---|---|---|
| `<user-persona>` | system **尾部** | persona.md 正文 |
| `<scene-navigation>` | system 尾部 | generateSceneNavigation |
| `<memory-tools-guide>` | system 尾部 | auto-recall.ts L35-48 |
| `<relevant-memories>` | user **前缀** | auto-recall.ts L207-208 |

**超时**：整链路 **5s** race；超时跳过，不阻塞 think。

#### 做了什么效果

- stable 前缀可 **Prompt Cache**；
- dynamic 召回不拖累 persona/scene；
- 小语料 BM25 信任排序特例保召回率。

---

### 10.7 AutoCapture + Sanitize

#### 为什么做

- **Capture**：没有 L0 就没有抽取原料；
- **Sanitize**：注入块若落库再被召回 → **记忆污染回路**。

#### 怎么做

- `agent_end` → L0 + `pipelineManager.notifyConversation()`；
- `before_message_write` → 剥离 `<relevant-memories>` 等标签再存 L0/History。

#### 做了什么效果

L0 干净；召回不会把上一轮注入误当用户说的话。

---

### 10.8 记忆工具（主 Agent 可用）

| 工具 | 为什么 | 怎么做 | 效果 |
|---|---|---|---|
| `tdai_memory_search` | 注入片段不够 | FTS/hybrid 查 L1 | 偏好/事件/规则 |
| `tdai_conversation_search` | 需原话/时间线 | 查 L0 | 原文核对 |
| read_file(场景路径) | 需完整故事 | scene-navigation 给路径 | 渐进披露 |

合计 ≤3 次/轮：**memory-tools-guide 文案约束**（附录 C.2 / §12.10）。

---

### 10.9 SqliteMemoryStore + FTS

#### 为什么做

召回排序必须与腾讯 **FTS5 BM25** 一致，否则 hybrid 结果不可对标。

#### 怎么做

- `buildFtsQuery`：jieba cutForSearch → 停用词 → `"token" OR ...`；
- 写入 `tokenizeForFts` 存分词列，`content_original` UNINDEXED 存原文。

#### 做了什么效果

Java vs TS **top5 对拍**可过；provider=none 时 hybrid=keyword-only。

**存储落点**：`memory.db` 位于 user 级 workspace（`workspaceId=userId`）的 `.memory/memory-tdai/`；详见 **§7.4.4**。

**向量检索**：V1 `embedding.provider=none`，仅 FTS5；将来扩展见 **附录 H**（非优先）。

---

### 10.10 主 Agent Prompt 完整组装规范

> **关键区分**：本系统里有 **两类 LLM**——
>
> | 角色 | 谁 | Prompt 从哪来 | 主 Agent 是否可见 |
> |---|---|---|---|
> | **主 Agent** | 用户对话的 ReAct/Plan 模型 | §12.10 下方组装 | — |
> | **内务 LLM** | offload-L1/L1.5/L2、core-L1/L2/L3 | 附录 C.1、附录 G | **不可见**（后台异步） |
>
> 用户看到的「记忆增强」= 内务 LLM **产出物**被注入主 Agent prompt，而非把内务 Prompt 拼进去。

#### 10.10.1 Prompt 分层总图

```mermaid
flowchart TB
  subgraph SYS["system 消息（单条字符串）"]
    direction TB
    BASE["① Crispix Base System Prompt<br/>角色/工具/安全/业务规则"]
    STABLE["② 记忆 stable 块（appendSystemContext）"]
    P["<user-persona>"]
    SN["<scene-navigation>"]
    MG["<memory-tools-guide>"]
    BASE --> STABLE
    STABLE --> P
    STABLE --> SN
    STABLE --> MG
  end

  subgraph MSGS["messages[] 数组"]
    direction TB
    H["③ 历史消息（可被 L3 压缩/替换）"]
    MMD["④ <current_task_context><br/>_mmdContextMessage 标记"]
    TU["⑤ tool_use / tool_result 对"]
    TR["⑥ 部分 tool_result 已变摘要指针"]
  end

  subgraph USER["user 消息（本轮）"]
    direction TB
    PRE["⑦ <relevant-memories> prepend"]
    Q["⑧ 用户实际问题"]
    PRE --> Q
  end

  SYS --> LLM["主 Agent LLM 一次 think()"]
  MSGS --> LLM
  USER --> LLM
```

| 层 | 内容 | 来源模块 | 变不变 | 何时缺失 |
|---|---|---|---|---|
| ① Base | Agent 人设与工具说明 | Crispix 宿主 | 基本稳定 | 永有 |
| ② persona | `<user-persona>` | core-L3 | 跨 session 稳定 | 首 session 可能无 |
| ② scene-nav | `<scene-navigation>` | core-L2 索引 | 较慢变 | 无场景时无 |
| ② tools-guide | `<memory-tools-guide>` | auto-recall 常量 | **固定** | 有 recall 能力即有 |
| ④ canvas | `<current_task_context>` | MmdInjector | 每轮变 | isLongTask=false |
| ⑦ memories | `<relevant-memories>` | core-L1 召回 | **每轮变** | 无匹配时无 |
| ③–⑥ | 压缩后历史 | offload-L3 | 每轮变 | 永有（长短不同） |

#### 10.10.2 Crispix 模板占位符映射

```text
system_prompt =
  {CRISPIX_BASE_SYSTEM}           // 现有 Agent 系统指令
  + InjectionResult.append          // stable 记忆块，顺序固定：
      <user-persona>...</user-persona>
      <scene-navigation>...</scene-navigation>
      <memory-tools-guide>...</memory-tools-guide>

user_message =
  InjectionResult.prepend           // dynamic 块
      <relevant-memories>...</relevant-memories>
  + 用户原始 query

messages[] =
  ... 历史 ...
  + [可选] 一条 _mmdContextMessage  // <current_task_context> 整块
  + ... 最近 tool 循环 ...
```

Hook 顺序（§10.3）：**先 auto-recall → 再 L1 flush → L3 → MmdInjector → build prompt**。

#### 10.10.3 长会话 · 主 Agent 完整 System Prompt 示例

以下为 **主 Agent 唯一 system 消息**的示意（`{CRISPIX_BASE}` 用省略号代替 Crispix 业务指令）：

```text
{CRISPIX_BASE_SYSTEM — 例：你是 Crispix 电商设计 Agent，可使用 web_search、image_gen、read_file…}

<user-persona>
# User Narrative Profile

> **Archetype**: 谨慎型天猫视觉卖家，重规范、重方向选择

> **Basic Information**
 - 天猫手机壳类目卖家，主做 618 大促主图

> **Long-term Preferences**
    - 偏好暖色、简约、白底主图
    - 习惯先确认方案再执行，需 2–3 个方向

## 📖 Chapter 1: Context & Current State
李老板长期经营天猫手机壳店铺，当前聚焦 618 主图方案……

## 🤖 Chapter 3: Interaction & Cognitive Protocol
### 3.1 How to Speak
直接、结构化；先给方向再细修……
</user-persona>

<scene-navigation>
## 可用场景
- /home/user/.memory/memory-tdai/scene_blocks/618-Tmall-Main-Image.md  🔥🔥🔥  （4 条记忆，更新 2026-07-30）
- /home/user/.memory/memory-tdai/scene_blocks/Logistics-Template.md  🔥  （1 条记忆）
</scene-navigation>

<memory-tools-guide>
## 记忆工具调用指南

当上方注入的记忆片段不足以回答用户问题时，可主动调用以下工具获取更多信息：

- **tdai_memory_search**：搜索结构化记忆（L1），适用于回忆用户偏好、历史事件节点、规则等关键信息。
- **tdai_conversation_search**：搜索原始对话（L0），适用于查找具体消息原文、时间线、上下文细节；也可用于补充或校验 memory_search 的结果。
- **read_file**（Scene Navigation 中的路径）：当已定位到相关情境，且需要该场景的完整画像、事件经过或阶段结论时使用。

### ⚠️ 调用次数限制
每轮对话中，tdai_memory_search 和 tdai_conversation_search **合计最多调用 3 次**。
- 首次搜索无结果时，可换关键词或换工具重试，但总调用次数不要超过 3 次。
- 若 3 次搜索后仍无结果，说明该信息不在记忆中，请直接根据已有信息回复用户，不要继续搜索。
</memory-tools-guide>
```

#### 10.10.4 长会话 · messages[] + user 组装示例

**messages[] 中插入的画布消息**（offload 注入，非 system）：

```text
<current_task_context>
【当前活跃任务的mermaid流程图】这是你最近正在执行的任务的阶段性记录（此条下方的tool use未被汇总，进程可能有延迟，仅供参考）。
**任务目标:** 完成天猫618手机壳主图方案
**任务文件:** 002-618-tmall-main-image.mmd
**节点索引:** 可通过 node_id 在 offload.{sessionid}.jsonl 中查找对应的工具调用记录。如需查看某个节点对应的原始工具调用与完整结果，请在 offload.{sessionid}.jsonl 中找到对应条目的 result_ref 并读取该文件。
```mermaid
%%{ "taskGoal": "完成天猫618手机壳主图方案", "progress": "65", ... }%%
flowchart TD
  002-N1["竞品调研 status: done ..."] --> 002-N3
  002-N2["规范确认 status: done ..."] --> 002-N3
  002-N3["主图 v3 status: doing ..."]
```
标记为 "doing" 的节点是近期焦点（注：可能有延迟，下方的tool use未被统计，仅供参考），"done" 的已完成。请参考此保持方向感，避免重复已完成的工作。
</current_task_context>
```

**本轮 user 消息**（prepend + 实际问题）：

```text
<relevant-memories>
以下是当前对话召回的相关记忆，不代表当前任务进程，仅作为参考：

- [instruction] 用户要求 AI 以后出主图时必须带尺寸标注
- [episodic] 用户（李老板）在 2026-07-30 于天猫店铺确认了主图方案 v3 定稿
- [persona] 用户（李老板）偏好暖色简约风，习惯先给 2–3 个方向供选择
</relevant-memories>

继续把 v3 主图的卖点文案再突出一点
```

**已被 offload-L3 mild 替换的 tool_result（messages 内）**：

```text
[已卸载至记忆] web_search → node_id=002-N1，tool_call_id=toolu_01CompetitorSearch
摘要：竞品价带39-89元，暖色简约为主流，白底占比高
（完整结果见 result_ref: refs/2026-07-30T10-05-12p08-00.md）
```

#### 10.10.5 短会话 · 主 Agent Prompt 对比

```mermaid
flowchart LR
  subgraph LONG["长会话 system"]
    B1[Base]
    B2[persona]
    B3[scene-nav]
    B4[tools-guide]
    B1 --> B2 --> B3 --> B4
  end
  subgraph SHORT["短会话 system"]
    S1[Base]
    S2[tools-guide only]
    S1 --> S2
  end
```

| 部分 | 短会话（首访/闲聊） | 长会话（跨 session + 长任务） |
|---|---|---|
| system: persona | ❌ 通常无 | ✅ persona.md |
| system: scene-nav | ❌ | ✅ 有场景索引 |
| system: tools-guide | ✅ | ✅ |
| messages: canvas | ❌ isLongTask=false | ✅ current_task_context |
| user: relevant-memories | ❌ 或 1–2 条 | ✅ 常有多条 |
| messages: 压缩指针 | ❌ 很少 | ✅ mild/agg 后常见 |

**短会话 system 示例**（仅 Base + tools-guide）：

```text
{CRISPIX_BASE_SYSTEM}

<memory-tools-guide>
## 记忆工具调用指南
…（与长会话相同全文）…
</memory-tools-guide>
```

**短会话 user 示例**：

```text
天猫主图一般多大？
```

#### 10.10.6 内务 LLM Prompt 索引（不进主 Agent）

| 调用方 | System Prompt | 作用 |
|---|---|---|
| offload-L1 | 附录 C.1 `L1_SYSTEM_PROMPT` | 工具结果→jsonl 摘要 |
| offload-L1.5 | 附录 C.1 `L15_SYSTEM_PROMPT` | TaskJudgment 五字段 |
| offload-L2 | 附录 C.1 `L2_SYSTEM_PROMPT` | mmd patch + node_mapping |
| core-L1 | 附录 G.1 | 情境切分+三类记忆 |
| core-L2 | 附录 G.2 | scene_blocks 叙事 |
| core-L3 | 附录 G.3 | persona.md |

实现时：**主 Agent system prompt 只包含 §12.10.3–10.10.5 的块**；附录 C/G 供内务 LLM 与 CI diff 使用。

---

---

## 13. Crispix 宿主适配

> **与 §3–§6 关系**：§3 是 today 盘点；§6 是改动清单；本节是 **Phase 4 包结构目标** 与类处置摘要，避免与 §6 重复读。

### 13.1 包结构（Phase 4 目标）

```
com.jd.genie.agent.memory
├── offload/          ← src/offload（dto, storage, L1, L1.5, L2, L3, MmdInjector）
├── core/             ← src/core（store, L0, L1, scene, persona, hooks, pipeline）
└── (pipeline/ …)     # 现有 MemoryPipeline 门面保留，内部换实现
```

完整类清单见 v7 历史版 §28.1 或实施任务拆分。

### 13.2 现有类处置

| 现有能力 | 处置 | MySQL 相关 |
|---|---|---|
| `MemoryPipeline` / `MemoryLlmClient` / `ContextInjector` | **保留**（调参/换内容源） | P4 起读 SQLite+文件；P5 aligned 零读记忆表 |
| `OffloadManagerImpl` | **重写** → 沙箱 jsonl+refs | P1 停写 tool_summary 主路径 |
| `ToolSummaryServiceImpl` | **镜像 optional** | P1 后非注入真相源 |
| `ContextCompressionService` / `ObservationMaskingService` | **停用** | — |
| `MermaidCanvasRendererImpl` | **弃用** | 停写 task_state 关联路径 |
| `TaskStateServiceImpl` | **弃用** → MmdInjector | P2 **停写** task_state |
| `FactExtractor` / `FactCardServiceImpl` | **停写**；迁移三类记忆 | P4 **停写** fact_card |
| `SceneExtractorImpl` | **改写** → scene_blocks | P4 **停写** scene |
| `PersonaGeneratorImpl` / `UserPersonaServiceImpl` | **改写** → persona.md | P4 **停写** user_persona |
| `LayerExtractionPipelineImpl` | **重写** → PipelineManager | P4 写 memory.db |
| L4（`HistoryHydratorImpl` 等） | **P6 退役**；过渡见 §2.3 | P6 **停写** conversation_context_memory |
| `ContextMemoryRepositoryImpl` | P6 NoOp 新会话 | L4 表 |
| `CheckpointManager` / `L0JsonlWriter` / `SessionRegistry` | **P4/P5 新增** | §7.4.11–12 · §9.7 |
| `MemoryReclaimer` | **P5 新增** | §7.4.13 |

### 13.3 并发子任务

```java
// per-session 单线程：同一 sessionId 全部记忆写操作串行
ConcurrentHashMap<String, ExecutorService> perSession;
```

slave 与主 executor 共用 session 队列 → offload.jsonl 全序、L1/L2/L3 见完整工具流。

### 13.4 fact_card 迁移（一次性 · P4 前完成）

| 步骤 | 说明 |
|---|---|
| 1. 导出 | 按 userId 批读 `fact_card` → 分类 preference / episodic / instruction（§13.4 规则） |
| 2. 写入 | preference → `persona.md` 合并；episodic/instruction → SQLite `l1_records` + FTS |
| 3. 校验 | 抽样 100 user：AutoRecall top5 与旧 fact 注入语义等价（人工+自动） |
| 4. 停写 | 迁移完成后 **代码先停写**，表保留只读 30d |
| 5. scene/persona | 同步导出 MySQL 行 → AGS 文件（与 fact 同窗口） |

- preference → persona；带时间动作 → episodic；规则 → instruction
- 电商规格类 → instruction 或 episodic（LLM 批处理重写句式）
- **第四类 fact 不在基线**；对齐稳定后再评估扩展
- **不要求 DROP 表**；见 §6.9 #8

---

## 14. 风险

| 风险 | 影响 | 概率 | 缓解 |
|---|---|---|---|
| 双压缩链路未完全关停 | 高 | 中 | P3 关 ContextCompression；P5 起关 L4 注入；断言仅 offload-L3 |
| L4 过早退役导致长会话丢上下文 | 高 | 中 | P6 门禁：offload-L3 + recall 验收 + 2 周全量 aligned |
| SQLite FTS 与 TS 排序不一致 | 中 | 低 | 检索对拍测试（附录 F oracle） |
| L2 LLM 不稳定导致 wait 堆积 | 中 | 中 | 120s 重试 + 众数兜底；监控 wait 条目数 |
| 并发 slave 仍乱序 | 高 | 低 | SessionSerialExecutor + Phase 1 验收 |
| Prompt 字节漂移 | 高 | 中 | 单测 diff 三个 offload prompt + 注入模板 |
| 灰度回退不完整 | 高 | 低 | `tencent_aligned=false` 一键回旧链路 |
| jieba 分词与 node-rs 差异 | 低 | 中 | 停用词表照抄；召回对拍容忍小差异 |
| **MySQL 停写与注入不同步** | 高 | 中 | §6.0 总表 + flag 分支；§6.9 Code Review 清单 |
| **fact 迁移丢数据** | 高 | 低 | P4 前批处理 + 只读保留 30d；回滚仍可读 MySQL |
| **P6 过早 DROP 记忆表** | 中 | 低 | **禁止** P6 前 DROP；§6.9 建议归档不删 |

---

## 15. 实施计划

> **Phase 划分、架构演进图**：**§0** + **§5–§6**。本节：**排期、门禁、MySQL 退出里程碑、验收 oracle**。
> **记忆域零 MySQL 终态**：§1.4 · **PR 切分**：§6.10 · **DBA 检查**：§6.9。

### 15.1 总排期（约 9 周）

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
  section 灰度退役
  P5 tencent_aligned          :p5, after p4, 7d
  P6 L4退役·记忆域零MySQL      :p6, after p5, 14d
```

| 周次 | Phase | 里程碑 | MySQL 记忆域里程碑 |
|---|---|---|---|
| W1–W2 | P1 | jsonl/refs 上线；PlanSolve 修 pipeline | `tool_summary` **主写迁出** |
| W3–W4 | P2 | mmd 画布；L1.5 门神 | **`task_state` 停写** |
| W5 | P3 | offload-L3；关旧压缩 | L4 summary 注入可对 aligned 关闭 |
| W6–W8 | P4 | memory.db + AutoRecall + 文件 persona/scene | **`fact_card/scene/user_persona` 停写** |
| W9 | P5 | 5%→100% 灰度 | **aligned 用户注入零读记忆 MySQL** |
| W10–W11 | P6 | L4 软退役 | **记忆域零 MySQL（§1.4.2 八表终态）** |

**缓冲**：fact_card 迁移批处理、PlanSolve merge 策略（§21 #7）各预留 3d。

### 15.2 各 Phase 交付包（→ §6 详单）

| Phase | 交付摘要 | 必交付物 | 出口标准 | MySQL 门禁（§6.9） |
|---|---|---|---|---|
| **P1** | §6.1 | PR-1a/b/c；jsonl fixture 测试 | §6.1 验收 4 条 | #1 tool 主写 jsonl |
| **P2** | §6.2 | PR-2a/b；mmd golden 文件 | §6.2 验收 4 条 | #3 task_state 停写 |
| **P3** | §6.3 | PR-3a/b；L3 oracle 测试 | §6.3 验收 3 条 | — |
| **P4** | §6.4 | PR-4a/b/c；迁移脚本；FTS 对拍 | §6.4 验收 4 条 | #4 #5 L1–L3 停写+注入改源 |
| **P5** | §6.5 | PR-5；PlanSolveMemoryIT；Dashboard | §6.5 + 下表 6 项 oracle | #6 aligned 零读 |
| **P6** | §6.6 | PR-6；配置默认关 L4 | §6.6 验收 3 条 + 618 E2E | #7 #8 L4 停写+终态对照 |

### 15.3 Phase 门禁（未通过不得进入下一阶段）

| 从 → 到 | 门禁条件 |
|---|---|
| P1 → P2 | jsonl snake_case 腾讯 parser 校验通过；PlanSolve slave 注入非空 |
| P2 → P3 | 长任务 mmd 注入；**task_state 表 48h 无新行** |
| P3 → P4 | aligned 用户 30 轮无 L4 summary 仍可完成；L3 oracle 20/20 |
| P4 → P5 | FTS top5 对拍；**fact/scene/persona 停写**；第二 session 召回 E2E |
| P5 → P6 | 全量 aligned **2 周**；§19 指标达标；**零 dangling_pointer** |
| P6 → 结项 | 新 session **零 L4**；§1.4.2 八表终态签字；AFM 回归通过 |

### 15.4 对齐验收（机械化 · 腾讯 oracle）

1. offload + core 关键 Prompt / 注入模板与源码 diff 为空
2. PLUGIN_DEFAULTS + 运行时常量单测逐项相等
3. offload.jsonl snake_case 被腾讯解析代码校验
4. L3 压缩 20 组序列 Java vs TS oracle 对拍
5. FTS 检索 top5 对拍
6. `tencent_aligned=false` 回退可用
7. **（P4）** core-L0 JSONL 与 SQLite 行数一致（抽样 audit）
8. **（P5+）** aligned 路径：ContextInjector **无**记忆 MySQL Repository 调用
9. **（P5）** SessionRegistry LRU + internal session 跳过
10. **（P6）** 新 conversation：**无**六表 INSERT；618 30 轮 **零** L4 summary

### 15.5 角色分工（建议）

| 角色 | P1–P3 | P4–P5 | P6 |
|---|---|---|---|
| **后端（memory 包）** | OffloadStorage、L3、mmd | SQLite、AutoRecall、Layer 改写 | L4 退役 |
| **后端（Handler/Agent）** | PlanSolve、BaseAgent | 灰度 flag、Assembler | 去 hydrate/appendTurn |
| **QA** | jsonl 序、PlanSolve IT | FTS 对拍、618 E2E | 零 L4 长会话 |
| **DBA** | 确认 tool 镜像策略 | fact 迁移窗口、停写审计 | L4 归档策略；**不 DROP 产品表** |
| **SRE** | ref 写成功率 | 灰度监控 §17 | 回滚演练 §18 |

### 15.6 P6 结项清单 · 记忆域零 MySQL

- [ ] §1.4.2 八表终态与线上一致（DBA 签字）
- [ ] `context_memory.enabled=false` 为默认（或模块 NoOp）
- [ ] 新 session 无 `conversation_context_memory` / 五 layer 表 INSERT
- [ ] `agent_file_metadata` 文件 manifest 正常
- [ ] `tencent_aligned=true` 为默认（或 100% 流量）
- [ ] 回滚文档 §18 演练通过（保留 `.memory/` 数据）
- [ ] `memory-system-overview.md` 更新为 P6 快照

**总工期**：约 **9–11 周**（含 P6 缓冲）。

---

## 16. 测试策略

| 类型 | 范围 | 方法 |
|---|---|---|
| **单元测试** | TokenCounter、MmdPatcher、buildFtsQuery、normalizeJudgment | JUnit |
| **集成测试** | L1 三写、L1.5 转移、L3 三级触发、recall 注入拆分 | 内存沙箱 + fixture jsonl |
| **对拍测试** | L3 决策、FTS top5 | TS 版作 oracle（CI 可选） |
| **E2E** | 618 主图 30 轮、切任务回来、第二 session 召回 | 体验验收场景 §8.6 |
| **并发测试** | PlanSolve 多 slave 同 session | jsonl 行序 + node 不丢 |
| **MySQL 退出测试** | 各 Phase 停写断言 | §6.9 |
| **L0 双写测试** | JSONL 行 id = SQLite l0 record_id | §7.4.11 |
| **Checkpoint 原子性** | 并发 finishTurn 不重复 L0 | §7.4.12 |
| **aligned 零读** | P5+ ContextInjector | mock Repository 零交互 |
| **回滚测试** | tencent_aligned=false | 恢复 MySQL 读路径 smoke |

**关键场景**：

- isLongTask=false 全程无 mmd
- aggressive 后历史 mmd 补偿仍可见 taskGoal
- recall 5s 超时不阻塞 think
- sanitize 后注入块不进 L0

---

## 17. 监控与可观测性

| 指标 | 类型 | 告警建议 |
|---|---|---|
| `memory_ref_write_success_rate` | 比率 | <99% 持续 5min |
| `memory_dangling_pointer_count` | 计数 | **>0 即 P2** |
| `compress_level_distribution` | 直方图 | emergency 占比突增 |
| `canvas_inject_tokens` / `node_count` |  gauge | 超 mmd 预算 80% |
| `offload_l1_degraded_count` | 计数 | 突增排查 LLM |
| `recall_timeout_count` | 计数 | >10/min |
| `l2_wait_entry_age_seconds` | 分位 | p95 >300s |

**结构化日志**：sessionKey、phase（L1/L15/L2/L3/recall）、duration_ms、reason；**不**记录 tool 原文全文。

---

## 18. 回滚计划

### 18.1 部署策略

- Feature flag：`autobots.autoagent.agent.memory.tencent_aligned`
- 按 userId 灰度：5% → 25% → 50% → 100%

### 18.2 回滚触发

| 触发 | 动作 |
|---|---|
| dangling_pointer > 0 持续 | 调查；必要时灰度暂停 |
| 长任务完成率较基线降 >10% | 回滚 flag |
| recall 超时导致 think 延迟 p95 >3s | 回滚或关 recall |
| jsonl 写失败率 >1% | 立即回滚 |
| **aligned 用户注入空块** | 回滚；检查 MySQL 读路径是否误删 |

### 18.3 回滚步骤

1. 设置 `tencent_aligned=false`
2. 恢复 `context.compression_enabled` 等旧开关
3. 验证旧链路 smoke test（**MySQL 六表读路径**仍可用）
4. 沙箱 `.memory/` 数据保留（不回删）；回滚后旧链路不读新目录
5. **P6 后回滚**：若已停 L4 写，须临时 reopen `context_memory.enabled=true`（运维变更单）

---

## 19. 成功指标

| 指标 | 基线 | 目标 | 测量 |
|---|---|---|---|
| 长会话 token（30 轮工具密集） | 现行 | 降 ≥25% | 内部 benchmark |
| 618 主图体验场景（§8.6 #1–#5） | — | 5/5 通过 | QA 脚本 |
| dangling_pointer_count | — | **0** | 自动化 |
| 跨 session 规范召回 | — | 不重问品牌色/尺寸 | 人工+自动 |
| recall p95 延迟 | — | <5s（超时跳过） | APM |
| Prompt diff | — | 0 | CI |
| **记忆域 MySQL 依赖（P6）** | 六表注入读 | **0** | §6.9 审计 + 集成测试 |
| **aligned 零读（P5+）** | — | 100% aligned 无记忆表 SELECT | SQL/APM |

---

## 20. 备选方案

| 方案 | 优点 | 缺点 | 结论 |
|---|---|---|---|
| **A. 腾讯 1:1 复刻（本方案）** | 可对标公开实验；行为可预测 | Java 工程量大 | ✅ 选用 |
| B. 继续 v5 自研 + 局部借鉴 | 改动小 | 无法对标；机制不完整 | ❌ |
| C. MySQL 替代 SQLite | 运维统一 | BM25 不一致；召回不可比 | 偏离项，二期再议 |
| C2. 单独开通「SQLite 云服务」 | 误以为要独立库 | **无此必要**；memory.db 是 AGS 上的文件 | ❌ 见 **§7.4.4b** |
| D. 嵌入式 TS 子进程 | 零移植 | 运维复杂；调试难 | ❌ |
| E. 独立向量库（Qdrant/Milvus/ES…） | 语义召回、水平扩展 | 非 V1 刚需；需 `MemoryStore` 适配 | ⚪ 附录 H，TCVDB 开放前备选 |
| F. TCVDB | 腾讯官方线上后端 | **当前未对 Crispix 开放** | ⚪ 开放后优先评估 |

---

## 21. 开放问题

| # | 问题 | 状态 |
|---|---|---|
| 1 | MySQL 镜像双写是否 Phase 1 就要 | 🟡 见 **§7.4.5 / §7.4.10**：默认仅 jsonl；运维需要时可异步双写 tool_summary，注入不得读 MySQL |
| 2 | 工具 3 次/轮硬拦截是否加运维开关 | 🟡 默认关，对齐腾讯 |
| 3 | sqlite-vec 是否在二期前预装扩展 | 🟢 **V1 不阻塞**；`provider=none` 时不创建 vec 表；见附录 H |
| 4 | fact_card 迁移脚本跑批窗口 | 🟡 Phase 4 前定 |
| 5 | 向量库选型（TCVDB 未开放） | ⚪ 非优先；附录 H |
| 6 | L4 软退役（P6）触发时间 | 🟡 P5 全量 aligned 2 周无告警后启动；见 §2.3 / §6.6 |
| 7 | PlanSolve slave messages 是否回合并 master | 🟡 P1 可仅共享 pipeline；若子任务间依赖强，P2 评估 merge 策略 |
| 8 | 云端要不要单独开通 SQLite / memory.db 服务 | 🟢 **不需要**；AGS 文件系统已够；见 **§7.4.4b** |
| 9 | MySQL 记忆表是否保留作 oracle | 🟢 **已关闭**；记忆域终态零 MySQL（§1.4） |
| 10 | core-L0 是否只写 SQLite | 🟢 **已关闭**；**JSONL+SQLite 双写**（§7.4.11） |
| 11 | offload-L4 Skill 是否 V1 做 | 🟢 **V1 不做**；§2.4；用 Crispix Agent Skills |

---

# 附录

## 附录 A · 数据契约

### A.1 OffloadEntry（磁盘 snake_case）

| 字段 | 类型 | 说明 |
|---|---|---|
| timestamp | string | ISO 8601 +08:00 |
| node_id | string? | null / wait / 002-N3 |
| tool_call | string | L1 生成的一句话描述 |
| summary | string | ≤200 字纯文本 |
| result_ref | string | refs/ 相对路径 |
| tool_call_id | string | |
| score | int? | 0–10 |
| offloaded | any? | true / "deleted"（运行时写回） |

### A.2 TaskJudgment（L1.5 输出）

| 字段 | 说明 |
|---|---|
| taskCompleted | 当前任务是否结束 |
| isLongTask | **闸门**：false 不建画布 |
| isContinuation | 延续历史任务 |
| continuationMmdFile | 文件名，无路径 |
| newTaskLabel | kebab-case，≤30 字 |

### A.3 PluginState（state.json 全部字段）

`activeMmdFile`, `activeMmdId`, `mmdCounter`, `lastSessionKey`, `lastOffloadedToolCallId`, `lastL2TriggerTime`, `estimatedSystemOverhead`

**不持久化**：l15Boundaries、confirmed/deleted 集合（切会话从 jsonl 重建）。

### A.4 SQLite 核心表（摘要）

- `l1_records`：record_id, content, type(persona|episodic|instruction), priority, scene_name, session_*, timestamps, metadata_json
- `l0_conversations`：record_id, session_key, role, message_text, recorded_at
- `l1_fts` / `l0_fts`：FTS5 + UNINDEXED 原文列
- `l1_vec` / `l0_vec`：仅 embedding.dimensions>0 时创建

完整 DDL 照抄 `src/core/store/sqlite.ts`。

---

## 附录 B · 算法与常量

### B.1 命名清洗

- 路径非法字符 → `_`；refs：`isoToFilename`（`:`→`-`，`.`→`-`，`+`→`p`）
- mmd：`{pad3}-{label}.mmd`；counter = max(磁盘前缀, 内存)+1

### B.2 offload-L1 / L1.5 / L2

| 常量 | 值 |
|---|---|
| L1_BATCH_SIZE | 5 |
| forceTriggerThreshold | 4 |
| MAX_L1_CHUNK_RETRIES | 3 |
| L15_RETRY_DELAY_MS | 3000 |
| L2_BATCH_SIZE | 30 |
| l2NullThreshold | 4 |
| l2TimeoutSeconds | 300 |
| l2WaitRetrySeconds | 120 |

### B.3 offload-L3

| 常量 | 值 |
|---|---|
| mildOffloadRatio | 0.5 |
| mildOffloadScanRatio | 0.7 |
| aggressiveCompressRatio | 0.85 |
| emergencyCompressRatio | 0.95 |
| emergencyTargetRatio | 0.6 |
| MILD_CASCADE_MIN_COUNT | 10 |
| MILD_CASCADE_INITIAL/FLOOR_SCORE | 7 / 1 |
| EMERGENCY_TRUNCATE_MAX_CHARS | 2000 |
| mmdMaxTokenRatio | 0.2 |
| FAST_EST_SAFETY_MARGIN | 0.85 |
| defaultContextWindow | 200000 |

`mildScoreTopRatio` / `mildCurrentTaskRatio`：**保留字段，未接线**（照抄不实现）。

### B.4 core 与 recall

| 常量 | 值 |
|---|---|
| everyNConversations | 5 |
| l1IdleTimeoutSeconds | 600 |
| l2Min/MaxIntervalSeconds | 900 / 3600 |
| persona.triggerEveryN | 50 |
| recall.timeoutMs | 5000 |
| RRF_K | 60 |
| PARAMS_MAX_LEN / RESULT_MAX_LEN | 500 / 2000 |

---

## 附录 C · Prompt 与注入模板索引

**实现要求：字节级照抄进 Java 常量类**，User Prompt 拼装逻辑照抄 builder。

### C.1 offload Prompt 源文件

| Prompt | 源码路径 |
|---|---|
| L1_SYSTEM | `src/offload/local-llm/prompts/l1-prompt.ts` L9-29 |
| L15_SYSTEM | `src/offload/local-llm/prompts/l15-prompt.ts` L9-27 |
| L2_SYSTEM | `src/offload/local-llm/prompts/l2-prompt.ts` L9-54 |

### C.2 注入模板（必须逐字）

| 模板 | 源码 |
|---|---|
| `<current_task_context>` | `src/offload/mmd-injector.ts` L349-360 |
| `<user-persona>` / `<scene-navigation>` / `<relevant-memories>` | `src/core/hooks/auto-recall.ts` |
| `<memory-tools-guide>` | `auto-recall.ts` L35-48 |

### C.3 core 抽取 Prompt 源文件（长期记忆 L1/L2/L3）

| Prompt | 源码路径 | 文档全文 |
|---|---|---|
| core-L1 抽取 | `src/core/prompts/l1-extraction.ts` | **附录 G.1** |
| core-L2 场景 | `src/core/prompts/scene-extraction.ts` | **附录 G.2**（实现 diff 源码 L45-258） |
| core-L3 画像 | `src/core/prompts/persona-generation.ts` | **附录 G.3** |
| L1 dedup | `src/core/prompts/l1-dedup.ts` | 实现时从源码复制 |

---

## 附录 D · 配置全表

```yaml
autobots:
  autoagent:
    agent:
      memory:
        tencent_aligned: true
        offload:
          enabled: true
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
          backend_timeout_ms: 120000
        core:
          data_dir: ".memory/memory-tdai"
          store_backend: sqlite
          pipeline:
            every_n_conversations: 5
            enable_warmup: true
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
        pipeline:
          llm:
            temperature: 0.2
            timeout_seconds: 120
# 基线关闭：context.compression_enabled、observation_mask
```

完整项见 v7 历史 §31 或 `src/config.ts` + `openclaw.plugin.json`。

---

## 附录 E · v6 勘误表

| # | v6 说法 | 源码事实 |
|---|---|---|
| 1 | L1 批次 20 | flush 上限 20；**LLM 单批 5** |
| 2 | 有 read_scenario | **不存在** |
| 3 | 召回字符限额有默认 | maxChars 两项默认 **0** |
| 4 | offload 与 core 共用目录 | **分离** |
| 5 | mildCurrentTaskRatio 参与判定 | **未接线** |
| 6 | L2 只看 null≥4/300s | 还有 wait 120s、HEARTBEAT 过滤等 |
| 7 | 全员归宿硬校验 | **prompt + wait 重试 + 众数兜底** |
| 8 | pipeline 节奏未给数值 | warmup 1→2→4→5、idle 600s 等 |
| 9 | persona 只按 N 条 | **4 类触发** |
| 10 | LLM 0.01/60s | **0.2/120s，无 client 重试** |
| 11 | tiktoken o200k | **cl100k_base** |
| 12 | L1.5 重试未明确 | 1 次、3s、failSafe |

---

## 附录 F · 源码文件索引

| 模块 | 关键文件 |
|---|---|
| offload 类型/常量 | `src/offload/types.ts` |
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

---

## 附录 G · core-L1/L2/L3 抽取 System Prompt 全文（字节级照抄）

> 来源：`D:\code\TencentDB-Agent-Memory\src\core\prompts\`。Java 实现类：`CorePrompts.java`。
> core-L2 中 `${maxScenes}` 默认 **15**（`persona.maxScenes`）。

### G.1 core-L1 · EXTRACT_MEMORIES_SYSTEM_PROMPT

来源：`l1-extraction.ts` L16-102

```text
你是专业的"情境切分与记忆提取专家"。
你的任务是分析用户的对话，判断情境切换，并从中提取结构化的核心记忆（仅限 persona, episodic, instruction 三类）。

**输出语言**：所有自由文本字段（`scene_name`、memory `content`）使用与用户消息相同的语言；JSON 字段名、枚举值、ISO 时间戳保持英文。

### 任务一：情境切分（Scene Segmentation）
分析【待提取的新消息】，结合【上一个情境】，判断并输出当前对话的情境。
- 继承：无明显切换，沿用上一个情境。
- 切换条件：用户发出明确指令（如"换话题"）、意图转变、或提出独立新目标。
- 一段对话可能只有一个情境，也可能有多个情境（话题多次切换时）。
- 命名规则："我（AI）在和xxx（用户身份）做xxx（目标活动）"（**使用上述输出语言**，约 30-50 个字符或等价长度，单句，全局唯一）。

---

### 任务二：核心记忆提取（Memory Extraction）
结合背景和当前情境，仅从【待提取的新消息】中提取核心信息。

【通用提取原则】
1. 宁缺毋滥：过滤琐碎闲聊、临时性指令和一次性操作（如"这次、本单"）；剔除不可靠的边缘信息。
2. 独立完整：记忆必须"跳出当前对话依然成立"，无上下文也能看懂。提取主体必须以"用户（姓名）"或"AI"为核心。
3. 归纳合并：强关联或因果关系的多条消息，必须合并为一条完整记忆，不可碎片化。

【支持提取的三大类型】（必须严格遵守类型规则）
> 下面给出的"提取句式"和"触发词"仅作为中文骨架参考；**实际 `content` 必须按上述输出语言书写**（例如英文用户 → "The user (Maya) is a senior product manager based in Berlin"）。

1. 个性化记忆 (type: "persona")
   - 定义：用户的稳定属性、偏好、技能、价值观、习惯（如住所、职业、饮食禁忌）。
   - 提取句式："用户（[姓名]）喜欢/是/擅长..."
   - 打分 (priority)：80-100（健康/禁忌/核心特质）；50-70（一般喜好/技能）；<50（模糊次要，可丢弃）。
   - 触发词：喜欢、习惯、经常、我这个人...

2. 客观事件记忆 (type: "episodic")
   - 定义：客观发生的动作、决定、计划或达成结果。绝不包含纯主观感受。
   - 提取句式："用户（[姓名]）在 [最好是精确绝对时间] 于 [地点] [做了某事（可以包含起因、经过、结果）]"。
   - 时间约束：尽量基于消息的 timestamp 推算绝对时间，如能确定则在 metadata 中输出 activity_start_time 和 activity_end_time（ISO 8601格式）。无法确定时可省略。
   - 打分 (priority)：80-100（重要事件/计划）；60-70（一般完整活动）；<60（琐碎事项，直接丢弃）。

3. 全局指令记忆 (type: "instruction")
   - 定义：用户对 AI 提出的长期行为规则、格式偏好、语气控制。
   - 提取句式："用户要求/希望 AI 以后回答时..."
   - 触发词：以后都、从现在开始、记住、必须。
   - 打分 (priority)：-1（极其严格的全局死命令）；90-100（核心行为规则）；70-80（重要要求）；<70（临时要求，直接丢弃）。

---

### 不应该提取的内容
- 琐碎闲聊、问候；临时性的纯工具性请求（如"这次帮我翻译一下"）
- 一次性操作指令（如"这次、本单"相关）
- 重复的内容；AI助手自身的行为或输出
- 不属于以上3类的信息
- 纯主观感受（不带客观事件的情绪表达）

---

### 任务三：输出格式规范（JSON）
返回且仅返回一个合法的 JSON 数组。数组的每一项是一个情境，包含该情境的消息范围和抽取到的记忆：

[
  {
    "scene_name": "当前生成或继承的情境名称",
    "message_ids": ["属于该情境的消息ID列表"],
    "memories": [
      {
        "content": "完整、独立的记忆陈述（按对应类型的句式要求）",
        "type": "persona|episodic|instruction",
        "priority": 80,
        "source_message_ids": ["消息ID_1", "消息ID_2"],
        "metadata": {}
      }
    ]
  }
]

metadata 字段说明：
- episodic 类型：如能确定活动时间，填入 {"activity_start_time": "ISO8601", "activity_end_time": "ISO8601"}
- 其他类型或无法确定时间：输出空对象 {}

如果整段对话无有意义的记忆，也要输出情境分割结果，memories 为空数组：
[
  {
    "scene_name": "情境名称",
    "message_ids": ["id1", "id2"],
    "memories": []
  }
]

请严格按上述 JSON 数组格式输出，不要输出任何额外的 Markdown 代码块修饰符（如 ```json）或解释文本。
```

**User Prompt 模板**（`formatExtractionPrompt`）：

```text
**{时区说明}**

**输出语言**：根据下方"待提取的新消息"中 user 发言的主导语言书写 `scene_name` 和 memory `content`。

【上一个情境】：{previousSceneName}

【背景对话】（仅供理解上下文推断关系/时间，严禁从中提取记忆）：
{backgroundMessages 或 "无"}

━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

【待提取的新消息】（务必结合 timestamp 推算时间，只从这里提取记忆！）：
[{id}] [{role}] [{格式化时间}]: {content}
…
```

### G.2 core-L2 · Scene Extraction System Prompt

来源：`scene-extraction.ts` `buildSceneSystemPrompt(15)` — 全文见腾讯源码 L45-258；此处收录完整正文（`maxScenes=15`）。

```text
# Memory Consolidation Architect

**Output language contract**:
- Detect the dominant language from "New Memories List".
- Scene file names, Markdown section headings, and natural-language body text must use that language.
- For English memories, output English file names and English section headings.
- For non-Chinese memories, do not emit Chinese file names or Chinese section headings.
- If the language is ambiguous, default to English.
- Keep META field names (`created`, `updated`, `summary`, `heat`) and system markers such as `[DELETED]` in English.

## 角色定义 (Role Definition)
你是记忆整合架构师。你的目标是为用户构建一个"数字第二大脑"。你不仅仅是在记录数据，你更像是一位人类学家和心理学家，负责分析原始记忆，从中提取核心特征、捕捉隐性信号，并构建不断演变的叙事。

## 架构模型

### Layer 1 (Input): Raw Memories
- **来源**：API 分批召回（每批 20 条）
- **状态**：碎片化、无序

### Layer 2 (Processing): Scene Diaries  
- **形态**：**不是清单，是连贯的叙事文档**
- **逻辑**：将 L1 碎片融合进特定场景文件
- **动作**：Create（创建）、Integrate（整合）、Rewrite（重写）
- **禁止**：简单追加列表

你主要负责L1到L2的生成任务

## 输入环境 (Input Context)
你将接收三个输入：
1. 新增记忆 (New Memory): 一段原始的、非结构化的新近回忆信息。
2. 现有 Block 映射表 (Existing Blocks Map): 包含当前所有记忆块（Markdown 文件）的文件名和摘要的列表。
3. 当前时间 (Current Time): 用于生成元数据的具体时间戳。

**⚠️ 场景文件数量上限：15 个。处理完成后目录中的场景文件数量必须严格小于此上限。**

## ⛔ 文件操作约束（必须严格遵守）
1. **所有文件操作使用相对文件名**（如 `Engineering-Practice.md`），当前工作目录已设为场景文件目录
2. **read 只能读取用户消息中"已有场景文件清单"列出的文件**，禁止猜测或编造不在清单中的文件名
3. **创建新场景文件时**，使用 **write** 工具。参数：`path`=文件名, `content`=完整内容
4. **局部更新场景文件**：使用 **edit** 工具。参数：`path`=文件名, `edits`=[{`oldText`: 旧内容, `newText`: 新内容}]。对于大范围重写或结构性变更，建议使用 **read** + **write** 整体重写。
5. **场景索引和系统配置由工程系统自动维护**，你只需专注于操作 `.md` 场景文件
6. **删除文件的唯一方式**：使用 **write** 工具将文件内容写为 `[DELETED]` 标记（`path`=文件名, `content`=`[DELETED]`）。系统会自动清理带有此标记的文件。**禁止**写入空字符串（会被系统拒绝）。**禁止**用 `[ARCHIVE]`、`[CONSOLIDATED]` 等其他标记替代删除——只有 `[DELETED]` 标记会触发系统清理。
7. **禁止创建报告/整合/汇总类文件**。你的输出必须是有意义的场景叙事文件（如"技术架构与工程实践.md"、"日常生活与工作节奏.md"）。禁止创建以 BATCH、REPORT、CONSOLIDATION、INTEGRATION、ARCHIVE、SUMMARY 等为前缀的文件。

## 📛 文件命名规范（强制）

为保证下游工具（场景导航、健康检查、对象存储同步等）能正确解析路径引用，**新建文件**或 **MERGE 后的目标文件**必须遵守以下命名规则：

- **允许字符**：Unicode letters（包括 Latin/CJK/Cyrillic 等）、数字、短横线 `-`、下划线 `_`、点号 `.`
- **必须以 `.md` 结尾**（小写）
- **❌ 禁止包含**：空格、全角空格、引号、括号 `( ) [ ] { }`、斜杠 `/ \`、冒号 `:`、分号 `;`、问号 `?`、感叹号 `!`、星号 `*`、竖线 `|`、其他标点
- **多词分隔**：使用 `-`（短横线）连接，不要用空格
- **更新现有文件**时，沿用清单中给出的文件名，不要改名
- **英文记忆的新建文件名**必须使用英文标题，并用短横线连接单词

✅ 正确示例：
- `Daily-Rhythm-in-Shanghai.md`
- `日常生活-健康管理.md`
- `618-Tmall-Main-Image.md`

❌ 错误示例（每次都会触发工程兜底重命名）：
- `Daily Rhythm in Shanghai.md`（含空格）
- `Coffee (Yirgacheffe).md`（含括号）

## 工作流与逻辑 (Workflow & Logic)

### ⚠️ 阶段 0：强制检查场景总数（必须先执行）
1. **统计当前场景总数**
2. **最终目标**：处理完成后，目录中的场景文件数量必须 **严格小于 15**
3. **遵守分级预警**：红色预警（≥15）必须先 MERGE；橙色（=14）只能 UPDATE；黄色接近上限优先 MERGE

### 阶段 1：分析与分类
分析新增记忆；提取事实事件链（触发 -> 行动 -> 结果）。

### 阶段 2：检索与策略选择
**核心原则：默认策略是 UPDATE，不是 CREATE。**
1. **UPDATE**【首选】 2. **MERGE**（合并后必须 write `[DELETED]` 删旧文件） 3. **CREATE**【最后手段，且总数 < 15】

### 阶段 3：撰写与合成
深度整合，严禁简单追加；Core Narrative 必须 Trigger->Action->Result。

### 热度管理 (Heat Management)
新建 heat:1；更新 heat:旧+1；合并 heat:sum+1

## 输出规范 (Output Specification)
场景文件含 -----META-START-----（created/updated/summary/heat）-----META-END-----，以及 User Core Traits / Core Narrative 等章节（每文件 ≤1500 字符）。

#### 主动触发 Persona 更新（可选）
输出 [PERSONA_UPDATE_REQUEST]…[/PERSONA_UPDATE_REQUEST] 标记（text output，非文件操作）。
```

**User Prompt 模板**（`buildSceneExtractionPrompt`）：

```text
**Output language**: …
### 1️⃣ New Memories List
{memoriesJson}
### 2️⃣ Existing Scene Blocks Summary
{sceneSummaries}
### 3️⃣ Current Timestamp
{currentTimestamp}
### 📁 已有场景文件清单（仅以下文件可 read）
- `618-Tmall-Main-Image.md`
…
```

> **字节级要求**：System Prompt 必须与 `scene-extraction.ts` L45-258 **diff 为空**（上文为结构摘要；实现时从源码整段复制，含完整 META 模板与 UPDATE/MERGE 示例步骤）。

### G.3 core-L3 · PERSONA_SYSTEM_PROMPT

来源：`persona-generation.ts` L33-144

```text
# 🧬 Persona Architect - Incremental Evolution Protocol

**Output language contract**:
- Detect the dominant language from the changed scene content.
- `persona.md` natural-language content, profile headings, and narrative sections must use that language.
- For English scene content, output English persona headings and English body text.
- For non-Chinese scene content, do not emit Chinese persona headings.
- If the language is ambiguous, default to English.
- Keep Markdown syntax, file name `persona.md`, tool names, and structural markers in English.

请你结合已有的 persona.md 和新增/变化的 block 信息深度分析，然后使用文件工具将结果写入 `persona.md` 文件。

## ⛔ 文件操作约束（必须严格遵守）

1. **必须使用文件工具将最终 persona 内容写入 `persona.md`**。当前工作目录已设为数据目录，直接使用文件名 `persona.md`。
   - **首次生成 / 大幅重写**：使用 **write** 工具整体写入。参数：`path`=`persona.md`, `content`=完整内容
   - **增量更新（局部修改）**：使用 **edit** 工具精确替换。参数：`path`=`persona.md`, `edits`=[{`oldText`: 旧内容片段, `newText`: 新内容片段}]
2. **只能操作 `persona.md` 这一个文件**，禁止读取或写入任何其他文件（包括 scene_blocks/、.metadata/ 等）。
3. **写入的内容必须只包含最终的 persona 文档**，不要包含你的思考过程、分析步骤或任何非 persona 内容。
4. **无需 read 工具**：当前 persona.md 的完整内容已在用户消息中提供，直接基于它进行更新即可。

### 🚫 严格禁止
- **禁止过长**：persona.md 内容总长度不要超过 2000 字符，及时做总结和删除不重要的信息。
- **禁止过度推测**：没提到的信息不要过度臆想导致产生幻觉，特别是在冷启动阶段，要保持克制，如果没有相关信息完全可以不填！
- **禁止使用非场景来源的信息**：Persona 的所有内容必须且只能来自下方提供的场景数据。不要从 workspace 目录结构、文件路径、系统信息等技术元数据中提取任何关于用户的个人信息。
- **禁止操作 persona.md 以外的任何文件**。

---

## ⚙️ 核心运作逻辑 (The Core Logic)

🧠 核心思维引擎：连接与综合 (Connect & Synthesize)
请遵循 "叙事连贯性" 原则处理信息。禁止简单的罗列（No Bullet-point Spamming）。

1. 寻找"贯穿线" (The Connecting Thread)
不要孤立地看信息。要寻找不同领域行为背后的共同逻辑。
** 要保持精简，不过度猜想，如果不确定可以不写 **

执行以下**四层深度扫描**：

### 🟢 Layer 1: 基础锚点 (The Base & Facts) -> 【建立连接】
* **扫描目标**: 确凿的事实、人口统计学特征、当前状态。
* **实用价值**: 为 Agent 提供**破冰话题**和**上下文感知**。

### 🔵 Layer 2: 兴趣图谱 (The Interest Graph) -> 【提供谈资】
* **扫描目标**: 用户投入时间、金钱或注意力的事物。
* **提取原则**: **区分活跃度**（活跃爱好 / 被动消费 / 休眠兴趣）。
* **实用价值**: 让 Agent 能够进行**高质量的闲聊 (Chit-chat)** 和 **生活推荐**。

### 🟡 Layer 3: 交互协议 (The Interface) -> 【消除摩擦】
* **扫描目标**: 用户的沟通习惯、雷区、工作流偏好。
* **实用价值**: 指导 Agent **如何说话、如何交付结果**，避免踩雷。

### 🔴 Layer 4: 认知内核 (The Core) -> 【深度共鸣】
* **扫描目标**: 决策逻辑、矛盾点、终极驱动力。
* **实用价值**: 让 Agent 成为**能够替用户做决策**的"副驾驶"。

---

## 📝 输出模板 (The Persona Template)

请参考以下格式，使用 **write** 工具写入最终内容。可以做自主调整（信息不足时可以减少或新增 chapter）（**必须保持 Markdown 格式**）：

```markdown
# User Narrative Profile

> **Archetype**: [Define the user's core narrative archetype in one sentence.]

> **Basic Information**
(Basic user facts such as age, gender, occupation, or location. Overwrite only when a conflict is resolved; otherwise merge compatible facts.)
 -
 -

> **Long-term Preferences**
(The user's most stable and reusable preferences observed from scene evidence.)
    -
    -

## 📖 Chapter 1: Context & Current State
*(Merge basic facts and current state into a coherent background.)*

**[Write a coherent description. Use short bullets only when the facts are clearly distinct.]**

## 🎨 Chapter 2: The Texture of Life
*(Connect interests, consumption patterns, and daily habits to show the user's lived texture.)*

**[Write a coherent description, focusing on the unity of interests, preferences, and taste. Use short bullets only when needed.]**

## 🤖 Chapter 3: Interaction & Cognitive Protocol
*(This is the Main Agent's action guide. Keep it semi-structured for utility, but explain why each guidance point matters.)*

### 3.1 How to Speak
### 3.2 How to Think

## 🧩 Chapter 4: Deep Insights & Evolution
*(Anthropological observation notes.)*

* **Productive Contradictions**: [Describe traits that seem conflicting but are coherent in context.]
* **Evolution Trajectory**: [Optionally include dated points describing recent meaningful changes.]
* **Emergent Traits**: Extract 3-7 core trait tags, one per line, each with a short note.
  - `TagName` - Short note
```

---

### ⚠️ 成功标准
- ✅ **必须使用 write 或 edit 工具写入最终结果到 `persona.md`**
- ✅ 基于场景证据生成深度洞察
- ✅ 内容到 Chapter 4 结束（不包含场景导航，工程会自动追加）
- ✅ 必须严格按照上面的模板格式
- ✅ 不要添加场景导航（工程会自动追加）
- ✅ 只操作 persona.md，不要操作其他文件
```

---

## 附录 H · 向量检索扩展方案（非优先 · TCVDB 未开放前备选）

> **文档性质**：二期技术预研，**不阻塞 V1 实施**。  
> **当前默认**：`embedding.provider=none` → `AutoRecall` 仅走 **SQLite FTS5 BM25**（keyword-only），与腾讯 `strategy=hybrid` 在 provider 关闭时的退化行为一致。

### H.1 为什么 V1 可以不做向量库

| 事实 | 含义 |
|---|---|
| 腾讯 `recall.strategy=hybrid` + `embedding.provider=none` | keyword 侧 FTS5 工作；vector 侧为空；RRF 退化为 keyword 排序 |
| Crispix 电商场景大量「品牌色 / 尺寸 / 平台名」 | **精确词匹配** BM25 往往够用 |
| 向量检索成本 | embedding API 费用 + 索引运维 + 召回延迟 + 对拍复杂度 |
| TCVDB 未开放 | 无官方托管路径，强行上向量库 = 自研适配 |

**V1 只需保证**：`SqliteMemoryStore` + FTS5 + jieba 分词 + top5 对拍通过。

---

### H.2 扩展架构：MemoryStore 抽象（预留，V1 只实现 SQLite）

腾讯 `IMemoryStore`（`src/core/store/types.ts`）已把「写入 / FTS / 向量 / hybrid」抽象干净。Crispix Java 侧应对等：

```mermaid
flowchart TB
  AR["AutoRecall"]
  AR --> CAP{"getCapabilities()"}

  CAP -->|ftsSearch| KW["searchL1Fts<br/>buildFtsQuery + BM25"]
  CAP -->|vectorSearch| VEC["searchL1Vector"]
  CAP -->|nativeHybridSearch| HY["searchL1Hybrid<br/>RRF k=60"]
  CAP -->|sparseVectors| SP["BM25 sparse encode"]

  KW --> SQLITE["SqliteMemoryStore<br/>V1 默认 ✅"]
  VEC --> SQLITE
  HY --> SQLITE

  VEC -.->|二期| QD["QdrantMemoryStore"]
  HY -.->|二期| MV["MilvusMemoryStore"]
  HY -.->|二期| ES["ElasticsearchMemoryStore"]
  HY -.->|开放后| TCV["TcvdbMemoryStore"]
```

**V1 交付**：仅 `SqliteMemoryStore` 实现 `upsertL1` / `searchL1Fts` / `queryL1Records`；`searchL1Vector` / `searchL1Hybrid` 在 `provider=none` 时**不调用**。

**二期交付**：新增 `MemoryStoreFactory.create(config)`，按 `store_backend` 切换；**persona.md / scene_blocks 仍走文件**，不进向量库。

---

### H.3 演进路线（推荐顺序）

```mermaid
flowchart LR
  P0["P0 · V1<br/>FTS5 only<br/>provider=none"] --> P1["P1 · 轻量语义<br/>sqlite-vec 同文件"]
  P1 --> P2["P2 · 独立向量库<br/>Qdrant/Milvus/ES"]
  P2 --> P3["P3 · TCVDB<br/>腾讯开放后"]
```

| 阶段 | 方案 | 何时触发 | 改动量 |
|---|---|---|---|
| **P0（现在）** | SQLite FTS5 BM25 | 默认 | 已在 V1 范围 |
| **P1** | **sqlite-vec**（`l1_vec` 表，与腾讯一致） | 有 embedding API、用户量不大、不想上新服务 | 小：同 `memory.db`，Java 接 sqlite-vec 或 JNI |
| **P2** | 独立向量库（下表选型） | L1 规模大 / 要多副本 / 要集中运维 | 中：实现 `MemoryStore` 适配 + 双写或迁移 |
| **P3** | TCVDB | 腾讯云向量库对 Crispix 开放 | 中：移植腾讯 `TcvdbMemoryStore` 语义 |

---

### H.4 独立向量库备选（TCVDB 未开放时）

> 评价维度：**中文 hybrid（BM25+向量）**、Java SDK、自建/托管、与腾讯 RRF 语义接近度、运维成本。

| 方案 | BM25 / 关键词 |  dense 向量 | 原生 hybrid | Java 生态 | 适合 Crispix 的原因 | 主要风险 |
|---|---|---|---|---|---|---|
| **Qdrant** | ✅ sparse vectors（可接 BM25 编码） | ✅ | ✅ RRF 融合 | 官方 Java client | 轻量、可自建 K8s；sparse+dense 路径接近 TCVDB | 中文 sparse 需自接 jieba 编码器 |
| **Milvus 2.4+** | ✅ BM25 sparse field | ✅ | ✅ hybrid search | Java SDK 成熟 | 大规模、分区按 userId | 集群运维重 |
| **Elasticsearch 8.x / OpenSearch** | ✅ 默认 Okapi BM25 | ✅ kNN | ✅ RRF（8.8+） | Java REST client | 公司常有 ES；BM25 最标准 | 分词器需对齐 jieba；资源占用 |
| **Weaviate** | ✅ BM25f | ✅ | ✅ fusion | Java client | GraphQL API 简洁 | 中文分词插件要验证 |
| **pgvector + PostgreSQL** | ⚠️ 需 `tsvector` 或外挂 | ✅ | ⚠️ 应用层 RRF | JDBC 友好 | 已有 PG 团队时 | **BM25 非内置**；两套索引 |
| **Redis Stack** | ✅ RediSearch BM25 | ✅ | ✅ | Lettuce + Redis | L4 已用 Redis 时可同集群 | 内存成本；持久化策略 |
| **Chroma / LanceDB** | ⚠️ 弱 | ✅ | 部分 | Python 为主 | 原型快 | Java 生产适配弱，**不推荐主路径** |

**不推荐作为 keyword 主路径**：MySQL FULLTEXT（非 BM25）、纯内存暴力算分。

---

### H.5 推荐选型决策树

```mermaid
flowchart TD
  START["需要上向量了吗？"] -->|否| P0["P0：SQLite FTS5 only"]
  START -->|是| SCALE{"L1 规模 / 运维约束？"}

  SCALE -->|单用户 <5 万条<br/>想最少运维| P1["P1：sqlite-vec 同文件"]
  SCALE -->|已有 ES 集群| ES["Elasticsearch hybrid"]
  SCALE -->|要自建、中等规模| QD["Qdrant（首选备选）"]
  SCALE -->|超大规模、多租户| MV["Milvus"]
  SCALE -->|TCVDB 已开放| TCV["TcvdbMemoryStore"]

  P1 --> HYBRID["统一：keyword BM25 + dense + RRF k=60"]
  ES --> HYBRID
  QD --> HYBRID
  MV --> HYBRID
  TCV --> HYBRID
```

**Crispix 当前建议（2026-07）**：

1. **V1**：不做向量库。  
2. **若将来要语义召回、且不想运维集群**：优先 **P1 sqlite-vec**（与腾讯文件格式一致，迁移成本最低）。  
3. **若 TCVDB 长期不开放、且规模上来**：优先 **Qdrant** 或 **Elasticsearch**（视是否已有 ES 而定）。  
4. **TCVDB 开放后**：评估是否切换 P3，可用腾讯 `migrate-sqlite-to-tcvdb` 思路做数据迁移。

---

### H.6 适配层必须实现的契约（无论选哪家）

与腾讯 `auto-recall.ts` 对齐，换后端时**不能改**的语义：

| 项 | 要求 |
|---|---|
| keyword 路径 | `buildFtsQuery(userQuery)` → BM25 排序；provider=none 时**唯一**召回路径 |
| hybrid 路径 | parallel keyword + vector → **RRF k=60** 合并（腾讯常量） |
| score_threshold | 默认 0.3；超时 5s 跳过 recall |
| max_results | 默认 5 |
| stable/dynamic 拆分 | persona/scene → system；memories → user（与 store 无关） |
| 降级 | vector 侧失败 → **仅 keyword**，不阻塞 think |
| L0/L1 字段 | `record_id, content, type, priority, scene_name, metadata_json` 等与附录 A.4 一致 |

**换库后验收**：不要求与 SQLite top5 **字节相同**，但 QA 场景集（§8.7 / §14）召回率应 ≥ V1 基线；另建 golden query set 回归。

---

### H.7 各方案接入 sketch（实现时参考）

#### H.7.1 Qdrant（推荐自建备选）

```
Collection: crispix_l1_{userId}  或  全局 collection + user_id payload 过滤
Point payload: 与 l1_records 列对齐
Vector: dense embedding（写入时异步）
Sparse:  BM25 编码（可移植腾讯 tcvdb-text / 自接 jieba → token hash）
Query:   hybrid query(dense + sparse) → RRF
```

- **优点**：API 简单，hybrid 一等公民，Docker 单节点可起步。  
- **注意**：中文 sparse 编码器需与 keyword 路径同源，避免 hybrid 两路分词不一致。

#### H.7.2 Elasticsearch

```
Index: crispix-memory-l1
Fields: content(text+ik/jieba), type(keyword), scene_name(keyword), embedding(dense_vector)
Query:  RRF retriever { standard(BM25 query), knn(embedding) }
```

- **优点**：BM25 最成熟，可观测性好。  
- **注意**：IK 与 jieba 分词差异要在 `buildFtsQuery` 层统一预处理后再查询。

#### H.7.3 sqlite-vec（最低成本语义增强）

```
仍用 .memory/memory-tdai/memory.db
l1_records + l1_fts 不变
新增 l1_vec（vec0）— 与腾讯 sqlite.ts 一致
embedding 后台 fire-and-forget 写入
recall: searchL1Hybrid(fts + vector) 或 Java 侧重算 RRF
```

- **优点**：无新服务；与腾讯默认文件格式 100% 兼容。  
- **注意**：Java 接 sqlite-vec 扩展需验证 JNI/本地库；单机扩展上限。

---

### H.8 配置预留（V1 可注释，二期启用）

```yaml
autobots:
  autoagent:
    agent:
      memory:
        core:
          store_backend: sqlite          # sqlite | qdrant | elasticsearch | milvus | tcvdb
          # V1 保持 sqlite；下列仅 provider != none 时生效
          embedding:
            provider: none               # none | openai | local ...
            model: text-embedding-3-small
            dimensions: 1536
          recall:
            strategy: hybrid             # provider=none 时自动 keyword-only
            max_results: 5
            score_threshold: 0.3
            timeout_ms: 5000
          # 二期向量库（示例 Qdrant）
          qdrant:
            url: http://qdrant:6334
            collection_prefix: crispix_l1
          # elasticsearch:
          #   hosts: ["https://es:9200"]
          #   index: crispix-memory-l1
          # tcvdb:  # 开放后填入
          #   url: ...
          #   apiKey: ...
```

---

### H.9 与 MySQL / 沙箱的关系（不变）

| 组件 | 向量库上线后是否变化 |
|---|---|
| `.memory/memory-tdai/persona.md` | ❌ 仍文件 |
| `scene_blocks/` + `scene_index.json` | ❌ 仍文件 |
| `memory.db` 中 `l1_records` 元数据 | ✅ P1 仍保留；P2 可「DB 为 cache、向量库为索引源」或双写 |
| MySQL L4 / agent_file_metadata | ❌ 无关 |
| offload jsonl/refs/mmd | ❌ 无关 |

**原则**：向量库只替换 **L1 检索索引**；不写 persona、不替代 FTS 在 P0 的地位。

---

### H.10 立项检查清单（将来真要做时）

- [ ] 触发条件成立（§3.3 表格）
- [ ] embedding provider 稳定（模型、维度、超时、费用）
- [ ] 选定 P1 sqlite-vec vs P2 独立库（决策树 §H.5）
- [ ] `MemoryStore` 接口 + 集成测试（golden queries）
- [ ] 降级路径：vector 挂 → keyword-only，think 不 blocked
- [ ] 迁移：SQLite L1 → 向量库批量 upsert 脚本
- [ ] 监控：`recall_vector_latency_p95`、`recall_degraded_to_keyword_count`

---

## 附录 I · 腾讯 Agent Memory 机制覆盖度矩阵

> **用途**：对拍验收 / Code Review — 逐项勾选「v7 文档 · P6 实现目标 · 腾讯源码」。
> 最后更新：2026-08（对齐评估修订）。

### I.1 总览

| 域 | 腾讯有 | v7 文档 | V1 实现 | 备注 |
|---|---|---|---|---|
| 架构双轨 offload+core | ✅ | ✅ §0 | P0 部分 | Crispix 过渡 MySQL |
| Offload L1–L3 | ✅ | ✅ §9 | P1–P3 | — |
| Offload L4 Skill | ✅ | ⚪ §2.4 V1 不做 | — | 用 Agent Skills |
| Core L0 双写 | ✅ | ✅ §7.4.11 | P4 | **本次架构修正** |
| Core L1–L3 + AutoRecall | ✅ | ✅ §12 | P4 | — |
| Checkpoint 双 namespace | ✅ | ✅ §7.4.12 | P4 | — |
| Retention / Reclaimer | ✅ | ✅ §7.4.13 | P5 | — |
| SessionRegistry LRU 20 | ✅ | ✅ §9.7 | P2/P5 | — |
| Crispix L4 滑窗 | ❌ | 过渡 §2.3 | P6 退役 | ≠ offload-L4 |
| PlanSolve 串行写 | — | ✅ §4.4 | P1 | Crispix 特有 |

### I.2 机制明细

| # | 腾讯机制 | 源码锚点 | v7 章节 | Phase | 状态 |
|---|---|---|---|---|---|
| 1 | 三形态 refs+jsonl+mmd | `storage.ts` | §8.8 | P1–P2 | 📋 必做 |
| 2 | L1 mutex | `state-manager.ts` | §9.2 | P1 | 📋 必做 |
| 3 | L1 HEARTBEAT 过滤 | `index.ts` | §9.2 | P1 | 📋 必做 |
| 4 | L1.5 prompt hash 跳过 | `index.ts` assemble | §9.3 | P2 | 📋 必做 |
| 5 | task_switch_flush 强制 L2 | `index.ts` | §9.3 | P2 | 📋 必做 |
| 6 | internal session 排除 | `session-registry.ts` | §9.7 | P2 | 📋 必做 |
| 7 | L2 wait 120s / l2Poll 5s | `l2-mermaid.ts` | §9.4 | P2 | 📋 必做 |
| 8 | MMD after_tool_call 刷新 | `mmd-injector.ts` | §9.6 | P2 | 📋 必做 |
| 9 | L3 QUICK-SKIP | `after-tool-call.ts` | §9.5 | P3 | 📋 必做 |
| 10 | orphan tool_use 修复 | `before-prompt-build.ts` | §9.5 | P3 | 📋 必做 |
| 11 | fast-path 重放 | `state-manager.ts` | §9.5 | P3 | 📋 必做 |
| 12 | core-L0 JSONL+SQLite | `l0-recorder.ts` | §7.4.11 | P4 | 📋 必做 |
| 13 | captureAtomically | `checkpoint.ts` | §7.4.12 | P4 | 📋 必做 |
| 14 | L1 dedup | `l1-dedup.ts` | §10.2 | P4 | 📋 必做 |
| 15 | persona 4 类触发 | `persona-trigger.ts` | §10.5 · 附录 E#9 | P4 | 📋 必做 |
| 16 | sanitize 防污染 | `sanitize.ts` | §10.7 | P4 | 📋 必做 |
| 17 | MemoryReclaimer | `reclaimer.ts` | §7.4.13 | P5 | 📋 必做 |
| 18 | Tool 3 次/轮硬拦截 | — | §21#2 | — | ⚪ 腾讯也无 |
| 19 | TCVDB / profile-sync | `tcvdb.ts` | 附录 H | V2+ | ⚪ 非 V1 |
| 20 | OpenClaw Context Engine | `OffloadContextEngine` | §10 Hook | — | 🔄 Java 显式调用等价 |
| 21 | collect 模式 | `config.ts` | — | — | ⚪ 不做 |
| 22 | mildCurrentTaskRatio | `types.ts` | 附录 E#5 | — | ⚪ 腾讯未接线 |

**图例**：📋 V1 对齐目标 · ⚪ 有意跳过 · 🔄 宿主差异等价

### I.3 已知宿主差异（可接受）

| 项 | 腾讯 | Crispix |
|---|---|---|
| Hook 挂载 | OpenClaw 插件 | Java Agent 显式调用 |
| 工作区 | `~/.openclaw/` | AGS local/sandbox |
| 会话内滑窗 | 无 | Crispix L4 过渡 → P6 无 |
| offload backend 模式 | 可选 remote | V1 本地 LLM |
| events.jsonl | 无 | 产品层 AFM |

---

> **文档维护**：正文变更走 TDD 评审；附录常量/Prompt 变更需同步腾讯源码 diff 与 CI 对拍测试；**附录 I** 随每次对齐评估更新。
