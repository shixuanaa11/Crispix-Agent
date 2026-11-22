# TDD - 记忆检索层线上化：火山 VKingDB 裸向量库 + doubao-embedding（终稿）

## 元信息

| 字段 | 值 |
| --- | --- |
| 作者 | @axuan |
| 文档状态 | Draft（终稿，待评审） |
| 更新日期 | 2026-08-09 |
| 关联文档 | `memory-architecture-implementation-v7-refined.md`、`Crispix-Memory-Implementation-Cookbook.md`、`L1-L2-L3提取链路对齐-腾讯-架构改造方案.md` |
| 关联代码 | `AutoRecall`、`SqliteMemoryStore`、`L0Recorder`、`CoreL1Extractor`、`L1Deduper`、`CoreMemoryPipeline`、`TurnIndexResolver`、`MemoryCleaner` |

---

## 0. 决策摘要（本版新增）

经过多轮选型讨论，最终**收敛并锁定**为：

> **选：火山 VKingDB 裸向量库（VectorDB）+ doubao-embedding，作为纯向量库使用。线上检索层完全转向量库，SQLite 降级为本地开发模式后端。**

排除项（本版明确弃选）：
- ❌ **VikingMem 记忆库 / 阿里百炼记忆库**（托管记忆）：已自研 L1/L2/L3，再上托管记忆=过度封装，机制重复。
- ❌ **阿里百炼知识库**（文档 RAG）：偏离对话记忆。
- ❌ **阿里 DashVector**：合格备选，但用户明确定位火山，且火山 rerank 内置。
- ❌ **硬用 SQLite + 开 CFS**：二进制同步易损坏、多实例单写者冲突、成本高、且仍缺语义检索——四重不划算。

**关键架构决策**：SQLite 换向量库时**不搞一刀切**，按操作类型分流：
- **检索类**（searchL1/searchL0）→ 向量库（SearchByVector 混合检索）。
- **简单查库类**（count/listByType/listL0After/listRecentL0/findL0BySourceIds）→ 文件/JSONL（已有双写）。
- **写操作**（upsert/insert/update/delete/merge）→ 向量库 upsert + 文件 JSONL 双写。

**真源定位（本版定案，消除双写歧义）**：**文件 JSONL（`conversations/*.jsonl` + `records/*.jsonl`）是唯一最终真源（source of truth）**；向量库（VikingDB）只是**可随时重建的检索索引**。
- 写入：先写文件（事务内落盘）→ 再 upsert 向量库；向量库失败不影响真源。
- 检索：优先向量库；向量库不可用时可降级为文件侧关键词（见 §5.5）。
- 重建：索引损坏/维度变更时，可从文件全量重建向量库，无需担心数据丢失。
- 回滚：切回 `provider=sqlite` 时，可从 `records/*.jsonl` backfill 到 SQLite（见 §13）。

> 该定位使「数据安全性」不再依赖云端向量库，切片/回滚/重建天然安全，与腾讯「向量库 = 索引、文件 = 原文」的底座一致。

---

## 1. Context（背景）

本系统的长期记忆 `memory-core`（L0-L3）是腾讯 OpenClaw 单机形态的移植：原始对话写入 SQLite（`SqliteMemoryStore`），检索走 SQLite FTS5 关键词 BM25（`AutoRecall.searchL1/searchL0`），画像/场景/检查点写本地 Markdown 文件。

**线上形态**：腾讯官方线上托管方案 **TencentDB Agent Memory** 的数据底座是「**腾讯云向量数据库 + 文件存储**」，SQLite 只是 OpenClaw 本地单机（local-first）的默认后端，**线上链路从不用 SQLite**。当前系统在 `workspace.mode=sandbox` 下，`memory-core` 组件被钉死在 `LocalStorageTemplate`，与 offload 走沙箱形成「记忆域分裂」。

