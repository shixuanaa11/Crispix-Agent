# Crispix Agent 记忆系统方案总结

> **文档性质**：当前实现快照（2026-07-24）  
> **详细实施规格**：见 [memory-architecture-implementation-v5.md](./memory-architecture-implementation-v5.md)  
> **DDL**：`sql/20260724_verify_memory_tables.sql` / `sql/create_table.sql`

---

## 1. 设计目标

Crispix 记忆系统解决两类问题：

1. **跨轮持久化**：用户说过的规格、品牌色、项目背景，10 轮后仍能注入 LLM，而不是只靠 message history 硬堆。
2. **上下文预算**：在有限 token 内，把「稳定、可复用」的信息放在 system，把「每轮变化」的信息放在 user，配合 L4 滑动窗口压缩。

核心原则：**结构化记忆（L1–L3）与消息历史（L4）正交并行**，不是二选一。

---

## 2. 分层架构

```mermaid
flowchart TB
  subgraph L3["L3 · 用户画像"]
    UP["user_persona 表 · user 级"]
  end

  subgraph L2["L2 · 主题场景"]
    SC["scene 表 · 索引"]
    MD["沙箱 _system/scenes/*.md · 正文"]
  end

  subgraph L1["L1 · 事实卡"]
    FC["fact_card 表 · conversation 级"]
  end

  subgraph AUX["注入辅助"]
    TS["conversation_task_state"]
    TO["conversation_tool_summary"]
  end

  subgraph L4["L4 · 消息历史"]
    CM["conversation_context_memory + Redis"]
  end

  L3 --> SYS["System Prompt"]
  L2 --> SYS
  AUX --> SYS
  FILES["FileManifestRenderer → files"] --> SYS
  L1 --> USER["User Message（next_step）"]
  TO --> USER
  L4 --> HIST["Message History + summary 块"]
```

| 层 | 存储 | 作用域 | 写入 | 注入块 | 注入位置 |
|----|------|--------|------|--------|----------|
| **L3** | `user_persona` | user | PersonaGenerator | `<user_persona>` | system |
| **L2** | `scene` + 沙箱 MD | conversation | SceneExtractor | `<scene>` | system |
| **L1** | `fact_card` | conversation | FactExtractor | `<recalled_memory>` | user |
| **任务状态** | `conversation_task_state` | conversation | Canvas 渲染 | `<task_state>` | system |
| **工具摘要** | `conversation_tool_summary` | conversation | ToolSummaryService | `<session_context>` | user |
| **文件清单** | 现有文件服务 | session | 上传/工具回调 | `<files>` | system |
| **L4** | `conversation_context_memory` | conversation | appendTurn | recentTurns + summary | message history |

**L2 渐进披露**：Prompt 里只有 path + summary（≤80 字）；完整场景正文在沙箱 `_system/scenes/xxx.md`，模型按需 `read_file`。

---

## 3. 双路径正交

| 路径 | 管什么 | 配置开关 | 读时机 | 写时机 |
|------|--------|----------|--------|--------|
| **v5 结构化记忆** | L1/L2/L3 + task_state + tool_summary | `agent.memory.enabled` | 每轮 `think()` | `finishTurn()` |
| **v4 滑动窗口** | user/assistant 消息对 + 压缩摘要 | `context_memory.enabled` | 回合开始 hydrate | `appendTurn()` |

**推荐生产配置**：两者均为 `true`，Handler 收尾时 `finishTurn` 与 `appendTurn` **并行**执行。

```
读：Handler 开始 → history().hydrate() → recentTurns 进 Memory.messages
     每轮 think()  → prompt().build()   → 五块注入 system/user

写：Handler 结束 → writer().finishTurn() → L1/L2/L3 抽取
                 → history().appendTurn() → 滑动窗口 + 压缩
```

---

## 4. 统一门面：MemoryPipeline

Agent / Handler **不得**直接依赖 L1/L2/L3 服务，统一经 `MemoryPipeline`（per-session）：

| 方法 | 职责 |
|------|------|
| `prompt()` | 每轮 think：组装 L1–L3 注入块 |
| `history()` | 回合开始 hydrate L4；提供 summary 块 |
| `writer()` | 工具 capture、回合 `finishTurn`、offload |
| `flush()` / `close()` | 刷沙箱派生文件、清理抽取计数器 |

**包结构**（`agent/memory/`）：

```
pipeline/          MemoryPipeline、LayerExtractionPipeline
injection/         ContextInjector、MemoryPromptPlaceholders
layer/l1|l2|l3/    FactExtractor、SceneExtractor、PersonaGenerator
history/           L4 滑动窗口、压缩、Redis/MySQL
write/             MemoryWriter、ArtifactCapture
llm/               MemoryLlmClient、各层 Prompt + Executor
infra/             sandbox backend、canvas、offload
```

