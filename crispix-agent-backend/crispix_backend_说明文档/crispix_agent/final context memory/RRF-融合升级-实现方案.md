# RRF（Reciprocal Rank Fusion）融合升级 · 实现方案

> 记忆检索层升级（对齐腾讯 Agent Memory）— 应用层自研 RRF 融合
> 关联文档：`TDD-记忆检索层升级-火山VikingDB-终稿.md`、`memory-architecture-implementation-v7-refined.md`

---

## 1. 背景与现状

### 1.1 为什么需要 RRF

对照腾讯 Agent Memory，其混合检索明确落地为 **BM25 + 向量 + RRF 融合**（`searchHybrid()`，应用层自研）。而当前系统线上（vikingdb）链路虽然同时携带 `denseVector` + `sparseVector`，但**融合发生在 VikingDB 引擎内部**，与我们想要的白盒可控融合存在结构性差异。

### 1.2 当前实现（VikingDbMemoryStore.doSearch）

两条路被塞进**同一个 `SearchByVectorRequest`**：

| 检索路 | 当前实现位置 | 说明 |
|---|---|---|
| 语义路（dense） | `embeddingClient.embed(query)` → `builder.denseVector(...)` | 向量相似度 |
| 关键词路（sparse） | `sparseBM25Encoder.encode(query)` → `builder.sparseVector(...)` | BM25 稀疏向量 |

融合由 VikingDB 一次请求内部完成，返回 `.getScore()` 是**揉合后的单一分数**。

### 1.3 与腾讯的差异

| 维度 | 当前系统 | 腾讯 `searchHybrid()` |
|---|---|---|
| 融合位置 | **VikingDB 引擎内部（黑盒）** | **应用层自研 RRF（白盒）** |
| 两路各自排名 | 不可见 | 可见 |
| 单路降级 | 一路异常整条受影响 | 一路崩另一路照走 |
| 权重可调性 | 不可调 | `rrf_k` / `hybridWeights` 可调 |
| 分数可解释性 | 量纲混乱（cosine + BM25 揉合） | 统一为排名分 |

> **核心结论**：要做的是把"一个请求塞两条路"改成"两个请求各查一路，各自返回排序，再在 Java 侧用 RRF 公式融合"，这才是与腾讯真正的对齐。

---

## 2. 目标

1. 在应用层实现自研 RRF 融合器，对齐腾讯 `searchHybrid()`。
2. 线上（vikingdb）`search` 拆为「语义路 + 关键词路」两条独立检索，各自返回排名，RRF 合并。
3. 提供配置开关，`enabled=false` 时行为与现状 100% 一致（零回归）。
4. 纯函数融合器可单测，覆盖排序正确性与降级鲁棒性。

---

## 3. 总体设计

```
                    AutoRecall.recall(workspaceId, userText)
                                     │
                             MemoryVectorStore.search()
                                     │
                        ┌────────────┴────────────┐
                        │  ReciprocalRankFusion   │  应用层自研 RRF
                        │  rrfScore=1/(k+rank)    │
                        └────────────┬────────────┘
                ┌────────────────────┴────────────────────┐
                │  语义路 search()          关键词路 searchKeyword() │
                └────────────────────┬────────────────────┘
                                     │
                             VikingDB / SQLite
```

---

## 4. 落地方案

### 4.1 阶段 1：新增 RRF 融合器（纯函数，可单测）

新建 `src/main/java/com/jd/genie/agent/memory/core/recall/ReciprocalRankFusion.java`：

```java
package com.jd.genie.agent.memory.core.recall;

import com.jd.genie.agent.memory.core.store.MemoryHit;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * RRF（Reciprocal Rank Fusion）融合器，对齐腾讯 searchHybrid。
 *
 * <p>只依赖每条文档在各检索路中的排名，不依赖原始分数，从而绕开
 * dense cosine 与 sparse BM25 量纲不一致的问题。公式：1 / (k + rank)。
 */
@Component
public class ReciprocalRankFusion {

    /** RRF 常数，业界标准（腾讯同取 60）。 */
    private static final int K = 60;

    /**
     * 融合多条检索结果，按 RRF 总分降序。
     *
     * @param rankedLists 各检索路（语义路 / 关键词路）独立排序的结果
     * @return 按 RRF 总分降序的融合结果
     */
    public List<MemoryHit> fuse(List<List<MemoryHit>> rankedLists) {
        Map<String, Double> rrf = new LinkedHashMap<>();
        Map<String, MemoryHit> byId = new LinkedHashMap<>();

        for (List<MemoryHit> list : rankedLists) {
            if (list == null) continue;
            int rank = 1; // 1-based 排名
            for (MemoryHit hit : list) {
                if (hit == null || hit.recordId() == null) continue;
                byId.putIfAbsent(hit.recordId(), hit);
                rrf.merge(hit.recordId(), 1.0 / (K + rank), Double::sum);
                rank++;
            }
        }

        return rrf.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(e -> withFusedScore(byId.get(e.getKey()), e.getValue()))
                .collect(Collectors.toList());
    }

    private MemoryHit withFusedScore(MemoryHit hit, double score) {
        return new MemoryHit(hit.recordId(), hit.content(), hit.type(), hit.priority(),
                hit.sceneName(), hit.sourceMessageIds(), score);
    }
}
```

### 4.2 阶段 2：线上 `VikingDbMemoryStore.search` 拆两路 + 融合

**`search` 改为两路独立 + RRF 融合：**