**领域**：AI Agent 长期记忆 —— 跨会话、跨任务的持久化经验沉淀与按需语义召回。

---

## 2. Problem Statement & Motivation（问题定义与动机）

1. **线上记忆检索只有关键词、没有语义能力**
   - 现状：`AutoRecall` 用 `SqliteMemoryStore.searchL1`（FTS5 BM25）检索，纯关键词。
   - 影响：用户说"手机壳主图要暖色简约"入库后，换种说法"温馨的壳面配色"就召回不到。
   - 对比：腾讯 Agent Memory 用 Embedding + 向量库做语义检索 + 混合检索（关键词 + 向量 + RRF）。

2. **SQLite 在线上链路是"为用而用"，引入不必要的 CFS 同步成本**
   - 现状：`SqliteMemoryStore` 依赖本地文件路径做 JDBC；sandbox 模式必须先写本地缓存盘再同步到沙箱。
   - 影响：SQLite 二进制（memory.db + WAL/SHM）同步到云沙箱成本高、易损坏，而主流记忆库线上根本不这么干。

3. **memory-core 与 offload 存储域分裂（sandbox 模式）**
   - 现状：`memory-core` 钉死 `LocalStorageTemplate`（写本地），offload 走 `StorageTemplate`→Sandbox（写 AGS）。

4. **Sparse 向量依赖 SQLite FTS 的误解（本版澄清）**
   - 曾担心"线上不用 SQLite 后 Sparse-BM25 没法算"。**澄清**：Sparse 向量是「关键词→权重」的稀疏表示，用独立 Sparse-BM25 算法从文本计算，**不依赖 SQLite**。腾讯线上（sparse encoder）、Milvus、火山都用独立 sparse 生成。Java 用 Lucene BM25 或自实现即可。

### 为什么是现在
- P5 已对齐腾讯链路（`tencent_aligned=true`），P6 正准备 L4 软退役，正是重构检索层存储底座的最佳窗口。
- 选型已收敛：**火山 VKingDB 裸向量库 + doubao-embedding**，SQLite 降级为本地模式。

---

## 3. Scope（范围）

### In Scope（V1 - MVP）
- 引入 `MemoryVectorStore` 抽象接口（检索层门面）。
- 实现 `VikingDbMemoryStore`（火山裸向量库实现：写入 + 语义检索 + 混合检索）。
- 引入 `DoubaoEmbeddingClient`（doubao-embedding 向量化）。
- 引入 Sparse 生成组件（独立 Sparse-BM25，不依赖 SQLite）。
- 新增 `memory.vector.provider` 配置开关（`sqlite` / `vikingdb`），feature-flag 切换。
- `AutoRecall` 从"直接依赖 SqliteMemoryStore"改为"依赖 MemoryVectorStore 抽象"。
- L1/L2/L3 写入链路接入向量库（线上）或保持 SQLite（本地）。
- **简单查库链路迁到文件/JSONL**（详见 §6）。
- 保持 SQLite 作为本地开发模式默认后端（降级而非删除）。

### Out of Scope（V1）
- 不删除 SQLite（V1 保留为本地模式缓存）。
- 不做 SQLite → 向量库历史数据迁移（V2）。
- 不做 COS/CFS 大对象（L0 原始对话/offload）迁移（V1 保留文件存储）。
- 不做图/实体关联（Zep/Graphiti 式，V2+）。
- 不做多租户管理面板 / 记忆资源治理（V2+）。

### Future Considerations（V2+）
- SQLite FTS 后端逐步下线，线上统一向量库。
- 历史数据一次性 backfill。
- 时态戳（事实有效期，借鉴 Zep/Graphiti）。
- 图/实体关联（跨会话多跳召回）。

---

## 4. 主流记忆库印证（本版新增）

本方案并非偏门，而是 2026 主流记忆系统的共识：

