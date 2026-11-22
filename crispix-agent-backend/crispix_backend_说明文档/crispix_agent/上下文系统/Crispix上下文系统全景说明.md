# Crispix 上下文系统全景说明

> 版本：v2.2 / 2026-07-23
> 面向：开发者 + 产品设计，用于理清「上下文记忆」「上下文窗口 UI」「系统运行时预算」「v5 结构化记忆」四者的边界与分工。

---

## 零、核心设计原则（v2 新增）

### 不要把 Runtime Budget 和 User Budget 混在一起

| 概念 | 英文名 | 给谁看 | 分母 | 用途 |
|------|--------|--------|------|------|
| **用户窗口** | `modelWindow` | 前端主圆环 | 模型标称上限（128K / 1M） | 产品指标，对齐 Cursor / Claude Code 用户认知 |
| **系统预算** | `runtimeBudget` | 详情页 / 后端调度 | 安全可用输入预算（可配置） | 压缩触发、Memory 注入策略、Scheduler |

用户看到：

```text
382K / 1M   38.2%
```

系统内部使用：

```text
382K / 650K   58.8%  → 触发 Level 1 压缩
```

**这是两个不同的 Metric，不是两个 Ratio 的变体。**

### 当前代码的问题（v1 遗留）

v1 把 `effectiveMaxTokens = maxInputTokens × 0.65` 同时用于：
- UI 圆环分母（错误）
- 压缩策略分母（正确）

导致 128K 模型 UI 显示 `82K / 83K = 100%`，用户会问「不是说 128K 吗？」

**v2 改法：**

```ts
// UI 层
contextUsagePercent = promptTokens / modelWindow

// Runtime 层（隐藏在详情）
runtimeUsagePercent = promptTokens / runtimeBudget
```

字段改名对照：

| v1 字段 | v2 字段 | 含义 |
|---------|---------|------|
| `maxInputTokens` | `modelWindow` | 模型标称窗口，UI 分母 |
| `effectiveMaxTokens` | `runtimeBudget` | 系统安全预算，调度分母 |
| `usagePercent` | `contextUsagePercent` | 用户可见占用% |
| `ratio` | `runtimeUsage` | 系统调度占用比（可 > 1.0） |

> 兼容期：`maxInputTokens` / `effectiveMaxTokens` 可保留别名，但语义必须分离。

---

## 一、四个核心概念：不要混淆

系统里存在**四套机制**，名字相近但职责完全不同。

| | 上下文记忆（v4） | v5 结构化记忆 | 上下文窗口（UI） | 系统运行时预算 |
|---|---|---|---|---|
| **英文类名** | `ContextMemory` | `MemoryPipeline` | `ContextBreakdown` | `RuntimeBudget`（内嵌于 Breakdown） |
| **解决的问题** | 跨 session **消息对**怎么持久化 | **系统提示词**结构化块怎么注入 | 用户看到用了多少窗口 | 何时压缩、注入多少 |
| **类比** | 对话录音 + 摘要笔记本 | 用户档案 + 事实卡片柜 | 仪表盘 | 引擎 ECU |
| **表/存储** | `conversation_context_memory` + Redis | `fact_card` / `scene` / `user_persona` + events | `conversation_context_metric` + `message_session.context_breakdown_json` | 不单独存表 |
| **配置开关** | `context_memory.enabled` | `agent.memory.enabled` | — | — |
| **注入位置** | `Memory.messages`（消息对） | System Prompt 占位符 | — | — |
| **计数方式** | 估算（够用） | 估算 + DB 查询 | **真实 tokenizer** | 同 UI |
| **分母** | 无（不参与 UI） | 无（不参与 UI） | `modelWindow` | `runtimeBudget` |