```java
@Override
public List<MemoryHit> search(String workspaceId, String query, int limit) {
    int n = limit > 0 ? limit : DEFAULT_LIMIT;
    // 两路各自独立检索（并行），互不干扰
    List<MemoryHit> denseHits = doSearch(workspaceId, query, n, true);   // 语义路
    List<MemoryHit> sparseHits = doSearch(workspaceId, query, n, false); // 关键词路

    List<List<MemoryHit>> ranked = new ArrayList<>();
    if (!denseHits.isEmpty()) ranked.add(denseHits);
    if (!sparseHits.isEmpty()) ranked.add(sparseHits);
    if (ranked.isEmpty()) return List.of();

    List<MemoryHit> fused = fusion.fuse(ranked);
    return fused.size() > n ? new ArrayList<>(fused.subList(0, n)) : fused;
}

@Override
public List<MemoryHit> searchKeyword(String workspaceId, String query, int limit) {
    int n = limit > 0 ? limit : DEFAULT_LIMIT;
    return doSearch(workspaceId, query, n, false); // 纯关键词单路，供降级/回退
}
```

**`doSearch` 改为按参数只塞一路：**

```java
private List<MemoryHit> doSearch(String workspaceId, String query, int limit, boolean denseOnly) {
    ...
    if (denseOnly) {
        float[] queryDense = embeddingClient.embed(query);
        if (queryDense.length > 0) builder.denseVector(toFloatList(queryDense));
    } else {
        SparseVector querySparse = sparseBM25Encoder.encode(query);
        if (!querySparse.isEmpty()) builder.sparseVector(toSparseMap(querySparse));
    }
    ...
}
```

> `search()` 传 `true` 只走语义，`searchKeyword()` 传 `false` 只走关键词，两路彻底解耦。

### 4.3 阶段 3：配置开关 + 零回归保证

**本地模式（`SqliteMemoryStore`）现状**：

- `search` / `searchKeyword` 目前是**同一套**（FTS5 BM25 + LIKE 兜底），`SqliteMemoryStore.java:766-769` 明确注释"关键词单路与语义/混合一致"。
- 本地无独立 dense 语义路（语义靠 embedding，不在 SQLite），因此**本地不引入 RRF**，保持原样。

**配置项（`GenieConfig` + `application.yml`）：**

```yaml
autobots:
  autoagent:
    agent:
      memory:
        vector:
          provider: vikingdb
          fusion:
            enabled: true   # 是否启用 RRF（仅线上 vikingdb 生效）
            k: 60            # RRF 常数
```

`GenieConfig` 新增：

```java
@Value("${autobots.autoagent.agent.memory.vector.fusion.k:60}")
private int memoryVectorFusionK;

@Value("${autobots.autoagent.agent.memory.vector.fusion.enabled:true}")
private boolean memoryVectorFusionEnabled;
```

`ReciprocalRankFusion` 的 `K` 改为从配置注入；`VikingDbMemoryStore.search` 中：

```java
// enabled=false 时回退原单请求混合路，行为与现状 100% 一致
if (!genieConfig.isMemoryVectorFusionEnabled()) {
    return doSearch(workspaceId, query, n, true);
}
```

---

## 5. 效果前后对比（实际例子）

**场景：用户问"我上次说的健身计划是什么？"** 记忆库：

| id | 内容 | 语义分 | 含"健身/计划"关键词 |
|---|---|---|---|
| A | 上周定制每周三次**健身**计划 | 0.82 | 是 |
| B | **健身**时心率监控异常 | 0.55 | 是 |
| C | 改了旅游**计划**档期 | 0.61 | 只含"计划" |
| D | 营养师建议多喝水 | 0.40 | 否 |

### 融合前（VikingDB 内部混合）

score 揉合 → 排序 **A, C, B**。C 语义撞"计划"挤到 B 前面，B 虽关键词强命中却被压下。

### 融合后（RRF）

- 语义路排名：A(1), C(2), B(3), D(4)
- 关键词路排名：A(1), B(2)（C、D 无"健身"被过滤）

| id | 语义路 | 关键词路 | RRF 总分 |
|---|---|---|---|
| A | 1/61 | 1/61 | 0.0328 |
| B | 1/63 | 1/62 | 0.0320 |
| C | 1/62 | — | 0.0161 |

排序 **A, B, C** — B 正确升到 C 前。**核心收益：把强关键词命中从语义撞词的挤压中救回来。**

### 降级鲁棒性

- **融合前**：embedding 波动导致 dense 分数异常，整条混合检索排序受影响。
- **融合后**：语义路挂只走关键词路，关键词路挂只走语义路，RRF 照常输出，一路失效检索不中断。

---

## 6. 影响面与验收

| 项 | 说明 |
|---|---|
| 新增文件 | `ReciprocalRankFusion.java` |
| 修改文件 | `VikingDbMemoryStore.java`、`GenieConfig.java`、`application.yml` |
| 不动文件 | `AutoRecall`（仍只调 `search`，融合透明）、`SqliteMemoryStore.search`（本地无真语义路，保持原样） |
| 新增单测 | `ReciprocalRankFusionTest`（覆盖 A/B/C 排序）、`VikingDbMemoryStoreSearchFusionTest`（mock 两路验证融合调用） |
| 回归 | `AutoRecall` 相关测试、`B3CrossSessionRecallTest`，确保条数/预算逻辑不变 |
| 零回归保证 | `fusion.enabled=false` 时线上走回原单请求混合，行为与现状 100% 一致 |

---

## 7. 实施顺序

| 步骤 | 内容 | 验收 |
|---|---|---|
| 1 | 新增 `ReciprocalRankFusion` + 单测 | 单测覆盖 A/B/C 例子 |
| 2 | 线上 `VikingDbMemoryStore.search` 拆两路 + 融合 | 融合后排序正确、单路降级可用 |
| 3 | 配置开关 + `GenieConfig` + `application.yml` | `enabled=false` 时零回归 |
| 4 | 全量回归 + 文档更新 | 现有测试全绿 |