| 记忆库 | 存储底座 | 检索 | 简单查库处理 |
| --- | --- | --- | --- |
| **Mem0 (v3)** | 向量库(事实) + 实体库 + SQLite(历史审计) | 语义+BM25+实体 多信号融合 | 历史→SQLite，消息窗口→SQL |
| **Zep/Graphiti** | 图DB(节点+边+向量+全文) | 向量+BM25+图遍历+时态 | 用户/会话/消息→图DB |
| **Letta/MemGPT** | core(工具/self) + recall(对话) + archival(向量) | Agent 自管理 tier 晋升 | core 层就是 KV |
| **腾讯** | TCVDB(向量库) + 文件存储 | dense+sparse+RRF | 轮次/断点走文件，L0 原文在文件 |

**关键印证**：没有一家把"简单查库"（计数/轮次/历史/消息窗口）塞进向量库。本方案的「向量库检索 + 文件简单查库 + 自研 L1/L2/L3」与腾讯完全同构、与 Mem0 高度一致。

---

## 5. Technical Solution（技术方案）

### 5.1 架构总览

```
┌────────────────────────────────────────────────────────────────────┐
│                      应用接入层（Agent 链路）                        │
│   AutoRecall / L1Deduper / CoreL1Extractor / L0Recorder /          │
│   CoreMemoryPipeline / TurnIndexResolver                            │
└───────────────────────────────┬────────────────────────────────────┘
                                │ 依赖抽象
                                ▼
┌────────────────────────────────────────────────────────────────────┐
│           MemoryVectorStore（检索层门面，新增抽象）                  │
│           ┌─────────────────┐        ┌─────────────────┐          │
│           │ SqliteMemoryStore│       │ VikingDbMemoryStore│        │
│           │ (本地模式/降级)   │       │ (线上模式/火山)   │        │
│           └────────┬────────┘        └────────┬────────┘          │
└────────────────────┼─────────────────────────┼────────────────────┘
                     │                         │
        ┌────────────▼─────────┐   ┌───────────▼──────────────┐
        │ SQLite FTS5 (本地磁盘) │   │ VKingDB + doubao-embedding│
        │ (现存, 降级)          │   │ + Sparse-BM25(独立)      │
        └──────────────────────┘   └──────────────────────────┘

        简单查库（计数/轮次/断点/来源） → 文件/JSONL（已有双写）
        workspace.mode=local           workspace.mode=sandbox
   memory.vector.provider=sqlite       memory.vector.provider=vikingdb
```

### 5.2 关键组件

| 组件 | 职责 | 现状 | 变更 |
| --- | --- | --- | --- |
| `MemoryVectorStore` | 检索层抽象接口 | 不存在 | 新增 |
| `SqliteMemoryStore` | SQLite FTS5 实现 | 存在（被直接依赖） | 实现 `MemoryVectorStore`，降级为本地后端 |
| `VikingDbMemoryStore` | 火山裸向量库实现 | 不存在 | 新增 |
| `DoubaoEmbeddingClient` | doubao-embedding 向量化 | 不存在 | 新增 |
| `SparseBM25Encoder` | 独立 Sparse 向量生成 | 不存在 | 新增 |
| `AutoRecall` | 自动召回 | 直接依赖 SqliteMemoryStore | 改依赖 `MemoryVectorStore` |
| `L1Deduper` | L1 去重 | 直接依赖 SqliteMemoryStore | 改依赖 `MemoryVectorStore` |
| `CoreL1Extractor` | L1 提取写入 | 直接写 SQLite | 写入经 `MemoryVectorStore` |
| `L0Recorder` | L0 双写 | 直接写 SQLite + JSONL | 写入经 `MemoryVectorStore` |
| `TurnIndexResolver` | 轮次解析 | 直接查 SQLite | 改查文件/JSONL |
| `CoreMemoryPipeline` | 断点/游标 | 直接查 SQLite | 改查文件/JSONL |
| `MemoryCleaner` | 生命周期 GC | 关 SQLite 连接 | 改走 `MemoryVectorStore.closeWorkspace` + 文件 GC |