> **v2.1 重要澄清**：v4 与 v5 **并行共存**，不是升级替代关系。
> - 架构方案：[memory-architecture-implementation-v5.md §1.5](./memory-architecture-implementation-v5.md#15-双路径正交架构v43-vs-v5)
> - **详细流程图/架构图**：[memory-architecture-diagrams.md](./memory-architecture-diagrams.md)（16 张）

---

## 二、上下文记忆（Context Memory）

> 职责不变：跨 session 持久化 + 压缩策略输入。**不参与 UI 分母计算。**

### 2.1 数据结构（`ContextMemory` → `memory_json`）

```
ContextMemory
├── conversationId / version / totalTurns / compressionCount
├── peakUsagePercent / peakTotalTokens   ← v2 改为基于 modelWindow 的峰值，不再基于 runtimeBudget
├── tokenStats（估算，仅供压缩决策）
│   ├── summaryTokens / preferencesTokens / recentTurnsTokens
│   └── estimatedSystemTokens / estimatedToolsTokens
├── summary / userPreferences / firstTurnPreamble
├── recentTurns[]（滑动窗口，默认 10 轮）
│   └── Turn: userMessage / assistantFull / userUploadedImages / ...
└── artifacts[]
```

### 2.2 生命周期

```
每轮 Agent 执行完毕
  ↓ [异步] appendTurn()
  ↓ 追加 Turn → 溢出时 LLM 压缩 → saveMemory
```

### 2.3 如何驱动 Agent

```
每轮 think() 前
  ↓ injectContextMemory()
  ↓ 根据 runtimeUsage（非 contextUsagePercent）选策略：
      runtimeUsage < 0.80 → 全量注入
      0.80 ~ 0.90       → 部分注入（最近 6 轮）
      ≥ 0.90            → 触发压缩 + 保留尾部 4 轮
```

**关键：压缩决策用 `runtimeBudget`，不用 `modelWindow`。**

### 2.4 与 v5 MemoryPipeline 的关系（v2.2 更新）

L4 滑动窗口已纳入 `agent/memory/history/`，与 v5 经 **同一** `MemoryPipeline` 门面暴露：

```mermaid
flowchart LR
  subgraph MP["MemoryPipeline"]
    HH["history().hydrate()"]
    HTW["writer().finishTurn()"]
    PR["prompt().build()"]
  end

  subgraph L4["L4 history/"]
    DB1["conversation_context_memory"]
    M1["Memory.messages"]
  end

  subgraph L5["L1–L3 injection/ + layer/"]
    DB2["fact_card / scene / user_persona"]
    SP["System Prompt 占位符"]
  end

  HH --> DB1 --> M1
  HTW --> DB1
  PR --> DB2 --> SP

  classDef l4 fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef l5 fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  class HH,HTW,DB1,M1 l4;
  class PR,DB2,SP l5;
```

| 操作 | L4（history） | L5（prompt + layer） |
|------|---------------|----------------------|
| 历史 user/assistant 消息 | ✅ `recentTurns` → hydrate | ❌ |
| 会话 summary 压缩 | ✅ `ContextMemory.summary` | ❌ |
| 用户画像 L3 | ❌ | ✅ `user_persona` → `{{user_persona}}` |
| 事实卡 L1 | ❌ | ✅ `fact_card` → `{{recalled_memory}}` |
| 场景 L2 | ❌ | ✅ `scene` → `{{scene}}` |
| Canvas / task_state | ❌ | ✅ events → `{{task_state}}` |

L4 summary 块（`summaryBlock()`）由 Pipeline 会话态持有，各 Agent 在 `think()` 中统一调用 `appendHistorySummaryBlock()`。

---

## 三、上下文窗口（Context Window UI）

### 3.1 它是什么

**产品指标**，回答用户的问题：「我这轮对话用了模型窗口的百分之几？」

### 3.2 数据结构（`ContextBreakdown` v2）

```
ContextBreakdown
│
│  ── 用户层（主 UI）──
├── modelWindow           模型标称窗口（128000 / 1000000）
├── promptTokens          最终 Prompt 真实 token（tokenizer 实测）
├── contextUsagePercent   promptTokens / modelWindow × 100
├── peakContextUsagePercent  会话峰值（圆环主体，单调增长）
├── components[]          六分量明细（基于 promptTokens 为分母）
│   ├── systemBase / tools / files / skill / memory / history
│
│  ── 系统层（详情页折叠）──
├── runtimeBudget         安全输入预算（默认 = modelWindow × budgetRatio，可 per-model 配置）
├── runtimeUsage          promptTokens / runtimeBudget（可 > 1.0）
├── runtimeUsagePercent   runtimeUsage × 100
├── compressionLevel      null / "level1" / "level2" / "forced"
└── contextWarning        null / "partial" / "compressed"（兼容旧字段）
```

### 3.3 计数规则：必须真实，禁止估算

```
Context Build
  ↓  Assemble Prompt（system + tools schema + history messages）
  ↓  Tokenizer（与 API 发送同一套 counter）
  ↓  Context Metric（六分量拆分 + 双 Metric 计算）
  ↓  UI（SSE context_usage）
  ↓  LLM API
```

**禁止在 UI 层使用：**
- `tokenStats.recentTurnsTokens`（memory 估算）
- `tokenStats.summaryTokens`（memory 估算）
- 任何中间态加总

**允许估算的唯一场景：** Memory 压缩决策（用户看不到）。

### 3.4 六分量的计算方式

当前 `ContextWindowMeter.measure()` 已在 think() 完成后、LLM 调用前计量，方向正确：

```
promptTokens = countText(完整systemPrompt) + toolSchemaTokens + countMessages(history)

systemBase = countText(完整systemPrompt) - files - skill - memory
```

v2 需补充：**确认计量对象 = 即将发给 API 的最终 payload**（含 tool schema 参数），而非 memory 中间态。

### 3.5 UI 展示设计（对齐 Cursor / Claude Code）

**主圆环：**

```text
Context Window
382K / 1M
38.2%
```

**展开明细：**

```text
System Prompt      12K   3.1%
Tools              45K  11.8%
Skills             18K   4.7%
Memory             56K  14.7%
History           180K  47.1%
Files              71K  18.6%
─────────────────────────
Total             382K
```

**再展开（系统状态，默认折叠）：**

```text
Runtime Status
Safe Budget        650K
Current            382K
Budget Usage       58.8%
Compression        Inactive
```

到 550K 时 → `Compression: Level 1`
到 620K 时 → `Compression: Level 2`

---

## 四、runtimeBudget 怎么定

### 4.1 不是硬编码 × 0.65

`runtimeBudget` 的含义是「系统愿意使用的最大输入 token」，取决于模型架构：

| 模型类型 | 示例 | runtimeBudget 建议 |
|---------|------|-------------------|
| 输入/输出分离限制 | doubao、qwen、GPT-4 | `= modelWindow`（或 × 0.95 留极小余量） |
| 输入/输出共享窗口 | Claude | `= modelWindow × (1 - outputReserveRatio)` |

### 4.2 配置方式

```yaml
llm:
  settings:
    "doubao-seed-2-0-lite-260428":
      max_input_tokens: 128000      # → modelWindow
      runtime_budget_ratio: 1.0       # → runtimeBudget = 128000
    "claude-sonnet-4":
      max_input_tokens: 1000000       # → modelWindow
      runtime_budget_ratio: 0.65      # → runtimeBudget = 650000（共享窗口需预留输出）
```

未配置 `runtime_budget_ratio` 时默认 `1.0`（分离窗口模型直接用满）。

### 4.3 压缩阈值（基于 runtimeBudget，不是 modelWindow）

```yaml
context_memory:
  ratio_full_threshold: 0.80      # runtimeUsage ≥ 80% → 部分注入
  ratio_partial_threshold: 0.90   # runtimeUsage ≥ 90% → 强制压缩
```

---

## 五、数据流全景（v2）

```
┌─────────────────────────────────────────────────────────────────┐
│  请求入口 → MultiAgent → Agent.think()                          │
└─────────────────────────────────────────────────────────────────┘
                              │
              ┌───────────────┼───────────────┐
              │                               │
     injectContextMemory()            重建 system prompt
     （用 runtimeUsage 决策）          注入 files/skill/memory
              │                               │
              └───────────────┬───────────────┘
                              ▼
                    reportContextWindow()
                              │
                    ContextWindowMeter.measure()
                    ├─ tokenizer 数最终 prompt
                    ├─ contextUsagePercent = prompt / modelWindow
                    ├─ runtimeUsage = prompt / runtimeBudget
                    └─ 六分量拆分
                              │
              ┌───────────────┼───────────────┐
              │                               │
         SSE context_usage              写库（见 §六）
         （每 step 实时）                （节流 + 轮次快照）
              │
         前端圆环 382K/1M
         详情 Runtime Status


每轮结束（异步）
  └→ appendTurn() → conversation_context_memory
       └─ 更新 peakContextUsagePercent（基于 modelWindow）
```

---

## 六、持久化与历史展示（v2 修正）

### 6.1 两张表的职责分离

| 表 | 职责 | 写入时机 | 前端用途 |
|----|------|---------|---------|
| `conversation_context_metric` | **监控时序**（每 step 打点，可节流） | think() 每步 | 增长曲线、运维告警 |
| `message_session.context_breakdown_json` | **轮次快照**（每轮最终值，UPSERT） | 该轮最后一个 think() 或 Handler 末尾 | **历史圆环回显** |

**v1 的错误：** 用监控时序表的最新一条当时序快照来做历史展示 → 节流丢数据、缺 peak 字段、与 SSE 不一致。

**v2 改法：** 历史展示读 `message_session.context_breakdown_json`（按 sessionId 绑定），监控表回归本职。

### 6.2 轮次快照写入时机

```
该轮最后一个 agent 的最后一次 think()
  ↓ measure() 产出 ContextBreakdown
  ↓ UPSERT message_session.context_breakdown_json
     （含 contextUsagePercent + peakContextUsagePercent + components + runtimeStatus）
```

SSE 实时圆环和历史圆环读**同一套 ContextBreakdown 结构**，只是来源不同：
- 实时：SSE 推送
- 历史：`message_session.context_breakdown_json`

### 6.3 废弃方案 C

~~历史展示改用 `conversation_context_memory.tokenStats`~~ — 已废弃。

Memory 的 token 是估算，不能作为 UI 数据源。Context Window 机制必须保留，只是 UI 分母改为 `modelWindow`。

---

## 七、当前代码 vs v2 目标差距

| 项目 | 当前（v1） | v2 目标 | 优先级 |
|------|-----------|---------|--------|
| UI 分母 | `effectiveMaxTokens = max × 0.65` | `modelWindow = maxInputTokens` | P0 |
| 调度分母 | 同上（混用） | `runtimeBudget`（可配置 ratio） | P0 |
| 字段命名 | `usagePercent` / `ratio` | `contextUsagePercent` / `runtimeUsage` | P1 |
| 历史数据源 | `conversation_context_metric` 最新一条 | `message_session.context_breakdown_json` | P0 |
| 轮次快照 | 无 | Handler 末尾 UPSERT | P0 |
| peak 峰值 | 基于 runtimeBudget 的 usagePercent | 基于 modelWindow 的 contextUsagePercent | P1 |
| Memory 压缩决策 | 基于 × 0.65 | 基于 runtimeBudget | P1 |
| 压缩状态展示 | `contextWarning` 字符串 | `compressionLevel` + Runtime Status 区块 | P2 |

---

## 八、字段速查（v2）

| 字段 | 层级 | 含义 | 前端用途 |
|------|------|------|---------|
| `modelWindow` | 用户 | 模型标称窗口（128K/1M） | 圆环分母 |
| `promptTokens` | 用户 | 最终 Prompt 真实 token | 圆环分子 / 明细 Total |
| `contextUsagePercent` | 用户 | promptTokens / modelWindow | 圆环百分比 |
| `peakContextUsagePercent` | 用户 | 会话峰值 contextUsagePercent | 圆环主体（单调增长） |
| `runtimeBudget` | 系统 | 安全输入预算 | Runtime Status 分母 |
| `runtimeUsage` | 系统 | promptTokens / runtimeBudget | 压缩触发 |
| `compressionLevel` | 系统 | null/level1/level2/forced | Runtime Status 展示 |
| `recentTurnsTokens` | Memory 内部 | memory 估算 | **不参与 UI** |
| `historyTokens` | UI 分量 | tokenizer 实测 message history | 明细「对话历史」行 |

---

## 九、前端 ContextUsageBar 改造要点

```jsx
// 主圆环：用户认知
<Progress percent={peakContextUsagePercent ?? contextUsagePercent} />
<Text>{formatK(promptTokens)} / {formatK(modelWindow)}</Text>

// 展开：六分量（现有逻辑保留）
<ComponentList components={components} total={promptTokens} />

// 折叠：Runtime Status（新增）
<RuntimeStatus
  budget={runtimeBudget}
  current={promptTokens}
  usage={runtimeUsagePercent}
  level={compressionLevel}
/>
```

SSE 事件 `context_usage` payload 需同步新增 v2 字段，旧字段保留兼容一个版本。

---

## 十、实施顺序建议

1. **P0 — 分离双 Metric**：`ContextWindowMeter` 同时输出 `contextUsagePercent`（÷ modelWindow）和 `runtimeUsage`（÷ runtimeBudget）；UI 圆环改读前者。
2. **P0 — 轮次快照**：每轮结束 UPSERT `message_session.context_breakdown_json`；`AppDetailServiceImpl` 改读此字段。
3. **P1 — 配置化 runtimeBudget**：`LLMSettings` 增加 `runtimeBudgetRatio`，分离窗口模型默认 1.0。
4. **P1 — 压缩策略对齐**：`injectContextMemory` 阈值改基于 `runtimeUsage`。
5. **P2 — 前端 Runtime Status 折叠面板**。