---

## 5. 读路径：Prompt 注入

### 5.1 组装流程（React）

```mermaid
flowchart LR
  A[yml 模板 snapshot] --> B[prompt.build]
  B --> C[MemoryPromptPlaceholders]
  C --> D[+ Skills]
  D --> E[+ L4 summary]
  E --> F[System → LLM]
  C --> G[next_step → User]
```

1. **构造时**：替换 `{{date}}` `{{query}}` `{{basePrompt}}`，存 snapshot。  
2. **每轮 think()**：`ContextInjectorImpl.build()` → `InjectionResult` 五字段。  
3. **占位符替换**：`MemoryPromptPlaceholders.applySystemPlaceholders` / `applyNextStepPlaceholders`。  
4. **可选追加**：Skills 块、L4 `appendHistorySummaryBlock()`。

### 5.2 五块契约

| 占位符 | 数据来源 | 位置 | 上限/规则 |
|--------|----------|------|-----------|
| `{{user_persona}}` | `user_persona` 表 | system | 2000 字符截断 |
| `{{scene}}` | `scene` 表 | system | 最多 10 条，summary ≤80 字 |
| `{{task_state}}` | `conversation_task_state` | system | Mermaid 进度 |
| `{{files}}` | `FileManifestRenderer` | system | 上传 + 产出 manifest |
| `{{recalled_memory}}` | `fact_card` | user | ≤10 条，pinned 优先，**不含 preference** |
| `{{session_context}}` | date + `conversation_tool_summary` | user | 工具摘要 ≤30 条 |

**接入 Agent**：`ReactImplAgent`、`ExecutorAgent` 已统一；`PlanningAgent` **未接入**记忆管线。

### 5.3 注入示例（结构）

**System**（静态规则 + 环境变量）：

```markdown
# 角色 / 规则 / 示例 …
<date>2026年7月24日 星期四</date>
<files>…</files>
<user_persona>…</user_persona>
<scene>…</scene>
<task_state>…</task_state>
```

**User**（next_step prepend）：

```markdown
<recalled_memory>…</recalled_memory>
<session_context>…</session_context>
继续完成用户的任务：<task>{{query}}</task>
```

yml 原文：`_extracted_yml/yml_react_system_prompt.md`、`yml_react_next_step_prompt.md`。

---

## 6. 写路径：L1 → L2 → L3 抽取

触发点：`MemoryWriter.finishTurn()` → `LayerExtractionPipeline.endTurn()`。

### 6.1 触发节奏

| 层级 | 配置 | 默认 | 条件 |
|------|------|------|------|
| L1 | `pipeline.l1_interval` | 3 | 每 N 轮 **或** 空闲 `l1_idle_timeout_ms`（60s） |
| L2 | `pipeline.l2_interval` | 5 | 每 M 次 L1 成功后 |
| L3 | `pipeline.l3_interval` | 20 | 每 K 条**新入库** fact 累计 |

`pipeline.llm.enabled=false`：L1 仍走**规则通道**，**跳过 L2/L3**。

### 6.2 各层职责

**L1 事实抽取**（`FactExtractionPrompts`）

- 类型：spec / brand / constraint / product / competitor / asset  
- **禁止** preference（归 L3）  
- 原则：宁缺毋滥、精确原文、已有 fact 去重增量  
- 输出 → `fact_card` 表  

**L2 场景整合**（`SceneExtractionPrompts`）

- action：create / update / merge / skip  
- **双写**：MySQL 索引 + 沙箱 MD 正文  
- summary ≤80 字；contentMarkdown 7 段模板  
- 场景软上限 30，红色预警禁止 create  

**L3 用户画像**（`PersonaGenerationPrompts`）

- 输入：全量 fact JSON + **本 conversation 的 scene 索引** + 对话 buffer  
- 语言自适应（`PersonaLanguageSupport`）  
- Scene Navigation 由 Java 后处理追加（非 LLM 生成）  
- 画像 **user 级**；与 conversation 级 `<scene>` 并行  

### 6.3 记忆专用 LLM

`MemoryLlmClient`：按 `MemoryLlmTask`（L1/L2/L3）选模型，**固定非流式**，temperature 0.01。

```yaml
agent.memory.pipeline.llm:
  enabled: true
  default_model: "doubao-seed-2-0-mini-260428"  # 空则 → summary.model_name → react model
  l1_model / l2_model / l3_model: ""            # 可独立覆盖
  temperature: 0.01
  timeout_seconds: 60
```

---

## 7. MySQL 表结构

| 表 | 说明 |
|----|------|
| `user_persona` | L3，user_id PK，含 `persona_text` |
| `fact_card` | L1，conversation_id 索引 |
| `scene` | L2 索引，**无 content 列** |
| `conversation_task_state` | 任务进度，conversation_id PK |
| `conversation_tool_summary` | 工具摘要，uk(conv, node_id) |

