# Crispix 上下文架构详解

> 版本：v1 / 2026-05-31  
> 面向：产品、研发、新成员 onboarding  
> 关联文档：[Crispix上下文系统全景说明.md](./Crispix上下文系统全景说明.md)（字段/API/数据流速查）  
> 参考原则：context-engineering-collection 中的 `context-fundamentals`、`context-compression`、`context-degradation`

---

## 目录

1. [整体架构：不是一套，而是四层协作](#一整体架构不是一套而是四层协作)
2. [三条主链路怎么跑](#二三条主链路怎么跑)
3. [配置语义：三个 token 上限](#三配置语义三个-token-上限)
4. [为什么这么设计 & 有什么好处](#四为什么这么设计--有什么好处)
5. [仍存在的问题](#五仍存在的问题)
6. [用户视角：上下文窗口体验如何](#六用户视角上下文窗口体验如何)
7. [与 Context Engineering 原则对照](#七与-context-engineering-原则对照)
8. [建议的下一步](#八建议的下一步)

---

## 一、整体架构：不是一套，而是四层协作

很多人会把「上下文」当成一个数字，但 Crispix 里实际是 **四条链路、三种语义**：

```mermaid
flowchart TB
    subgraph UserFacing["面向用户"]
        UI["上下文窗口 ContextBreakdown<br/>382K / 1M · 六分量明细"]
    end

    subgraph Runtime["面向调度"]
        Meter["ContextWindowMeter<br/>think() 后 tokenizer 实测"]
        Budget["runtimeBudget + 压缩阈值 80%/90%"]
    end

    subgraph Memory["面向跨轮记忆"]
        CM["ConversationContextMemory<br/>recentTurns + summary + artifacts"]
        Inject["injectContextMemory 三档策略"]
    end

    subgraph SingleRun["面向单次 run 内"]
        Compress["ContextCompressionService<br/>message history 滑动压缩"]
        Mask["Observation Masking<br/>折叠冗长 tool 输出"]
    end

    CM --> Inject
    Inject --> Meter
    Meter --> UI
    Budget --> Inject
    Compress --> Meter
    Mask --> Meter
```

### 1.1 四个层级对照表

| 层级 | 核心类/表 | 回答的问题 | 计数方式 |
|------|-----------|------------|----------|
| **上下文窗口（UI）** | `ContextBreakdown` / `message_session.context_breakdown_json` | 我用了模型窗口的百分之几？各占多少？ | **真实 tokenizer**（最终 prompt） |
| **运行时预算** | `runtimeBudget`、`runtimeUsage` | 何时该压缩、注入多少历史？ | 同上 prompt，**另一套分母** |
| **跨 session 记忆** | `ContextMemory` / `conversation_context_memory` | 下次对话怎么「记得」上次？ | **估算**（够用即可） |
| **单次 run 压缩** | `ContextCompressionService` | 这一轮 agent 跑太久怎么不爆窗？ | 基于 `maxInputTokens × 0.75` |

### 1.2 v2 核心产品决策

**用户看到的分母 = `context_window_tokens`（modelWindow）**  
**系统压缩用的分母 = `runtimeBudget`（= modelWindow × runtime_budget_ratio）**

这与 context-fundamentals 中「有效容量往往是标称窗口的 60–70%」并不矛盾——那是给 **调度层** 用的，不应直接展示给用户。

| 概念 | 英文名 | 给谁看 | 分母 |
|------|--------|--------|------|
| 用户窗口 | `modelWindow` | 前端主圆环 | 128K / 1M |
| 系统预算 | `runtimeBudget` | 详情折叠区 / 后端 | 可配置（分离窗口模型默认 = modelWindow） |

用户看到：

```text
382K / 1M   38.2%
```

系统内部：

```text
382K / 128K   runtimeUsage 可能 > 1.0  → 触发 partial / compressed
```

（对 doubao/qwen 等分离窗口模型，`runtime_budget_ratio` 默认为 1.0。）

---

## 二、三条主链路怎么跑

### 2.1 每轮对话开始：`injectContextMemory`

在 `think()` 重建 system prompt **之前**，从 DB/Redis 加载 `ContextMemory`，按 **runtime 占用率**（不是 UI 百分比）选档：

| runtimeUsage | 策略 | 行为 |
|--------------|------|------|
| < 80% | **full** | 全部 `recentTurns` 注入为真实 User/Assistant 消息对 |
| 80% ~ 90% | **partial** | 最近 6 轮 + `contextWarning=partial` |
| ≥ 90% | **forced** | 保留尾部 4 轮 + LLM 压缩；`contextWarning=compressed` |

**注入内容结构：**

- `summary` → 追加到 system prompt 末尾（`<CONVERSATION_MEMORY>` 段）
- `recentTurns` → 重建为 `Memory` 中的消息对（优先 `assistantFull`，最多 8000 字符/轮）
- `userPreferences`、`firstTurnPreamble`、`artifacts` 一并维护

**相关配置（`application.yml` → `context_memory`）：**

```yaml
context_memory:
  enabled: true
  max_recent_turns: 10
  max_assistant_chars: 8000
  ratio_full_threshold: 0.80
  ratio_partial_threshold: 0.90
  compression_keep_tail: 4
  force_compress_async: true
  observation_mask:
    enabled: true
    keep_recent_messages: 6
```

### 2.2 每个 think 步：`reportContextWindow` → `ContextWindowMeter`

在 system prompt（含 files / skill / memory 块）和 message history **全部就位后**计量：

```text
promptTokens = countText(完整 systemPrompt) + toolSchemaTokens + countMessages(history)

contextUsagePercent = promptTokens / modelWindow × 100     ← UI 圆环
runtimeUsage        = promptTokens / runtimeBudget          ← 压缩决策（可 > 1.0）
```

**六分量明细：**

| 分量 | 含义 |
|------|------|
| systemBase | 角色指令 + 工具文本描述（从 systemPrompt 扣除 files/skill/memory 后的余量） |
| tools | 工具 schema JSON 序列化（通常 2–3× 膨胀） |
| files | `<session_files>` 文件清单 |
| skill | 注入的 Skill 定义文本 |
| memory | `<CONVERSATION_MEMORY>` 记忆块 |
| history | 当前 `agent.memory.messages` |

**输出路径：**

1. **SSE** `context_usage`：每 think step 实时推送（前端圆环）
2. **监控表** `conversation_context_metric`：节流 INSERT（变化 < 0.5% 跳过），仅供运维曲线
3. **轮次快照** `message_session.context_breakdown_json`：Handler 末尾 UPSERT，供历史页回显

**为什么计量放在 think() 之后：**

- skill、contextMemoryBlock 都在 think 重建 system prompt 后才完整
- 符合「只对即将发给 API 的最终 payload 计数」，不用 memory 中间态估算做 UI

### 2.3 每轮结束：`appendTurn` + 轮次快照

```text
Agent 执行完毕（ReactHandlerImpl / PlanSolveHandlerImpl）
  ├─ [异步] appendTurn()
  │     ├─ 追加 Turn（userMessage / assistantFull / 图片 / artifacts）
  │     ├─ recentTurns > 10 → LLM 压缩最老一轮进 summary
  │     ├─ 更新 peakUsagePercent（memory 内估算，供圆环单调增长参考）
  │     └─ saveMemory（乐观锁 CAS + Redis L1）
  │
  └─ [同步] saveContextBreakdown(sessionId, JSON)
        └─ message_session.context_breakdown_json（与 SSE 同结构）
```

### 2.4 单次 run 内：ContextCompressionService + Observation Masking

与跨 session 记忆 **并行存在**，解决「一轮里 agent 步数太多」的问题：

```yaml
context:
  compression_enabled: true
  compression_threshold: 0.75   # 相对 maxInputTokens
  keep_recent_rounds: 4
```

- **ContextCompressionService**：单次 run 内 message history 超阈值时滑动窗口压缩
- **Observation Masking**：折叠较早、过长的 tool 输出，保留最近 6 条消息的完整推理链

---

## 三、配置语义：三个 token 上限

| 配置项（YAML） | Java 字段 | 含义 | 用途 |
|----------------|-----------|------|------|
| `max_tokens` | `maxTokens` | 单次 **最大输出** token | API 请求参数 |
| `max_input_tokens` | `maxInputTokens` | 模型 **最大输入** | 调度、降级 fallback |
| `context_window_tokens` | `contextWindowTokens` → `modelWindow` | **用户认知的窗口**（128K / 1M） | UI 圆环分母 |
| `runtime_budget_ratio`（可选） | `runtimeBudgetRatio` | 安全预算系数，默认 1.0 | `runtimeBudget = modelWindow × ratio` |

**示例（doubao-seed-2-0-lite）：**

```json
{
  "max_tokens": 8192,
  "max_input_tokens": 128000,
  "context_window_tokens": 128000,
  "runtime_budget_ratio": 1.0
}
```

**示例（Claude 类共享窗口，若接入）：**

```json
{
  "context_window_tokens": 1000000,
  "runtime_budget_ratio": 0.65
}
```

UI 仍显示 `xxx / 1M`；压缩在约 650K 安全预算处触发，用户无需理解 0.65。

---

## 四、为什么这么设计 & 有什么好处

### 4.1 设计动机（对照业界与 skill）

| 问题/目标 | 设计选择 | 依据 |
|-----------|----------|------|
| 用户看到「128K 却显示 83K 就 100%」 | 双 Metric：UI 用 modelWindow，调度用 runtimeBudget | 产品认知对齐 Cursor / Claude Code |
| 多轮后圆环「不增反减」 | v7：高阈值压缩 + `assistantFull` 线性增长 + peak 单调展示 | tokens-per-task，避免每轮都压历史 |
| 跨 session 失忆 | `ContextMemory` + 三档注入 | 笔记本式持久化，非只靠 message 表 |
| 工具输出撑爆上下文 | observation mask + run 内压缩 | tool output 可达轨迹 80%+ token |
| 摘要质量差 | 单轮溢出时 **anchored** 压缩进 summary，非整表重写 | context-compression skill |
| 关键约束被遗忘 | memory block 挂在 system **尾部** | U 型注意力 / lost-in-middle |
| 历史页与 SSE 数字不一致 | 轮次快照 `context_breakdown_json`，metric 表回归监控 | 职责分离 |

### 4.2 带来的好处

1. **职责分离**  
   Memory 管「记得什么」，Meter 管「占了多少」，Metric 表管「趋势」——避免一套 ratio 既驱动压缩又驱动 UI。

2. **可解释的分层账单**  
   六分量让用户知道是 tools 膨胀还是 history 过长，而不是黑盒百分比。

3. **长会话可维护**  
   跨 session 有 summary + recentTurns；单 session 有 mask；高阈值才压缩，减少「越聊越短、越聊越懵」。

4. **历史与实时可同源**  
   轮次快照与 SSE 使用同一 `ContextBreakdown` 结构。

5. **与模型能力配置解耦**  
   `context_window_tokens` 可独立表达产品宣传口径（1M），而不绑架 `max_input_tokens` 或输出预留逻辑。

---

## 五、仍存在的问题

| 问题 | 影响 | 状态/说明 |
|------|------|-----------|
| 前端可能仍读旧字段 | 圆环仍用 `usagePercent` / `effectiveMaxTokens` | 需 `ContextUsageBar` 切 v2 字段 |
| Runtime Status 未进 UI | 用户不知「窗口 40% 但已 partial」 | 文档 P2：`compressionLevel` 折叠区 |
| Memory 估算 vs Meter 实测 | `peakUsagePercent` 在 memory 与 meter 间略有偏差 | UI 应以 Meter / 快照为准 |
| Plan-Solve 只存 executor 快照 | 历史可能不是该轮全局最大占用 | `PlanSolveHandlerImpl` 仅写 executor |
| run 内压缩阈值未统一 | `compression_threshold` 仍基于 maxInputTokens×0.75 | 与 runtimeBudget 两套口径 |
| Tokenizer ≠ API 计费 | 极端情况 UI 与账单差几个点 | 避免承诺「精确到 token 计费」 |
| DDL 未执行 | 历史回退 metric 表，仍可能不一致 | 执行 `docs/ddl/v2_context_window.sql` |
| Metric 表节流 INSERT | 运维曲线有采样空洞 | 设计如此，勿作产品展示源 |
| 压缩对用户不透明 | 只有 `partial`/`compressed` 字符串 | 需人话说明「较早对话已摘要」 |
| step 级 SSE 导致圆环抖动 | Plan 多步时数字跳动 | 可考虑每轮只推一次稳定值 |

---

## 六、用户视角：上下文窗口体验如何

> 假设用户熟悉 Cursor，知道所选模型是 128K 或 1M。

### 6.1 已经明显变好的

| 体验点 | 说明 |
|--------|------|
| 分母可信 | v2 显示 `45K / 128K`，而非 `45K / 83K = 100%` |
| 圆环单调 | `peakContextUsagePercent` 避免「聊更多了圆环反而变小」 |
| 可展开明细 | 六分量帮助判断该减 tools、文件还是历史 |
| 文件不再每轮重复 | 已移除错误补回 `initialImages` 的逻辑 |

### 6.2 仍可能困惑的点

1. **圆环不高，但回答变「健忘」**  
   调度在 runtime 80%/90% 已 partial/compressed，UI 可能仍显示较低 contextUsagePercent（分母是 1M 时更明显）。用户会问：「窗口才用一半，为什么忘了上一轮？」

2. **对话过程中数字会跳**  
   每个 think step 都推 SSE；Plan 模式多 agent 步进会让圆环抖动。用户更习惯 **每轮用户消息一个稳定值**。

3. **历史页 vs 当时 live 可能不一致**  
   若 DDL 未执行或 Handler 未写入快照，重进项目仍可能读到旧 `conversation_context_metric`。

4. **「上下文记忆」vs「对话历史」**  
   UI 两行明细用户不一定理解：memory 是跨 session 注入块，history 是本轮 messages。

5. **压缩缺少解释**  
   需要类似：「为保持质量，较早 N 轮已摘要，关键决策仍保留在记忆中。」

### 6.3 与 Cursor / Claude Code 对比

| 维度 | Cursor / Claude Code | Crispix（v2 方向） |
|------|----------------------|-------------------|
| 主指标 | used / model window | 已对齐（modelWindow） |
| 分层明细 | 较简或隐藏 | **更强**（六分量） |
| 压缩可见性 | 多数隐藏 | 有 warning，待产品化 |
| 数值稳定性 | 按轮次较平滑 | step 级 SSE，略抖 |
| 运行时预算 | 对用户不可见 | 应对用户隐藏，放折叠区 |

### 6.4 体验总评

| 维度 | 评分（主观） | 说明 |
|------|--------------|------|
| 架构方向 | ★★★★★ | 双 Metric + 记忆/计量分离，符合生产 agent 最佳实践 |
| 数据可信度（v2 后） | ★★★★☆ | tokenizer 实测 + 正确分母；与 API 仍有微小偏差 |
| 可解释性 | ★★★★☆ | 六分量好；压缩策略需文案 |
| 一致性（实时 vs 历史） | ★★★☆☆ | 机制已修，依赖 DDL + 前端落地 |
| 普通用户友好度 | ★★★☆☆ | 需 Runtime 说明 + 轮次级稳定展示 |

**结论：** 从 v1「误导性 100%」到 v2「基本可信、可解释」；要到「放心、不困惑」还需前端 v2 字段、压缩说明、轮次稳定展示、历史快照全链路生效。

---

## 七、与 Context Engineering 原则对照

| Skill 原则 | Crispix 设计体现 |
|------------|------------------|
| 上下文是有限注意力预算，非无限存储 | 三档注入 + observation mask + run 内压缩 |
| 高信号 > 堆砌 | skill 按需注入；summary 而非全量历史 |
| 首尾放置关键信息 | memory block 在 system 尾部 |
| Progressive disclosure | skill 注册中心 + `message_session.skill` |
| 优化 tokens-per-task | v7 高阈值 + 单轮 anchored 压缩进 summary |
| 分离用户指标与调度指标 | **v2 核心**：modelWindow vs runtimeBudget |
| 避免 lost-in-middle | 仍需在 UI 解释「摘要后早期细节不可直接引用」 |
| 压缩应用探针评估质量 | 建议对「文件是否记得」「决策是否保留」做回归 |

---

## 八、建议的下一步

### P0（体验闭环）

- [ ] 执行 DDL：`message_session.context_breakdown_json`
- [ ] 前端 `ContextUsageBar`：圆环用 `peakContextUsagePercent ?? contextUsagePercent`，文案 `promptTokens / modelWindow`
- [ ] 历史接口确认读快照（`AppDetailServiceImpl` 已优先 message_session）

### P1（一致性）

- [ ] 统一 `context.compression_threshold` 与 `runtimeBudget` 口径
- [ ] Plan-Solve：轮次快照取 planning/executor 中 promptTokens 最大者
- [ ] Handler 末尾再推一次「稳定」`context_usage`（减少 step 抖动）

### P2（产品化）

- [ ] Popover 折叠区：Runtime Status（`runtimeBudget`、`runtimeUsagePercent`、`compressionLevel`）
- [ ] 压缩时 SSE/文案：「较早对话已摘要，完整索引仍在项目记忆中」
- [ ] 给用户看的简短说明（非技术文档），放在圆环 hover

---

## 附录 A：核心代码入口

| 模块 | 类 | 职责 |
|------|-----|------|
| 跨 session 记忆 | `ConversationContextMemoryService` → `ConversationContextMemoryServiceImpl` | load / inject / appendTurn / compress |
| 历史注入 | `AgentSessionMemoryService` → `AgentSessionMemoryServiceImpl` | context memory 新路径 + legacy 降级 |
| 窗口计量 | `ContextWindowMeter` → `ContextWindowMeterImpl` | measure / SSE / metric 节流 / 双 Metric |
| Agent 挂钩 | `BaseAgent.reportContextWindow` | think() 后触发，保存 `lastContextBreakdown` |
| 轮次快照 | `ReactHandlerImpl` / `PlanSolveHandlerImpl` | `saveContextBreakdown` |
| 历史回显 | `AppDetailServiceImpl.buildContextBreakdown` | 优先 message_session JSON |
| DTO | `ContextBreakdown` / `ContextMemory` | v2 字段 + 兼容旧字段 |
| 配置 | `application.yml` → `llm.settings` / `context_memory` | 模型窗口与压缩阈值 |

## 附录 B：数据表职责

| 表 | 职责 | 是否用于 UI 展示 |
|----|------|------------------|
| `conversation_context_memory` | 跨 session 记忆 JSON | 否（驱动 agent） |
| `conversation_context_metric` | think step 时序监控 | 否（仅 fallback / 运维） |
| `message_session.context_breakdown_json` | 每轮最终窗口快照 | **是（历史主源）** |

## 附录 C：v2 字段速查（前端对接）

```typescript
// 用户层 — 主圆环
modelWindow: number              // 如 128000
promptTokens: number             // 当前实测
contextUsagePercent: number      // promptTokens / modelWindow × 100
peakContextUsagePercent?: number // 会话峰值，圆环主体

// 系统层 — 折叠区
runtimeBudget: number
runtimeUsage: number             // 可 > 1.0
runtimeUsagePercent: number
compressionLevel?: null | 'level1' | 'level2'

// 明细
components: { name, label, tokens, percent }[]

// 兼容旧版（逐步废弃）
maxInputTokens, effectiveMaxTokens, totalTokens, usagePercent, ratio
```

---

*文档随 v2 实现更新；若实现与本文冲突，以代码与 [Crispix上下文系统全景说明.md](./Crispix上下文系统全景说明.md) 为准。*
