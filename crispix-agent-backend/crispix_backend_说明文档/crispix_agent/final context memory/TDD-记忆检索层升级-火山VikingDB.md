# TDD - 记忆检索层升级：对齐腾讯 Agent Memory（引火山引擎 VikingDB + doubao-embedding）

## 元信息

| 字段 | 值 |
| --- | --- |
| 作者 | @axuan |
| 文档状态 | Draft（待评审） |
| 创建日期 | 2026-08-08 |
| 关联文档 | `memory-architecture-implementation-v7-refined.md`、`Crispix-Memory-Implementation-Cookbook.md` |
| 关联代码 | `AutoRecall`、`SqliteMemoryStore`、`L0Recorder`、`CoreL1Extractor`、`L1Deduper`、`MemoryPipeline` |

---

## 1. Context（背景）

本系统的长期记忆 `memory-core`（L0-L3）是腾讯 OpenClaw 单机形态的移植：原始对话写入 SQLite（`SqliteMemoryStore`），检索走 SQLite FTS5 关键词 BM25（`AutoRecall.searchL1` / `searchL0`），画像/场景/检查点写本地 Markdown 文件。

此前调研确认：腾讯官方线上托管方案 **TencentDB Agent Memory** 的数据底座是「**腾讯云向量数据库 + 文件存储**」，SQLite 只是 OpenClaw 本地单机（local-first）的默认后端，**线上链路从不用 SQLite**。当前系统在 `workspace.mode=sandbox` 下，`memory-core` 组件（SQLite/L0/Persona/Scene/Checkpoint）被钉死在 `LocalStorageTemplate`，与 offload 走沙箱形成「记忆域分裂」。

**领域**：AI Agent 长期记忆 —— 跨会话、跨任务的持久化经验沉淀与按需语义召回。

**相关方**：后端团队成员、使用电商视觉任务（手机壳主图等）的 Agent 用户、负责记忆资源治理的运维。

---

## 2. Problem Statement & Motivation（问题定义与动机）

### 我们要解决的问题

1. **线上记忆检索只有关键词、没有语义能力**
   - 现状：`AutoRecall` 用 `SqliteMemoryStore.searchL1`（FTS5 BM25）做检索，纯关键词匹配。
   - 影响：用户说"手机壳主图要暖色简约"入库后，换种说法"温馨的壳面配色"就召回不到，语义召回缺失。
   - 对比：腾讯 Agent Memory 用 Embedding + 向量库做语义检索 + 混合检索（关键词 + 向量 + RRF）。

2. **SQLite 在线上链路是"为用而用"，引入不必要的 CFS 同步成本**
   - 现状：`SqliteMemoryStore` 依赖本地文件路径做 JDBC；sandbox 模式必须先写本地缓存盘再同步到沙箱。
   - 影响：SQLite 二进制（memory.db + WAL/SHM）同步到云沙箱成本高、易损坏，而主流记忆库线上根本不这么干。开 CFS 的成本不如直接上托管向量库。
   - 判断：**"没必要为了用 SQLite 而用"** —— 线上链路应走向量库，SQLite 降级为本地开发缓存。

3. **memory-core 与 offload 存储域分裂（sandbox 模式）**
   - 现状：`memory-core` 钉死 `LocalStorageTemplate`（写本地），offload 走 `StorageTemplate`→Sandbox（写 AGS）。
   - 影响：同一用户记忆分散在本地磁盘与云沙箱两处，数据不一致，存在"记不住/丢记忆"风险。

### 为什么是现在

- P5 已对齐腾讯链路（`tencent_aligned=true`），P6 正准备 L4 软退役，正是重构检索层存储底座的最佳窗口。
- 用户已明确技术选型：向量库用**火山引擎 VikingDB**，embedding 用 **doubao-embedding**，SQLite 降级为本地模式。

### 不解决的后果

- **业务**：语义召回能力缺失，用户体验下降，Agent "记不住"关键约束。
- **技术**：SQLite 二进制云同步难题持续积压，sandbox 记忆域分裂风险累积。
- **用户**：换表述丢失记忆，跨会话偏好沉淀不稳定。

---

## 3. Scope（范围）

### In Scope（V1 - MVP）