### 5.3 配置开关（feature-flag）

```yaml
autobots:
  autoagent:
    agent:
      memory:
        vector:
          provider: sqlite          # sqlite（本地开发/降级） | vikingdb（线上）
          vikingdb:
            region: <火山地域>
            ak: <AK>
            sk: <SK>
            collection: crispix-memory
            index: crispix-mem-index
            endpoint: <VikingDB endpoint>
          embedding:
            provider: doubao
            model: doubao-embedding
            api_key: <火山方舟 key>
            dimension: 1024         # 与向量库索引维度对齐
          sparse:
            enabled: true           # 是否启用 Sparse-BM25 关键词路
            backend: lucene         # lucene | custom
```

切换规则：`memory.vector.provider=sqlite` → 装配 `SqliteMemoryStore`；`=vikingdb` → 装配 `VikingDbMemoryStore`。用 Spring `@ConditionalOnProperty` 实现互斥（与 `StorageTemplate` 同模式）。

### 5.4 API 契约（MemoryVectorStore 抽象）

```java
public interface MemoryVectorStore {
    /** 写入一条原子记忆(L1)/画像(L3)，含 dense + sparse + 标量字段 */
    void upsert(String workspaceId, String memoryType, String content, Map<String, Object> meta);
    /** 语义 + 关键词混合检索，返回命中记忆 */
    List<MemoryHit> search(String workspaceId, String query, int limit);
    /** 关键词单路检索（回退/降级用） */
    List<MemoryHit> searchKeyword(String workspaceId, String query, int limit);
    /** 按 workspaceId + 类型清理 */
    void deleteByWorkspace(String workspaceId, String memoryType);
    /** 连接生命周期管理（对标 closeWorkspace） */
    void closeWorkspace(String workspaceId);
}
```

### 5.5 混合检索方案（对齐腾讯）

腾讯的做法：**dense(sparse) + BM25(sparse) 双路 + RRF 融合**，关键词索腾讯自建。火山 VKingDB 原生支持 `HNSW_HYBRID` 混合索引：

- **写入**：每条记忆生成 `dense_vector`（doubao-embedding）+ `sparse_vector`（Sparse-BM25 关键词权重）→ upsert 到集合。
- **查询**：query 生成 dense + sparse → `SearchByVector(order_by_vector: {vectors, sparse_vectors}, dense_weight)` 一个请求完成「语义+关键词」融合。
- **融合算法**：火山用 `dense_weight` 加权（[0.2,1]），非 RRF 名次，但效果等价（都解决"关键词+语义"）。
- **可选 Rerank**：`search_and_generate` 内置 `rerank_switch + m3-v2-rerank`，比腾讯更省事（V2 启用）。

数据流：
1. 用户输入 → `DoubaoEmbeddingClient` 生成 dense + `SparseBM25Encoder` 生成 sparse。
2. `VikingDbMemoryStore.search()` → `SearchByVector` 混合检索。
3. 命中不足 → 回退 L0（**文件侧关键词检索，V1 定案**；L0 向量化留 V2，详见下方）。
4. 组装 `<recalled_memory>` 块注入。

**L0 语义回退定案（本版新增）**：L0 是海量原始对话，全量向量化成本高（与 §8 成本基线一致）。V1 **L0 回退走文件侧关键词检索**（对 `conversations/*.jsonl` 做分词+BM25，或复用 SparseBM25Encoder 生成的 sparse 在文件内打分），**L0 批量向量化留 V2**。这避免 L0 全量 embedding 的成本，同时保留"L1 命中不足回退 L0"的可追溯能力。