**初始化**：

```bash
# 新库全量
mysql -u user -p db < sql/create_table.sql

# 已有库幂等补齐
mysql -u user -p db < sql/20260724_verify_memory_tables.sql
```

---

## 8. 配置速查

```yaml
autobots:
  context_memory:
    enabled: true              # L4 滑动窗口
    max_recent_turns: 10
    ratio_full_threshold: 0.80
    ratio_partial_threshold: 0.90

  agent:
    memory:
      enabled: true            # L1–L3 总开关
      injection:
        fact_card_max_count: 10
        tool_summary_max_count: 30
      pipeline:
        enabled: true
        l1_interval: 3
        l2_interval: 5
        l3_interval: 20
        llm:
          enabled: true
          default_model: "doubao-seed-2-0-mini-260428"
```

| 组合 | 行为 |
|------|------|
| memory=T, context_memory=T | **推荐**：结构化记忆 + 消息历史 |
| memory=T, context_memory=F | 仅有 L1–L3 注入，无 recentTurns |
| memory=F, context_memory=T | 仅 v4 滑动窗口 |
| pipeline.llm.enabled=F | L1 规则通道，无 L2/L3 |

---

## 9. 一轮对话时序（React）

```mermaid
sequenceDiagram
  participant H as ReactHandler
  participant MP as MemoryPipeline
  participant A as ReactImplAgent
  participant LLM as LLM
  participant DB as MySQL

  H->>MP: open(conversationId)
  H->>MP: history().hydrate()
  Note over MP: recentTurns → Memory.messages

  loop 每步 think
    A->>MP: prompt().build()
    MP->>DB: user_persona / scene / fact_card / task_state / tool_summary
    MP-->>A: InjectionResult
    A->>LLM: system + messages + tools
  end

  H->>MP: writer().finishTurn()
  Note over MP: LayerExtractionPipeline → L1/L2/L3
  H->>MP: history().appendTurn()
  Note over MP: 滑动窗口 + 压缩 → MySQL/Redis
  H->>MP: close()
```

---

## 10. 用户体验与边界

### 10.1 预期效果

| 阶段 | 体验 |
|------|------|
| 冷启动（前 2–3 轮） | `<recalled_memory>` / `<user_persona>` 可能为空；L1 默认每 3 轮才 LLM 抽取 |
| 单项目 10+ 轮 | fact、scene 索引、画像逐步充实；模型可 read_file 读场景全文 |
| 跨 session | L3 画像 user 级持久；L1/L2 按 conversation 隔离 |

### 10.2 已知边界

| 项 | 说明 |
|----|------|
| Planner 无记忆 | 规划阶段看不到画像/事实/scene |
| L3 Scene Navigation | user 级，可能短暂显示上一项目的 scene 索引 |
| Canvas/offload | 仍部分走沙箱 HTTP（Phase 2 优化） |
| 无向量检索 | L1 全量注入 top-N，不做语义召回 |
| 无 memory_search 工具 | 已删除，以后可回归 |

### 10.3 后续方向

- Phase 2：沙箱文件存储解耦（canvas/events/offload）  
- Planner 接入 pinned fact（产品决策）  
- MySQL FULLTEXT / 检索工具 / 向量检索（见 v5 文档 §10）  

---

## 11. 关键代码索引

| 模块 | 路径 |
|------|------|
| 注入编排 | `agent/memory/injection/impl/ContextInjectorImpl.java` |
| 占位符 | `agent/memory/injection/MemoryPromptPlaceholders.java` |
| React 组装 | `agent/agent/ReactImplAgent.java` → `think()` |
| 抽取 Pipeline | `agent/memory/pipeline/extraction/impl/LayerExtractionPipelineImpl.java` |
| L1/L2/L3 Prompt | `agent/memory/llm/prompt/FactExtractionPrompts.java` 等 |
| 记忆 LLM | `agent/memory/llm/MemoryLlmClient.java` |
| Handler 收尾 | `service/impl/ReactHandlerImpl.java` |
| 配置 | `GenieConfig.java` + `application.yml` |

---

## 12. 相关文档

| 文档 | 用途 |
|------|------|
| [memory-architecture-implementation-v5.md](./memory-architecture-implementation-v5.md) | 完整实施方案、Prompt 治理、对比评估 |
| [memory-architecture-diagrams.md](./memory-architecture-diagrams.md) | 16 张架构/时序图 |
| [memory-v2-migration.sql](./memory-v2-migration.sql) | 早期 L1/L3 迁移参考 |
| `_extracted_yml/yml_react_*.md` | 线上 Prompt 模板快照 |