- 引入 `MemoryVectorStore` 抽象接口（检索层门面，对齐 `StorageTemplate` 模式）。
- 实现 `VikingDbMemoryStore`（火山引擎实现，写入 + 语义检索 + 混合检索）。
- 引入 `DoubaoEmbeddingClient`（doubao-embedding 向量化）。
- 新增 `memory.vector.provider` 配置开关（`sqlite` / `vikingdb`），按 feature-flag 切换本地/线上检索链路。
- `AutoRecall` 从"直接依赖 SqliteMemoryStore"改为"依赖 MemoryVectorStore 抽象"。
- L1/L2/L3 写入链路接入向量库（线上）或保持 SQLite（本地）。
- 保持 SQLite 作为本地开发模式默认后端（降级而非删除）。

### Out of Scope（V1）

- 不删除 SQLite（V1 保留为本地模式缓存）。
- 不做记忆数据从 SQLite 到向量库的历史迁移（V2）。
- 不做 COS/CFS 大对象（L0 原始对话/offload）的迁移（现状文件存储已可用，V1 保留）。
- 不做多租户管理面板 / 记忆资源治理（对标 Memory Hub，V2+）。
- 不做 RAG 知识库 / 图检索（V2+）。

### Future Considerations（V2+）

- SQLite FTS 后端逐步下线，线上统一向量库。
- 记忆历史数据一次性 backfill 到向量库。
- 多租户隔离、记忆资产治理、审计溯源面板。

---

## 4. Technical Solution（技术方案）

### 架构总览

目标：**检索层从"SQLite FTS 单实现"升级为"MemoryVectorStore 抽象 + 双实现"，本地走 SQLite，线上走火山 VikingDB**，完全对齐腾讯 Agent Memory 的「向量库检索 + 文件存储大对象」双底座。

```
┌────────────────────────────────────────────────────────────────────┐
│                      应用接入层（Agent 链路）                        │
│   AutoRecall / L1Deduper / CoreL1Extractor / L0Recorder           │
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
        │ SQLite FTS5 (本地磁盘) │   │ VikingDB + doubao-embedding│
        │ (现存)               │   │ (火山，新增)              │
        └────────────┬─────────┘   └───────────┬──────────────┘
                     │                         │
        workspace.mode=local        workspace.mode=sandbox
   memory.vector.provider=sqlite    memory.vector.provider=vikingdb
```

### 关键组件

| 组件 | 职责 | 现状 | 变更 |
| --- | --- | --- | --- |
| `MemoryVectorStore` | 检索层抽象接口 | 不存在 | 新增 |
| `SqliteMemoryStore` | SQLite FTS5 实现 | 存在（被直接依赖） | 实现 `MemoryVectorStore`，降级为本地后端 |
| `VikingDbMemoryStore` | 火山向量库实现 | 不存在 | 新增 |
| `DoubaoEmbeddingClient` | doubao-embedding 向量化 | 不存在 | 新增 |
| `AutoRecall` | 自动召回 | 直接依赖 SqliteMemoryStore | 改依赖 `MemoryVectorStore` |
| `L1Deduper` | L1 去重 | 直接依赖 SqliteMemoryStore | 改依赖 `MemoryVectorStore` |
| `CoreL1Extractor` | L1 提取写入 | 直接写 SQLite | 写入经 `MemoryVectorStore` |
| `L0Recorder` | L0 双写 | 直接写 SQLite + JSONL | 写入经 `MemoryVectorStore` |

### 配置开关（feature-flag）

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
            endpoint: <VikingDB endpoint>
          embedding:
            provider: doubao
            model: doubao-embedding
            api_key: <火山方舟 key>
            dimension: 1024         # 与向量库索引维度对齐