**中文分词（本版新增）**：Sparse-BM25 的关键词路在**中文**场景高度依赖分词——不做中文分词，BM25 关键词召回与专有名词命中目标会落空。因此：
- `SparseBM25Encoder` 的 `backend: lucene` 需**内置中文分词**（IK Analyzer / HanLP / jieba-java 三选一），词项=中文分词 token。
- 查询侧与文档侧使用**同一分词器**，保证 sparse 维度对齐。
- 配置项 `sparse.segmenter: ik | hanlp | jieba`（默认 `ik`）。

**召回准入线（本版新增）**：语义召回默认全部注入会污染上下文。定义准入规则：
- similarity 下限：dense 相似度 < 阈值（默认 `0.35`，可配）不入注入。
- 命中上限：单次注入记忆条数上限（默认 `N=8`，可配）。
- 混合检索经 `dense_weight` 融合后，对最终 score 应用同一准入线。

### 5.6 VikingDB 数据结构

| 字段 | 值 | 对应 L 层 |
| --- | --- | --- |
| `user_id` | workspaceId | 会话隔离键 |
| `memory_type` | `episodic` / `persona` / `instruction` | L1 / L3 |
| `content` | 记忆文本 | - |
| `dense_vector` | doubao-embedding 向量 | 语义检索 |
| `sparse_vector` | Sparse-BM25 关键词权重 | 关键词检索 |
| `created_at` / `updated_at` | 时间 | 时域过滤 |
| `source_message_ids` | 来源消息 ID | 溯源 |

---

## 6. 简单查库链路迁移（本版核心新增）

SQLite 里的"非检索"方法，**不塞进向量库**，迁到文件/JSONL（已有双写）。这是与主流一致的关键决策。

| SQLite 方法 | 用途 | 链路 | 迁往 |
| --- | --- | --- | --- |
| `countL0BySessionAndRole` | 轮次序号 | TurnIndexResolver | 文件 JSONL 行计数 |
| `countL0` / `countL1` | 总行数（审计/日志） | L0Recorder/CoreL1Extractor | 文件行数 |
| `listByType` | persona/episodic 全量过滤 | CoreMemoryPipeline L3 触发 | 文件 JSONL 过滤 |
| `listL0After` | 按时间游标增量读 | CoreMemoryPipeline 断点续跑 | 文件 JSONL 游标 |
| `listRecentL0` | 最近 N 条 | CoreMemoryPipeline 断点记忆 | 文件 JSONL 倒序 |
| `findL0BySourceIds` | 来源反查 | 溯源（当前无主代码调用点） | 文件 JSONL 按 id 查 |

> 说明：这些方法归根到底都是对**原始对话/记忆记录**的增强查询，数据本体在 `conversations/*.jsonl` 与 `records/*.jsonl`（已有双写）。线上模式直接读文件即可，无需 SQLite、无需开 CFS。

### 6.1 线上模式文件系统目录结构（本版新增）

线上模式（`provider=vikingdb`）下，SQLite 的**检索索引**（`memory.db` 的 `l1_fts`/`l0_fts`）被向量库替代，但**简单查库**与**数据本体**迁回文件。因此线上文件系统需承载原 SQLite 的 L0/L1 记录数据。所有路径相对 **workspace 根**（本地 `{user.dir}/tmp/workspace/{workspaceId}/`，沙箱经 AGS）。

