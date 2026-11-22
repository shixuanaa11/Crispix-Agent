# Crispix 记忆系统架构

> 本文档整理记忆系统的**当前架构**与**目标设计**，聚焦 `pg + pgvector` 单库免双写方案。  
> **总览（三层记忆 + 全局图）**见 [memory-system-readme.md](./memory-system-readme.md)。设计 rationale 见 [memory-design.md](./memory-design.md)。**短期记忆 hydrate/checkpoint（v7.1）**见 [short-term-memory-plan.md](./short-term-memory-plan.md)。

---

## 目录

1. [架构总览](#一架构总览)
2. [当前架构（现状）](#二当前架构现状)
3. [目标架构（我的改进想法）](#三目标架构我的改进想法)
4. [现状短板 → 目标改进映射](#四现状短板--目标改进映射)
5. [目标架构的取舍](#五目标架构的取舍)
6. [关键技术点](#六关键技术点)

---

## 一、架构总览

记忆系统是围绕 **「L0 原始 → L1 抽取去重 → L2 场景整合 → L3 画像蒸馏」** 构建的分层记忆管线，读/写两侧解耦：

- **写入侧**：事件驱动（`agent_end` 触发、warm-up 节流、异步抽取），沉淀长期记忆。
- **读取侧**：查询驱动（每次用户提问即时召回 + 注入）。

核心抽象：

| 抽象 | 职责 | 实现 |
|---|---|---|
| `MemoryRecordStore` | 记忆**数据体**（L0/L1 增删改查） | pgvector / sqlite（结构化库）· file(JSONL)（纯向量库备选） |
| `MemoryVectorStore` | 记忆**检索索引**（写入索引 + 召回） | pgvector / sqlite（结构化库）· vikingdb（纯向量库备选） |

> **主方案**：`pgvector`（结构化库 + 扩展向量，单库免双写，对齐腾讯体系）。纯向量库（vikingdb）作为可扩展备选保留。

---

## 二、当前架构（现状）

### 2.1 写入链路

```mermaid
flowchart TD
    A[agent_end 触发] --> B[CoreMemoryPipeline.recordMessage]
    B -->|写 L0| C[L0Recorder.record]
    C --> C1[MemoryRecordStore.upsertL0<br/>按 provider 路由]
    C1 --> C1a[sqlite → SQLite l0_conversations + l0_fts]
    C1 --> C1b[pgvector → pg l0_conversations]
    C1 --> C1c[双写镜像 → conversations/YYYY-MM-DD.jsonl<br/>切换一致性]

    B -->|并行 登记活动| T[PipelineManager.touch<br/>启动 idle 定时器]
    T -.会话空闲超限且有待处理 L0.-> T2[兜底 flushL1 → runL1]

    B -->|并行 节流计数| D[conversation_count 累加]
    D --> E{count ≥ warm-up 阈值?<br/>阈值 1→2→4→8→N}
    E -- 是 异步触发 --> F[CoreL1Extractor.extract<br/>情境切分 + persona/episodic/instruction]
    E -- 否 --> E2[等待下一条消息]
    F --> G[L1Deduper.process<br/>候选检索 → LLM store/update/merge/skip]
    G --> G1[L1 落地 MemoryRecordStore 数据体]
    G --> G2[检索索引 MemoryVectorStore<br/>sqlite/pgvector 免双写]
    G --> H{L1 saved > 0 ?}
    H -- 是 --> I[advanceL2Timer]
    H -- 否 --> I2[不推进 L2]
    I --> J[会话活跃时触发<br/>CoreL2SceneGenerator.consolidate<br/>→ scene_blocks/*.md + 索引]
    J --> K{L2 成功后四条件任一触发 L3}
    K --> L[CoreL3PersonaGenerator.generate<br/>→ persona.md ≤2000 字符]
```

### 2.2 读取链路

```mermaid
flowchart TD
    A[用户新提问] --> B[ContextInjector.build]
    B --> C[buildStableBlock<br/>persona.md + scene-navigation → system]
    B --> D[buildDynamicBlock<br/>AutoRecall.recall → relevant-memories]
    D --> D1[memoryVectorStore.search<br/>Provider 差异见下]
    D1 --> D2{命中不足?}
    D2 -- 是 --> D3[recordStore.searchL0 回退<br/>pg_trgm / ILIKE]
    D2 -- 否 --> D4([约束：≤5条 / ≤2000字符 /<br/>5s超时 / 独立2线程池])
    D3 --> D4
    D4 --> E[输出五段注入<br/>用户画像 / 场景索引 / 召回记忆 / … → LLM]
```

### 2.3 Provider 装配映射

| provider | 检索层 `MemoryVectorStore` | 数据体 `MemoryRecordStore` | 落地方式 | 类别 |
|---|---|---|---|---|
| `pgvector` | PgVectorMemoryStore（同库） | PgVectorMemoryRecordStore（同库） | 单库免双写 | ★ 主方案（结构化库+扩展向量） |
| `sqlite` | SqliteMemoryStore（同库） | SqliteMemoryRecordStore（同库） | 单库免双写 | 本地/降级（结构化库+扩展向量） |
| `vikingdb` | VikingDbMemoryStore | FileMemoryRecordStore（JSONL） | 数据体JSONL + 独立向量库双写 | 备选（纯向量库） |

> **免双写**：pgvector/sqlite 模式下，`l1_records` 一张表同时承载标量 + 稠密/稀疏向量，一次 INSERT 完成，检索索引随数据体同步，无需独立向量库。
>
> **运行时装配**：`VectorStoreDispatcher` / `MemoryRecordStoreDispatcher` 按 `memory.vector.provider` 在运行时刻 if-else 选路，各实现仅条件装配当前 provider 对应的一条链路。**当前 yml provider 为 `pgvector`（主方案）。**

### 2.4 存储落点

位于 `.memory/memory-core/`：

| 内容 | 路径 | 归属 |
|---|---|---|
| L2 场景块 | `scene_blocks/{场景名}.md`（上限 15） | 通用（文件产物） |
| 场景索引 | `.metadata/scene_index.json` | 通用（文件产物） |
| L3 画像 | `persona.md`（≤2000 字符，重写前备份到 `.backup/`，保留 3 份） | 通用（文件产物） |
| L0 原始对话 | **pg/sqlite**：`l0_conversations` + `conversations JSONL` 双写 | 结构化库 + JSONL 真源 |
| L1 记忆记录 | **pg/sqlite**：`l1_records` + `records JSONL` 双写 | 结构化库 + JSONL 真源（对齐腾讯） |
| Checkpoint | `l1_extraction_cursor` / `warmup_threshold` / `conversation_count` / `memories_since_last_persona` | 通用 |

---

## 三、目标架构（我的改进想法）

> **战略定位**：以 **pg + pgvector 单库免双写** 为主方案，与腾讯那套「结构化库 + 扩展向量库」开发体系对齐，适配性最强。纯向量库（vikingdb）链路**保留**，作为可扩展的备选（如后续自建向量库）。

### 3.0 向量 Provider 的两类定位

| 类别 | provider | 检索层 `MemoryVectorStore` | 数据体 `MemoryRecordStore` | 落地方式 | 定位 |
|---|---|---|---|---|---|
| **结构化库 + 扩展向量** | `pgvector` | PgVectorMemoryStore（同库） | PgVectorMemoryRecordStore（同库） | 单库免双写 | **★ 主方案** |
| **结构化库 + 扩展向量** | `sqlite` | SqliteMemoryStore（同库） | SqliteMemoryRecordStore（同库） | 单库免双写 | 本地/降级 |
| **纯向量库** | `vikingdb` | VikingDbMemoryStore | FileMemoryRecordStore（JSONL） | 数据体JSONL + 独立向量库双写 | 备选/可扩展 |

> **结构性差异**：纯向量库（vikingdb）只有向量，没有结构化存储，因此 `l0_conversations` 等数据体必须另找地方放（走 `FileMemoryRecordStore` JSONL），链路改动大。而 pg 一条链路即可承载数据体 + dense/sparse 检索，链路最简，作为主方案。

> **装配**：运行时由 `VectorStoreDispatcher` / `MemoryRecordStoreDispatcher` 按 `memory.vector.provider` 一键选路（if-else），各实现仅条件装配。**运行时只装配当前 provider 对应的一条链路**，yml `provider: pgvector` 即只走 pg 链路。

### 3.1 目标写入链路

```mermaid
flowchart TD
    A[agent_end] --> B[L0Recorder] --> C[MemoryRecordStore.upsertL0]
    C --> D[L0 → pg l0_conversations + conversations JSONL 双写]
    D --> E[L1 抽取 + 去重 → PgVectorMemoryRecordStore.insertL1]
    E --> F[l1_records + records JSONL 双写<br/>标量 + dense1024 + sparse ★免向量库双写]
    F --> G[L2 → scene_blocks/*.md<br/>仍落文件，场景导航产物]
    G --> H[L3 → persona.md<br/>仍落文件，画像产物]
```

### 3.2 目标读取链路

```mermaid
flowchart TD
    A[AutoRecall.recall] --> B[dense<br/>embedding <- value ?<br/>HNSW 余弦]
    A --> C[sparse<br/>sparse <# value ?<br/>BM25 → sparsevec ★补 sparse HNSW 索引]
    B --> D[RRF 融合 Σ1/60+rank<br/>按 record_id 去重]
    C --> D
    D --> E{命中不足?}
    E -- 是 --> F[pg l0_conversations pg_trgm GIN 主路<br/>+ 短词 ILIKE 兜底]
    E -- 否 --> G[注入 relevant-memories]
    F --> G
```

### 3.3 工程健壮性补强

| 补强项 | 现状 | 目标 |
|---|---|---|
| 连接池 | 单 `Connection` + 全方法 `synchronized` 串行 | HikariCP 连接池 |
| 事务 | merge/update 多语句无事务 | update/delete 包事务 |
| sparse 索引 | 只建 dense HNSW | sparse HNSW（`sparsevec_ops`） |
| L0 检索 | 裸 `ILIKE` 全表扫描 | `tsvector` 全文检索 |
| embed 降级 | 异常丢整条记忆 | 降级写纯 sparse |
| 重连 | DB 重启后失效 | 重连 + 类型重注册 |

---

## 四、现状短板 → 目标改进映射

| 优先级 | 项 | 现状问题 | 目标做法 |
|---|---|---|---|
| P0·已修 | 检索保底 | dense 命中即丢弃 sparse | RRF 融合 + 按 record_id 去重 |
| P1 | 连接 | 单连接 + synchronized 全串行 | HikariCP 连接池 |
| P1 | sparse 索引 | 关键词路无索引 | sparse HNSW（sparsevec_ops） |
| P1 | 事务 | merge 多语句无事务 | update/delete 包事务 |
| P2 | L0 检索 | 裸 ILIKE 全表扫描 | pg_trgm GIN + similarity + 短词 ILIKE 兜底 |
| P2 | embed 降级 | 异常丢整条记忆 | 降级写纯 sparse |
| P2 | 重连 | DB 重启后失效 | 重连 + 类型重注册 |
| 说明 | L0/L1 JSONL 双写 | sqlite/pgvector 均写 DB + JSONL 真源 | 对齐腾讯，DB 损坏可从 JSONL 重建 |

---

## 五、目标架构的取舍

| 维度 | 选择 | 说明 |
|---|---|---|
| 主方案 | **pg + pgvector** | 结构化库 + 扩展向量，单库免双写，与腾讯开发体系对齐，适配性最好 |
| 单库免双写 | 保留 | PostgreSQL 一库多用：数据体 + dense/sparse 检索，无独立向量库，运维最简 |
| 纯向量库 | **保留（可扩展）** | vikingdb 链路不删，作为备选；后续可自建向量库时复用接口 |
| 混合检索 RRF | 对齐主流 | dense + sparse + RRF = 生产标准，与腾讯 TCVDB / Mem0 同思路 |
| 图 / 时态 | 暂缓（V2） | 无知识图谱（对比 Zep/Graphiti）、无时态戳（valid_at/invalid_at），MVP 不需要 |

---

## 六、关键技术点

| 层 | 选择 | 说明 |
|---|---|---|
| 存储 | PostgreSQL + pgvector | 单库免双写，`l1_records` 一表承载标量 + 向量 |
| 向量类型 | `vector(1024)` dense + `sparsevec` sparse | dense 1024 维；sparse 固定 1M 维（词项 hash 取模） |
| 索引 | HNSW（`vector_cosine_ops`） | dense 近似最近邻；sparse 暂无专项索引（目标补 sparsevec_ops） |
| 检索算子 | `embedding <-> ?` / `sparse <#> ?` | 余弦距离 / 负内积距离 |
| dense 编码 | `EmbeddingClient` | 外部 embedding 服务产出 1024 维 |
| sparse 编码 | `SparseBM25Encoder` | BM25 权重 → 词项 hash → 下标（`SPARSE_DIM=1M`） |
| Java 驱动 | `pgvector-java` | `PGvector`/`PGsparsevec` + `registerTypes` |
| 多租户 | `workspace_id` 行级过滤 | 单库多租户，btree 索引 |
| 连接管理 | 单例懒加载 Connection | 目标改为 HikariCP 连接池 |

---

## 附：代码映射

| 职责 | 类（重构后路径） |
|---|---|
| 检索层契约 | `store/retrieve/MemoryVectorStore.java` |
| 检索层实现（pgvector） | `store/retrieve/PgVectorMemoryStore.java` |
| 数据体层契约 | `store/record/MemoryRecordStore.java` |
| 数据体层实现（pgvector） | `store/record/PgVectorMemoryRecordStore.java` |
| 数据载体 | `store/model/{MemoryHit, MemoryL0Conversation, MemoryRecordEntry}.java` |
| 文件存储层 | `store/MemoryFileStore.java` |