```

切换规则：`memory.vector.provider=sqlite` → 装配 `SqliteMemoryStore`；`=vikingdb` → 装配 `VikingDbMemoryStore`。用 Spring `@ConditionalOnProperty` 实现互斥（与 `LocalStorageTemplate`/`SandboxStorageTemplate` 同模式）。

### 数据流

**线上写入（sandbox + vikingdb）：**
1. L0 原始对话 → `L0Recorder` → 文件存储（JSONL）+ `MemoryVectorStore`（L0 事件）
2. L1 原子事实 → `CoreL1Extractor` → 向量化 → VikingDB（event/profile）
3. L2 场景 / L3 persona → 向量库 profile 类型沉淀

**线上召回（AutoRecall）：**
1. 用户输入 → `DoubaoEmbeddingClient` 向量化
2. `VikingDbMemoryStore.search()` → VikingDB 语义检索（`search_memory`）
3. 命中不足 → 回退 L0 原始对话（语义或关键词）
4. 组装 `<recalled_memory>` 块注入

**本地（local + sqlite）：** 保持现状 FTS5 关键词检索，零改动。

### VikingDB 数据结构（对齐 VikingMem）

VikingDB 用 `collection` 承载记忆，`search_memory` 支持 `user_id` / `memory_type` / `time_range` 过滤：

| 字段 | 值 | 对应 L 层 |
| --- | --- | --- |
| `user_id` | workspaceId | 会话隔离键 |
| `memory_type` | `event_v1`（原子事件）/ `profile_v1`（画像） | L1 / L3 |
| `content` | 记忆文本 | - |
| `embedding` | doubao-embedding 向量 | 语义检索 |
| `created_at` / `updated_at` | 时间 | 时域过滤 |

### API 契约（MemoryVectorStore 抽象）

```java
public interface MemoryVectorStore {
    /** 写入一条原子记忆（L1）/ 或画像（L3） */
    void upsert(String workspaceId, String memoryType, String content, Map<String, Object> meta);
    /** 语义/关键词混合检索，返回命中记忆 */
    List<MemoryHit> search(String workspaceId, String query, int limit);
    /** 关键词检索（本地 FTS5 专用） */
    List<MemoryHit> searchKeyword(String workspaceId, String query, int limit);
    /** 按 workspaceId + 类型清理 */
    void deleteByWorkspace(String workspaceId, String memoryType);
    /** 连接生命周期管理（对标 closeWorkspace） */
    void closeWorkspace(String workspaceId);
}
```

### 数据库变更

- **VikingDB**：新建 `collection = crispix-memory`，索引维度对齐 doubao-embedding（如 1024）。
- **SQLite**：**无结构变更**（保留现有 `l1_records` / `l0_conversations` / FTS 虚拟表），仅作为本地后端被 `MemoryVectorStore` 包装。

---

## 5. Risks（风险）

| 风险 | 影响 | 概率 | 缓解 |
| --- | --- | --- | --- |
| VikingDB / 火山 embedding 不可用（网络/鉴权/限流） | 高（召回全挂） | 中 | 熔断 + 超时保护（复用 AutoRecall 5s 超时，失败跳过注入）；保留 SQLite 作为 fallback provider |
| embedding 维度/模型版本不匹配导致索引失效 | 高 | 中 | 维度配置化，向量库索引与 embedding 模型版本绑定，变更走迁移 |
| 双写一致性（写 SQLite vs 写向量库不同步） | 中 | 中 | feature-flag 单一 provider（不同时双写），避免双源不一致 |
| 语义召回引入噪声/误召回 | 中 | 高 | 混合检索（语义 + 关键词 + RRF），阈值过滤，保留人工反馈 |
| 迁移期历史数据不可召回 | 中 | 中 | V1 不迁移，SQLite 数据保留；V2 做 backfill |
| 成本超支（embedding 调用量） | 低 | 中 | embedding 缓存、批量写入、TPM 限流监控 |

---

## 6. Implementation Plan（实施计划）

| Phase | 任务 | 说明 | 预估 |
| --- | --- | --- | --- |
| **P1 - 抽象层** | 定义 `MemoryVectorStore` 接口 | 检索层门面，4 个方法 | 1d |
| | `SqliteMemoryStore` 实现接口 | 包一层，本地 FTS5 行为不变 | 1d |
| | 新增 `memory.vector.provider` 配置 + Spring 互斥装配 | feature-flag | 1d |
| **P2 - 火山接入** | `DoubaoEmbeddingClient` | doubao-embedding 向量化 + 缓存 | 2d |
| | `VikingDbMemoryStore` | collection 管理 + upsert + search | 3d |
| | VikingDB collection / 索引初始化 | 维度对齐 | 1d |
| **P3 - 链路改造** | `AutoRecall` 改依赖 `MemoryVectorStore` | 双实现切换 | 1d |
| | `L1Deduper` / `CoreL1Extractor` / `L0Recorder` 写入改走抽象 | 双实现切换 | 2d |
| **P4 - 测试** | 单元测试（接口契约 + 双实现 mock） | >80% | 2d |
| | Integration 测试（VikingDB 冒烟，可选真实环境） | 关键路径 | 2d |
| **P5 - 部署** | 灰度：provider 先切 sqlite 验证，再切 vikingdb | feature-flag 渐进 | 1d |

**依赖**：P1 必须先于 P3；P2 需火山 AK/SK 开通。

---

## 7. Testing Strategy（测试策略）

| 测试类型 | 范围 | 目标 | 方式 |
| --- | --- | --- | --- |
| 单元测试 | MemoryVectorStore 实现、AutoRecall 切换 | >80% | JUnit + Mockito |
| 集成测试 | 双 provider 装配、检索链路 | 关键路径 | Spring context 加载 |
| 契约测试 | MemoryVectorStore 接口 | 双实现行为一致 | 抽象断言 + 参数化 |

**关键场景：**
- ✅ `provider=sqlite` → AutoRecall 走 FTS5，行为与现状一致（回归防护）
- ✅ `provider=vikingdb` → AutoRecall 走语义检索，超时/异常跳过注入
- ✅ 双实现 `upsert`+`search`+`deleteByWorkspace` 契约一致
- ✅ 匿名用户 workspaceId 回退 sessionId 保持一致

---

## 8. Monitoring & Observability（监控与可观测）

| 指标 | 类型 | 告警阈值 |
| --- | --- | --- |
| `memory.recall.latency` | 延迟 | p95 > 500ms |
| `memory.recall.error_rate` | 错误率 | > 5% |
| `memory.vikingdb.call.failures` | 计数器 | > 5/min |
| `memory.embedding.tpm` | 用量 | 逼近限流阈值 |
| `memory.recall.hit_rate` | 命中率 | 趋势下降告警 |

**结构化日志**：召回耗时、provider、命中数、超时跳过、向量库错误。

---

## 9. Rollback Plan（回滚方案）

- **触发**：召回错误率 > 5%、向量库调用失败率高、语义召回质量明显下降。
- **回滚**：feature-flag `memory.vector.provider` 从 `vikingdb` 切回 `sqlite`，AI 秒级生效，回归 FTS5 关键词检索。
- **数据**：V1 不迁移历史数据，SQLite 数据始终保留，回滚无数据损失。
- **验证**：回滚后跑全量 memory-core 测试确认检索恢复。

---

## 10. Alternatives Considered（备选方案）

| 方案 | 优点 | 缺点 | 结论 |
| --- | --- | --- | --- |
| **火山 VikingDB + doubao-embedding**（选中） | 语义检索、托管免运维、与腾讯双底座对齐、用户偏好 | 外部依赖、成本 | ✅ 选：语义能力 + 托管 |
| 自建 Milvus/Qdrant | 开源可控、可本地跑 | 运维成本高、需自管集群 | 备选，V1 不采用 |
| 保留 SQLite FTS + 加 Embedding 增强 | 零新增存储 | 无托管向量库、语义检索弱、sandbox 二进制约束仍在 | 不满足线上诉求 |
| 腾讯云向量数据库 | 与腾讯官方完全一致 | 用户明确偏好火山 | 备选 |
| CFS 放 SQLite | SQLite 可上云 | 成本高、为用而用、二进制同步复杂 | ❌ 用户已否决 |

---

## 11. Open Questions（待决问题）

| # | 问题 | 影响 | 状态 |
| --- | --- | --- | --- |
| 1 | VikingDB collection 命名与多环境隔离策略 | 数据隔离 | 待定 |
| 2 | embedding 维度（1024 vs 2048）与模型版本 | 索引兼容 | 待定 |
| 3 | 是否要 L1 事件与 L3 画像分两个 collection | 检索过滤 | 待定 |
| 4 | 阿里 / 火山双云厂商是否都要支持（当前只做火山） | 成本与供应商 | 用户已偏火山 |
| 5 | 历史 SQLite 数据 V2 backfill 的触发条件 | 数据连续性 | 待定 |

---

## 12. 验证清单（Validation）

- [ ] 抽象层 `MemoryVectorStore` 契约明确，双实现行为一致
- [ ] `memory.vector.provider` feature-flag 互斥装配生效
- [ ] `AutoRecall` 依赖抽象，双 provider 可切换
- [ ] 至少 3 个风险 + 缓解措施
- [ ] 回滚方案（feature-flag 切回 sqlite）明确
- [ ] 监控指标 + 告警阈值定义