```
.memory/
├── memory-core/                    # core 记忆子空间（L0-L3）
│   ├── conversations/              # L0 原始对话（本体，原 l0_conversations 迁于此）
│   │   ├── 2026-08-09.jsonl        #   按天分片，一行一消息
│   │   └── ...
│   ├── records/                    # 【新增】L1 记忆记录（原 l1_records 迁于此）
│   │   ├── 2026-08-09.jsonl        #   按天分片，一行一 L1 记忆
│   │   └── ...
│   ├── persona.md                  # core-L3 用户画像（≤2000 字符）
│   ├── scene_blocks/               # core-L2 场景块
│   │   ├── 手机壳主图.md
│   │   └── ...
│   ├── .metadata/
│   │   ├── scene_index.json        # 场景索引（name/summary/heat）
│   │   ├── checkpoint.json         # 管线状态检查点（两个命名空间）
│   │   └── embedding_meta.json     # 【新增】embedding provider/dimension 兼容信息
│   └── .backup/                    # persona 重写前备份（保留 3 份）
│       ├── persona-20260809-100512-1.md
│       └── ...
└── context-offload/{agentName}/    # 上下文卸载子空间（agentName 默认 default）
    ├── offload-{sessionId}.jsonl   # L1 工具调用级摘要，每 session 独立
    ├── state.json                  # PluginState 持久化
    ├── refs/                       # L0 工具结果原文
    │   ├── {toolCallId}-{iso}.md
    │   └── ...
    └── mmds/                       # L2 Mermaid 无限画布
        ├── 001-{label}.mmd
        └── ...
```

**线上 vs 本地差异**：线上模式文件系统相比本地多承载两类"原 SQLite 数据"：

| 新增/保留文件 | 原 SQLite 位置 | 作用 | 对应链路 |
| --- | --- | --- | --- |
| `conversations/*.jsonl` | `l0_conversations` 表 | L0 原始对话本体 | 已有（L0Recorder 双写） |
| `records/*.jsonl`（新增） | `l1_records` 表 | L1 记忆记录本体 | CoreL1Extractor/L1Deduper 写入 |
| `.metadata/embedding_meta.json`（新增） | （SQLite 无此表） | 记录 embedding provider/dimension，控制向量表重建 | 适配管理 |

**关键变化**：
1. `memory.db` **不再出现在线上目录**——检索索引被向量库取代，本地 SQLite 仅 local 模式使用。
2. 原 SQLite 的 L0/L1 数据本体通过 `conversations/*.jsonl`（已有）+ `records/*.jsonl`（新增）落文件。
3. 原 SQLite 的简单查库（count/listByType/listL0After/listRecentL0/findL0）改读这些 JSONL。
4. 原 SQLite 的检索索引（l1_fts/l0_fts）改由向量库 `SearchByVector` 承担。

**简单查库链路与文件映射**：

| SQLite 方法（原） | 线上改为读 | 文件 |
| --- | --- | --- |
| `countL0BySessionAndRole` | 轮次序号 | `conversations/*.jsonl` 按 session+role 计数 |
| `countL0` | L0 总数 | `conversations/*.jsonl` 行数 |
| `countL1` | L1 总数 | `records/*.jsonl` 行数 |
| `listByType` | persona/episodic 过滤 | `records/*.jsonl` 按 type 过滤 |
| `listL0After` | 断点增量读 | `conversations/*.jsonl` 按 recorded_at 游标 |
| `listRecentL0` | 断点记忆 | `conversations/*.jsonl` 倒序 N 条 |
| `findL0BySourceIds` | 来源反查 | `conversations/*.jsonl` 按 record_id 查 |

---

## 7. 数据库变更

- **VikingDB**：新建 `collection=crispix-memory`，`HNSW_HYBRID` 索引，dense 维度对齐 doubao-embedding（如 1024）。
- **SQLite**：**无结构变更**（保留现有 `l1_records`/`l0_conversations`/FTS），仅作为本地后端被 `MemoryVectorStore` 包装。
- **文件**：保留 `conversations/*.jsonl`、`records/*.jsonl`、`persona.md`、`scene_blocks`、`checkpoint.json`。

---

## 8. 成本估算（本版新增）

| 成本项 | 线上向量库（推荐） | 硬用 SQLite+CFS（弃） |
| --- | --- | --- |
| 向量库存储 | VKingDB 按量/包月，小规模很低 | —— |
| CFS 文件存储 | 不需要（向量库托管） | 需开，按容量+IOPS |
| Sparse 计算 | 纯内存零成本 | 依赖本地 SQLite 需同步 |
| Embedding | doubao-embedding 按 token | 同 |
| 运维 | 托管免运维 | SQLite 二进制+WAL 同步易损坏 |
| 多实例并发 | 原生支持 | 单写者冲突(SQLITE_BUSY) |

> do了一版初步估算：小规模（5 万条记忆）下，向量库存储 + embedding 月度成本远低于 CFS + 运维成本，且获得语义检索能力。

---

## 9. Risks（风险）

| 风险 | 影响 | 概率 | 缓解 |
| --- | --- | --- | --- |
| VKingDB/embedding 不可用（网络/鉴权/限流） | 高（召回全挂） | 中 | 熔断 + 超时保护（复用 AutoRecall 5s 超时，失败跳过注入）；保留 SQLite fallback provider |
| embedding 维度/模型版本不匹配 | 高 | 中 | 维度配置化，向量库索引与 embedding 版本绑定，变更走迁移 |
| sparse 生成质量影响关键词召回 | 中 | 中 | Sparse-BM25 算法调优，可关 `sparse.enabled` 纯 dense 降级 |
| 双写一致性（写向量库 vs 文件不同步） | 中 | 中 | feature-flag 单一 provider（不同时双写） |
| 语义召回引入噪声/误召回 | 中 | 高 | 混合检索 + 阈值过滤 + 保留人工反馈 |
| SQLite 历史数据线上不可召回 | 中 | 中 | V1 不迁移，SQLite 数据保留；V2 backfill |
| 成本超支（embedding 调用量） | 低 | 中 | embedding 缓存、批量写入、TPM 限流监控 |

---

## 10. Implementation Plan（实施计划）

| Phase | 任务 | 说明 | 预估 |
| --- | --- | --- | --- |
| **P1 - 抽象层** | 定义 `MemoryVectorStore` 接口 | 检索层门面，5 个方法 | 1d |
| | `SqliteMemoryStore` 实现接口 | 包一层，本地 FTS5 行为不变 | 1d |
| | 新增 `memory.vector.provider` 配置 + Spring 互斥装配 | feature-flag | 1d |
| **P2 - 火山接入** | `DoubaoEmbeddingClient` | doubao-embedding 向量化 + 缓存 | 2d |
| | `SparseBM25Encoder` | 独立 Sparse 生成（Lucene BM25） | 2d |
| | `VikingDbMemoryStore` | collection 管理 + upsert + 混合检索 | 3d |
| | VKingDB collection/索引初始化 | 维度对齐 + HNSW_HYBRID | 1d |
| **P3 - 链路改造** | `AutoRecall` 改依赖 `MemoryVectorStore` | 双实现切换 | 1d |
| | `L1Deduper`/`CoreL1Extractor`/`L0Recorder` 写入改走抽象 | 双实现切换 | 2d |
| | 简单查库链路迁文件（TurnIndexResolver/断点/来源） | 见 §6 | 2d |
| **P4 - 测试** | 单元测试（接口契约 + 双实现 mock） | >80% | 2d |
| | Integration 测试（VKingDB 冒烟，可选真实环境） | 关键路径 | 2d |
| **P5 - 部署** | 灰度：provider 先切 sqlite 验证，再切 vikingdb | feature-flag 渐进 | 1d |

**依赖**：P1 必须先于 P3；P2 需火山 AK/SK 开通。

---

## 11. Testing Strategy（测试策略）

| 测试类型 | 范围 | 目标 | 方式 |
| --- | --- | --- | --- |
| 单元测试 | MemoryVectorStore 实现、AutoRecall 切换、SparseEncoder | >80% | JUnit + Mockito |
| 集成测试 | 双 provider 装配、检索链路 | 关键路径 | Spring context 加载 |
| 契约测试 | MemoryVectorStore 接口 | 双实现行为一致 | 抽象断言 + 参数化 |

**关键场景：**
- ✅ `provider=sqlite` → AutoRecall 走 FTS5，行为与现状一致（回归防护）
- ✅ `provider=vikingdb` → AutoRecall 走混合检索，超时/异常跳过注入
- ✅ 双实现 `upsert`+`search`+`deleteByWorkspace` 契约一致
- ✅ Sparse 生成与 dense 维度对齐，索引可检索
- ✅ 简单查库链路（轮次/断点/来源）迁文件后行为一致
- ✅ 匿名用户 workspaceId 回退 sessionId 保持一致

---

## 12. Monitoring & Observability（监控与可观测）

| 指标 | 类型 | 告警阈值 |
| --- | --- | --- |
| `memory.recall.latency` | 延迟 | p95 > 500ms |
| `memory.recall.error_rate` | 错误率 | > 5% |
| `memory.vikingdb.call.failures` | 计数器 | > 5/min |
| `memory.embedding.tpm` | 用量 | 逼近限流阈值 |
| `memory.recall.hit_rate` | 命中率 | 趋势下降告警 |

---

## 13. Rollback Plan（回滚方案）

- **触发**：召回错误率 > 5%、向量库调用失败率高、语义召回质量明显下降。
- **回滚**：feature-flag `memory.vector.provider` 从 `vikingdb` 切回 `sqlite`，AI 秒级生效，回归 FTS5 关键词检索。
- **数据**：V1 不迁移历史数据，SQLite 数据始终保留，回滚无数据损失。
- **线上新增记忆回灌（本版新增）**：线上运行期新增的 L1 只落在向量库 + `records/*.jsonl`，**SQLite 依旧没有**。回滚到 `provider=sqlite` 前，需先从 `records/*.jsonl` **backfill 到 SQLite `l1_records`**（幂等，按 `record_id` 判重），避免"回滚即丢线上新增记忆"。对应 L0 同理（`conversations/*.jsonl` → `l0_conversations`）。
- **验证**：回滚后跑全量 memory-core 测试 + backfill 幂等校验，确认 FTS 检索恢复且无重复插入。

---

## 14. Alternatives Considered（备选方案）

| 方案 | 优点 | 缺点 | 结论 |
| --- | --- | --- | --- |
| **火山 VKingDB 裸向量库 + doubao-embedding**（选） | 语义检索+混合检索原生、托管免运维、与腾讯双底座对齐、用户偏好 | 外部依赖、成本 | ✅ 选：语义能力 + 混合检索 + 避免过度封装 |
| 阿里 DashVector | 同为纯向量库、Proxima 混合检索 | 用户偏好火山、rerank 需自查 | 备选 |
| 火山 VikingMem 记忆库 | 事件+画像托管、对齐腾讯 L1/L3 | 过度封装（已自研 L1/L3）、成本高 | ❌ 弃 |
| 阿里百炼记忆库 | 托管记忆、成本低有免费额度 | 过度封装 | ❌ 弃 |
| 阿里百炼知识库 | 文档 RAG | 偏离对话记忆、封装最重 | ❌ 弃 |
| 硬用 SQLite + 开 CFS | 零新增存储 | 二进制同步易损坏、单写者冲突、成本高、仍缺语义 | ❌ 弃 |
| 自建 Milvus/Qdrant | 开源可控 | 运维成本高 | 备选，V1 不采用 |

---

## 15. 验证清单（Validation）

- [ ] `MemoryVectorStore` 契约明确，双实现行为一致
- [ ] `memory.vector.provider` feature-flag 互斥装配生效
- [ ] `AutoRecall` 依赖抽象，双 provider 可切换
- [ ] Sparse-BM25 生成与 dense 维度对齐，混合检索可召回专有名词
- [ ] 简单查库链路（轮次/断点/来源）迁文件后行为一致
- [ ] 至少 3 个风险 + 缓解措施
- [ ] 回滚方案（feature-flag 切回 sqlite）明确
- [ ] 监控指标 + 告警阈值定义