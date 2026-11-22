# TencentDB Agent Memory 深度解析

> 基于四个一手来源交叉验证：**GitHub 仓库**（README + 本地源码 `D:\code\TencentDB-Agent-Memory`）、**官方介绍文章**（developer.cloud.tencent.cn/article/2668918）、**官方技术文章**（article/2673955）、**misaka 内部实现解析**（misaka-9982.com）。
> 本文以**图结构**为主要表达方式，覆盖：项目定位 → 问题与哲学 → 总体架构 → Context Offload → Memory Core → 注入设计 → 存储布局 → 实验数据 → 工程亮点。

| 字段 | 值 |
|---|---|
| 项目 | TencentDB Agent Memory（腾讯云数据库 · Agent 记忆中枢） |
| 仓库 | github.com/TencentCloud/tencentdb-agent-memory（⭐10.5k · MIT） |
| 形态 | OpenClaw 插件（TypeScript）+ Memory Hub 三服务 |
| 依赖 | Node.js ≥ 22.16 · OpenClaw ≥ 2026.3.13 |
| Slogan | **"Agents remember. Humans innovate."** |

---

## 📖 文档导航

> 本文档共 **3685 行 · 18 章 · 约 30 张 Mermaid 架构图**，分为七个篇章。建议按以下顺序阅读：

### 速览路径（15 分钟建立全局认知）
```
第一篇 §1–3（架构全景）→ 第四篇 §6–7（注入与存储）
→ 第七篇 §16（实验数据）→ 第七篇 §18（总体评估）
```

### 深度路径（逐章节精读，2-3 小时）
```
第一篇 → 第二篇 → 第三篇 → 第四篇 → 第五篇 → 第六篇 → 第七篇
```

### 按角色推荐

| 角色 | 必读 | 选读 |
|---|---|---|
| **产品 / 架构师** | 第一篇 §1–3, 第二篇 §4.1–4.4, 第三篇 §5.1–5.4, 第七篇 §16–18 | 第六篇（场景推演） |
| **后端工程师（实现 Context Offload）** | 第二篇 §4 全文, 第五篇 §8–10, 第六篇 §14–15 | 第五篇 §13 |
| **后端工程师（实现 Memory Core）** | 第三篇 §5 全文, 第五篇 §9–12, 第六篇 §14–15 | 第五篇 §13 |
| **QA / 调优** | 第五篇 §10–13, 第七篇 §16–17, 附录 C | 第六篇 |

### 快速索引

| 章节 | 标题 | 位置 | 核心交付 |
|---|---|---|---|
| **第一篇** | 架构与机制 | | |
| §1 | 项目全景：它到底是什么 | [→跳转](#1-项目全景它到底是什么) | 四大资产、定位、部署形态 |
| §2 | 解决什么问题 · 设计哲学 | [→跳转](#2-解决什么问题--设计哲学) | 三大痛点、三句金句、五条工程目标 |
| §3 | 总体架构：双链路 + 注入 | [→跳转](#3-总体架构双链路--注入侧汇入) | 系统全貌 mermaid、双链路分工、Hook 时序 |
| **第二篇** | Context Offload 详解 | | |
| §4.1 | 三级压缩策略 | [→跳转](#41-三级压缩策略) | Mild/Aggressive/Emergency 分级触发 |
| §4.2 | L1 三形态 (refs/jsonl/mmd) | [→跳转](#42-l1-三形态信息从重到轻) | 信息载体递减模型 |
| §4.3 | L1.5 TaskBoundary | [→跳转](#43-l15-taskboundary任务边界判定门神) | 任务判定四维度 |
| §4.4 | L2 CanvasBuilder | [→跳转](#44-l2-canvasbuilder-mermaid-无限画布) | Mermaid 生成、node_id 回填 |
| §4.5 | L3 Compressor 完整算法 | [→跳转](#45-l3-compressor消息级压缩) | compressByScoreCascade + aggressive + emergency 源码还原 |
| §4.6 | 四层找回路径 | [→跳转](#46-四层找回路径) | metadata→mmd→jsonl→refs |
| **第三篇** | Memory Core 详解 | | |
| §5.1 | L0→L3 蒸馏金字塔 | [→跳转](#51-l0l3-蒸馏金字塔) | 分层触发策略 |
| §5.2 | L1 三类记忆详解 | [→跳转](#52-l1-三类记忆详解) | persona/episodic/instruction + 去重 |
| §5.3 | L2 场景提取 | [→跳转](#53-l2-场景提取沙箱化-llm-agent) | 沙箱化 Agent + 15 场景上限 |
| §5.4 | L3 画像生成 | [→跳转](#54-l3-画像生成) | 五级触发 + PERSONA_UPDATE_REQUEST 链路 |
| §5.5 | 混合检索 (BM25+Vector+RRF) | [→跳转](#55-混合检索bm25--vector--rrf) | 三种策略自动降级 |
| §5.6 | Pipeline 调度器 | [→跳转](#56-pipeline-调度器) | warm-up 状态机 + L2 downward-only timer |
| **第四篇** | 注入与存储 | | |
| §6 | 注入设计 | [→跳转](#6-注入设计三段式上下文窗口) | stable/focus/dynamic 三段式窗口 |
| §7 | 存储布局 | [→跳转](#7-存储布局异构存储--全链路可溯源) | 磁盘布局、双写、降级路径 |
| **第五篇** | 实现级展开 | | |
| §8 | Context Offload 实现细节 | [→跳转](#a-context-offload-实现细节) | 数据结构 + L1/L1.5/L2 Prompt 全文 |
| §9 | Memory Core 实现细节 | [→跳转](#b-memory-core-实现细节) | L1 提取/去重 Prompt + auto-recall 检索 |
| §10 | CleanContextRunner | [→跳转](#h-cleancontextrunner隔离的-llm-执行环境) | 五层隔离策略 |
| §11 | Pipeline 错误恢复 + Session GC | [→跳转](#i4-错误恢复全景) | L1 30s×5 重试 + GC 驱逐 |
| §12 | Checkpoint + Embedding + 其他 | [→跳转](#j-checkpoint-split-state-完整实现) | Split-State + batch(256) + 重试 |
| §13 | MMD 注入保护 / Reclaimer / Opik | [→跳转](#l-mmd-注入保护规则) | tool pair 不拆散 + 五步清理 |
| **第六篇** | 场景推演 | | |
| §14 | 完整两天对话推演 | [→跳转](#c-完整对话实例推演) | Day1 看板→Day2 用户管理，每步输入输出 |
| §15 | 任务中断 → "继续执行" | [→跳转](#e-关键场景推演任务中断--继续执行) | MMD 断点续接完整链路 |
| **第七篇** | 落地评估 | | |
| §16 | Benchmark 验证 | [→跳转](#8-实验数据benchmark-验证) | 五大 Benchmark + 消融实验 |
| §17 | 覆盖度评估 | [→跳转](#f-文档覆盖度评估) | 已覆盖/半覆盖/遗漏三张表 |
| §18 | 总体评估与路线图 | [→跳转](#g-总体评估按本文档能走到多远) | 分场景评估 + Phase 1-3 路线图 |
| **附录** | | | |
| 附录 A | 关键文件索引 | [→跳转](#附录-a关键文件索引crispix-对齐参考) | 9 个源文件→Crispix 对应 |
| 附录 B | 配置参数速查 | [→跳转](#d-关键配置参数速查) | 23 个核心参数及默认值 |
| 附录 C | 实现检查清单 | [→跳转](#o-补充实现检查清单) | 10 项 P0/P1 必做清单 |

---



## 1. 项目全景：它到底是什么

### 1.1 一句话定位

> 一个**团队级 AI Agent 记忆中枢（Memory Hub）**：把对话、文档、代码转化为四种可复用的**记忆资产**，支持跨 Agent、跨框架的治理、共享与装备。

**核心逻辑链**：

```mermaid
flowchart LR
  A["已有信息<br/>对话/文档/代码"] --> B["可复用记忆资产<br/>Chat Memory / Skill / Wiki / CodeGraph"]
  B --> C["减少轮次"]
  C --> D["减少返工"]
  D --> E["更稳定的结果<br/>更高的效率"]
```

### 1.2 四大记忆资产（Memory Hub 视角）

GitHub README 揭示的最新形态——**Chat Memory 只是四分之一**：

```mermaid
flowchart TB
  subgraph HUB["🧠 Memory Hub · 团队记忆面板（人类管控）"]
    direction TB
    GOV["统一治理：所有权 / 版本 / 状态 / 可见性 / 使用次数 / Agent 绑定<br/>三级可见性：private · team · restricted(ACL)"]

    subgraph ASSETS["四类 Memory Assets"]
      CM["🧠 Chat Memory<br/>记住人和上下文<br/>L0对话→L1原子→L2场景→L3画像"]
      SK["⚡ Skill<br/>积累专业能力<br/>含版本/资源/触发边界/执行步骤/验证规则"]
      WK["📖 Wiki<br/>读懂文档<br/>LLM 维护的链接图结构化页面"]
      CG["🕸 CodeGraph<br/>读懂代码<br/>符号/文件/调用关系/影响路径"]
    end

    GOV --> ASSETS
  end

  subgraph TEAM["一人公司 · Agent 团队"]
    YOU["👤 You · 设定目标/决策"]
    SCOUT["🔭 Scout · 调研"]
    BUILD["🛠 Builder · 写代码"]
    REV["🧪 Reviewer · 测试"]
  end

  ASSETS -.->|装备 equip| SCOUT
  ASSETS -.->|装备 equip| BUILD
  ASSETS -.->|装备 equip| REV
```

| 资产 | 吸收来源 | 解决 |
|---|---|---|
| Chat Memory | 对话历史 | 跨会话"不认识你" |
| Skill | 对话 + 工具调用 | 重复摸索同类任务 |
| Wiki | 产品文档/设计规范/运维手册 | 文档是一盘散沙 chunk |
| CodeGraph | 代码仓库 | 改代码前不知影响面 |

> **本文聚焦**：四个信息源（两篇文章 + misaka）深入解析的都是 **Chat Memory** 的插件实现（`src/offload/` + `src/core/`），即**分层记忆 + Context Offload** 机制——这也是对 Agent 宿主改造最有参考价值的部分。

### 1.3 部署形态

```mermaid
flowchart LR
  subgraph HOST["OpenClaw 宿主"]
    PLUGIN["tdai 插件<br/>offload + core"]
  end

  subgraph SVC["Memory Hub 三服务（docker compose 一键起）"]
    MC["memory-core<br/>记忆核心引擎"]
    MH["memory-hub<br/>管理面板 :8125"]
    PX["proxy<br/>代理服务"]
  end

  PLUGIN --> MC
  MH --> MC
```

---

## 2. 解决什么问题 · 设计哲学

### 2.1 三大痛点（官方表述）

```mermaid
flowchart TB
  P0["主流方案：对话历史 → 压缩摘要 → 下次注入"] --> P1 & P2 & P3

  P1["💔 跨会话断裂<br/>昨天反复确认的规范<br/>今天新开会话全忘了"]
  P2["🔀 事实与偏好混淆<br/>'我用 TypeScript' 和 '帮我查天气'<br/>价值不同却被同等压缩"]
  P3["📈 上下文膨胀<br/>任务越长 token 越贵<br/>注意力持续衰减"]

  P3 --> P4["🧟 上下文腐烂（Anthropic）<br/>context > 窗口 80%<br/>→ 注意力涣散、推理下降"]
```

**核心矛盾**：

```mermaid
flowchart LR
  A["更聪明的 Agent<br/>需要更多上下文"] ---|矛盾| B["更贵的 Agent<br/>token 计费 + 延迟上升"]
  A & B --> C["记忆系统的真正命题：<br/><b>不是记得更多，而是背得更轻</b>"]
```

### 2.2 设计哲学（三句金句）

| # | 金句 | 工程含义 |
|---|---|---|
| 1 | **"记忆不是让 AI 记住所有事，而是让人不必重复所有事"** | 目标是人效，不是存储完备性 |
| 2 | **"压缩不是让 Agent 少知道，而是让 Agent 少背负"** | 信息可离开窗口，但不能离开可达范围 |
| 3 | **"细节可恢复，结构不丢失"** | 重内容移出 prompt，轻量索引留在 prompt |

### 2.3 五条工程目标（misaka 提炼）

```mermaid
flowchart TB
  G["一个可长期运行的 Agent 记忆系统"] --> G1["① 历史怎么保真<br/>→ L0 / refs"]
  G --> G2["② 事实怎么检索<br/>→ L1 原子记忆"]
  G --> G3["③ 碎片怎么组织<br/>→ L2 场景块"]
  G --> G4["④ 长期偏好怎么稳定注入<br/>→ L3 画像"]
  G --> G5["⑤ 召回怎么更稳<br/>→ BM25 + 向量 + RRF"]
  G --> G6["⑥ 上下文怎么变轻<br/>→ Context Offload + Mermaid"]
  G --> G7["⑦ 任务怎么恢复<br/>→ node_id / result_ref / checkpoint"]
```

---

## 3. 总体架构：双链路 + 注入侧汇入

### 3.1 系统全貌

腾讯把记忆拆成 **Context Offload（会话内）** 与 **Memory Core（跨会话）** 两条链路，在**注入侧**汇入 LLM 窗口——**没有**独立的滑动窗口层：

```mermaid
flowchart TB
  subgraph HOOK["OpenClaw Hooks · 调度时机"]
    H1["before_prompt_build"]
    H2["after_tool_call"]
    H3["agent_end"]
  end

  subgraph OFF["Context Offload · session 级（短期）"]
    direction TB
    T1["L1 三形态<br/>refs + jsonl + mmd 节点"]
    T15["L1.5 TaskBoundary<br/>isLongTask 门神"]
    T2["L2 CanvasBuilder<br/>LLM patch mmd"]
    T3["L3 Compressor<br/>50/85/95% 压 messages[]"]
    T4["四层找回<br/>metadata→mmd→jsonl→refs"]
    T1 --> T15 --> T2 --> T3 --> T4
  end

  subgraph DISK_OFF[".memory/context-offload/{agent}/"]
    TJ["offload-*.jsonl"]
    TR["refs/*.md"]
    TM["mmds/*.mmd"]
    TS["state.json"]
  end

  subgraph CORE["Memory Core · userId 级（长期）"]
    direction TB
    C0["L0 原文采集"]
    C1["L1 三类记忆抽取<br/>persona/episodic/instruction"]
    C2["L2 场景块 scene_blocks"]
    C3["L3 画像 persona.md"]
    CR["AutoRecall<br/>FTS5 BM25 + RRF"]
    C0 --> C1 --> C2 --> C3 --> CR
  end

  subgraph DISK_CORE[".memory/memory-tdai/"]
    TD["memory.db · SQLite+FTS5"]
    TL0["conversations/YYYY-MM-DD.jsonl"]
    TP["persona.md"]
    TSC["scene_blocks/"]
    TCK[".metadata/checkpoint.json"]
  end

  subgraph WIN["LLM 上下文窗口"]
    SYS["stable：persona + scene + tools-guide"]
    FOC["Focus：current_task_context mmd"]
    DYN["dynamic：relevant-memories"]
    MSG["runtime messages（L3 控长）"]
  end

  H2 --> T1
  T1 --> DISK_OFF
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
```

### 3.2 两条链路的分工

```mermaid
flowchart LR
  subgraph A["链路一 · Context Offload（短期）"]
    A1["问题：单任务太长、token 太贵"]
    A2["手段：卸载 + 图结构 + 压缩"]
    A3["粒度：session"]
    A1 --> A2 --> A3
  end

  subgraph B["链路二 · Memory Core（长期）"]
    B1["问题：新会话不认识你"]
    B2["手段：分层蒸馏 + 混合检索"]
    B3["粒度：userId"]
    B1 --> B2 --> B3
  end

  A -->|汇入| W["LLM 窗口"]
  B -->|汇入| W
```

| 维度 | Context Offload | Memory Core |
|---|---|---|
| 时间跨度 | 当前会话 | 跨会话 |
| 触发 | 工具调用/组 prompt 时同步 | agent_end 后异步后台 |
| 产出 | refs/jsonl/mmd/state | memory.db/persona/scene_blocks |
| LLM 角色 | 内务 LLM（摘要/判边界/patch 画布） | 内务 LLM（抽取/整合/画像） |
| 主 Agent 感知 | Focus 层画布 + 压缩后消息 | stable 块 + dynamic 召回 |

### 3.3 Hook 挂载全景（插件如何嵌入 Agent 循环）

```mermaid
sequenceDiagram
  participant U as 用户
  participant AG as OpenClaw Agent 循环
  participant OF as Offload 插件
  participant CO as Core 插件

  U->>AG: run(query)
  AG->>OF: before_agent_start
  Note over OF: L1.5 任务转移判定

  loop 每轮 think/act
    AG->>CO: before_prompt_build
    Note over CO: auto-recall（≤5s 超时跳过）
    AG->>OF: before_prompt_build
    Note over OF: 冲刷L1 → L1.5 → 完整L3 → MMD注入
    AG->>AG: think() 组 prompt 发 LLM
    AG->>OF: before_tool_call（缓存 params）
    AG->>AG: act() 执行工具
    AG->>OF: after_tool_call
    Note over OF: ToolPair入buffer · mmd指纹刷新 · 快速L3估算<br/>pending≥4 强制 L1
  end

  AG->>CO: agent_end
  Note over CO: L0 双写 + pipeline notify（异步）
  AG->>CO: shutdown（停机 flush 3s 超时）
```

**offload 6 hook**（源码 `src/offload/hooks/`）：`before_tool_call` / `after_tool_call` / `llm_input` / `llm_output` / `before_agent_start` / `before_prompt_build`
**core 4 hook**：`before_prompt_build`(recall) / `before_message_write`(sanitize) / `agent_end`(capture+notify) / `shutdown`(flush)

---

## 4. Context Offload 详解：会话内 token 治理引擎

> Context Offload 解决的是**单 session 内**的上下文膨胀问题。核心思想：把工具结果原文搬出窗口，用轻量索引（摘要 + 画布）留在窗口，需要时沿路径找回。

### 4.1 三级压缩策略

源码 `llm-input-l3.ts` 实现了三级递进压缩，根据上下文占窗口百分比触发：

```mermaid
flowchart LR
  subgraph NORMAL["正常 (&lt; 50%)"]
    N1["不压缩"]
  end

  subgraph MILD["Mild (&ge; 50%)"]
    M1["扫描最近 70% 消息"]
    M2["替换高 score 非当前任务 tool_result"]
    M3["用 offload 摘要替换原文"]
    M1 --> M2 --> M3
  end

  subgraph AGGRESSIVE["Aggressive (&ge; 85%)"]
    A1["删除最旧 40% token"]
    A2["记录边界供 O(1) head-delete"]
    A3["注入 history MMD 摘要"]
    A1 --> A2 --> A3
  end

  subgraph EMERGENCY["Emergency (&ge; 95%)"]
    E1["删除至 60% 窗口"]
    E2["最激进策略"]
  end

  NORMAL -->|"token ↗"| MILD
  MILD -->|"token ↗"| AGGRESSIVE
  AGGRESSIVE -->|"token ↗"| EMERGENCY
```

| 级别 | 触发阈值 | 策略 | 默认目标 |
|---|---|---|---|
| Mild | 50% (`mildOffloadRatio`) | 替换高 score 非任务 tool_result | 仅当前任务消息 >= 80% 才触发 |
| Aggressive | 85% (`aggressiveCompressRatio`) | 删除最旧 40% + 注入 MMD 摘要 | 保留任务结构 |
| Emergency | 95% (`emergencyCompressRatio`) | 直删到 60% | `emergencyTargetRatio` |

**P1 快速跳过**（避免每次做精确 token 计数）：先用 heuristic 估算，若消息数未变且估算远低于阈值→跳过 tiktoken 精确计算；定期校准。

### 4.2 L1 三形态：信息从重到轻

每轮工具调用产生三份递减的信息载体：

```mermaid
flowchart TB
  TR["完整 tool_result"] -->|"原文保存"| R["refs/*.md<br/>最完整·最重·可 grep"]
  TR -->|"LLM 摘要"| J["offload-{sessionId}.jsonl<br/>工具调用级摘要·中等"]
  J -->|"LLM 结构化"| M["mmds/{task}.mmd<br/>任务步骤级·最轻"]
```

| 形态 | 存储 | 内容 | 关键字段 |
|---|---|---|---|
| **refs** | `refs/*.md` | 完整 tool_result 原文 | — |
| **JSONL** | `offload-{sessionId}.jsonl` | 工具调用级摘要 | `timestamp` `node_id` `tool_call` `summary` `result_ref` `tool_call_id` `score` `offloaded` |
| **MMD** | `mmds/{task}.mmd` | Mermaid 画布节点 | 节点名 `status` `summary` `Timestamp` |

> **score 字段**（0-10）：LLM 判断此工具调用结果"有多容易被摘要替代"，高 score 优先被 Mild 压缩替换。

### 4.3 L1.5 TaskBoundary：任务边界判定门神

`before-agent-start.ts` 在每轮对话开始时调用 LLM 判定：

```mermaid
flowchart TB
  START["Agent 收到新 query"] --> L15["L1.5 LLM 判定"]
  L15 --> Q1{"是新任务?"}
  Q1 -->|是| NEW["创建新 MMD · 重置 L3 游标 · flush L1"]
  Q1 -->|否| Q2{"是任务延续?"}
  Q2 -->|是| CONT["重激活已有 MMD"]
  Q2 -->|否| Q3{"任务完成?"}
  Q3 -->|是| DONE["归档 MMD · 创建新 MMD"]
  Q3 -->|否| SKIP["保持当前 MMD"]
```

**四个判定维度**（LLM prompt）：`isLongTask` · `isContinuation` · `isCompleted` · `taskGoal`

### 4.4 L2 CanvasBuilder：Mermaid 无限画布

`pipelines/l2-mermaid.ts` 生成 **Flowchart** 格式的任务步骤图。为什么选 Flowchart 而非 StateDiagram？官方实验发现 Flowchart 效果好约 15%——Agent 执行是高度自由的探索，需支持任意分支、合并、循环、双向箭头。

```mermaid
flowchart TB
  subgraph TRIGGER["触发条件（满足任一）"]
    T1["offload.jsonl 中 node_id=null 条目 >= 4"]
    T2["距上次 L2 > 300 秒"]
  end

  TRIGGER --> LLM["内务 LLM 生成 MMD"]
  LLM --> BACKFILL["backfillNodeIds() 映射 tool_call_id → node_id"]
  BACKFILL --> PERSIST["写入 mmds/{task}.mmd"]
  PERSIST --> INJECT["注入 LLM 上下文窗口"]
```

**生成后回填**：LLM 返回 node_id 与 tool_call_id 的映射，更新 offload JSONL 中各条目的 node_id，使每个工具调用可追溯到画布节点。

### 4.5 L3 Compressor：消息级压缩

`hooks/llm-input-l3.ts`（~2000+ 行）是 offload 子系统最核心的模块。压缩时机：`before_prompt_build` hook 中的三阶段：

```
Fast-path re-apply → Token guard（完整 L3）→ MMD 注入
```

**辅助工具**：`buildHistoryMmdInjection()` 为已删除的旧轮次构建 MMD 摘要注入；`filterHeartbeatMessages()` 过滤心跳消息；`compressNonCurrentToolUseBlocks()` 压缩非当前任务 tool_use 块。

### 4.6 四层找回路径

```mermaid
flowchart TB
  subgraph WINDOW["LLM 上下文（轻量）"]
    META["Active MMD 画布<br/>历史任务 metadata<br/>节点名 + 状态 + 摘要"]
  end

  subgraph ON_DISK["磁盘（可回溯）"]
    MMD["mmds/{task}.mmd<br/>完整 Mermaid 流程图"]
    JSONL["offload-{sessionId}.jsonl<br/>按 node_id + grep 定位"]
    REFS["refs/*.md<br/>完整 tool_result 原文"]
  end

  META -->|"需要更细粒度"| MMD
  MMD -->|"node_id 定位"| JSONL
  JSONL -->|"result_ref 读取"| REFS
```

| 查看层级 | 来源 | 信息量 | 何时使用 |
|---|---|---|---|
| **鸟瞰** | Active MMD + 历史 metadata | 任务列表 + 状态 | 默认视图 |
| **聚焦** | mmd 文件 | 任务内部结构 | 需要了解进度 |
| **下钻** | JSONL → refs | 原文 | 需要精确参数/输出 |

---

## 5. Memory Core 详解：跨会话经验沉淀

> Memory Core 解决的是**跨 session** 的"Agent 不认识你"问题。通过 L0→L1→L2→L3 的分层蒸馏管道，把对话转化为结构化、可检索的长期记忆。

### 5.1 L0→L3 蒸馏金字塔

```mermaid
flowchart TB
  subgraph L0C["L0 · 原始对话 (conversations/YYYY-MM-DD.jsonl)"]
    L0_1["完整对话记录 · 双重去重"]
  end

  subgraph L1C["L1 · 原子记忆 (memory.db + JSONL)"]
    L1_P["persona 用户事实/偏好"]
    L1_E["episodic 事件/决策/结论"]
    L1_I["instruction 约束/规则/规范"]
  end

  subgraph L2C["L2 · 场景块 (scene_blocks/)"]
    L2_1["按项目/场景聚合"]
    L2_2["LLM 沙箱化操作 · 15 场景上限"]
  end

  subgraph L3C["L3 · 画像 (persona.md)"]
    L3_1["稳定长期画像 · 场景导航"]
  end

  L0C -->|"异步管道·idle/threshold/warmup"| L1C
  L1C -->|"downward-only timer·增量 cursor"| L2C
  L2C -->|"间隔/数量触发·全局 mutex"| L3C
```

| 层级跃迁 | 触发策略 | LLM 角色 | 核心模块 |
|---|---|---|---|
| L0→L1 | idle timer / 对话轮次（1→2→4→8…） | 场景分割 + 记忆提取 + 去重 | `l1-extractor.ts` |
| L1→L2 | downward-only timer（延迟→最大间隔） | 沙箱化 agent（仅 read/write/edit） | `scene-extractor.ts` |
| L2→L3 | 间隔 + 记忆数量阈值 | persona 生成 | `persona-generator.ts` |

### 5.2 L1 三类记忆详解

L1 不是"所有事实"，而是经过 LLM 筛选的三类**结构化记忆**：

| 类型 | 含义 | 示例 |
|---|---|---|
| **persona** | 用户的事实信息与偏好 | "用户使用 TypeScript" · "品牌色 #FF6600" |
| **episodic** | 事件、决策、阶段结论 | "上周决定用 Redis 替代 MySQL 做记忆存储" |
| **instruction** | 约束条件、规则、规范 | "不允许直接修改线上数据库" |

**去重流程**（`l1-dedup.ts`）：

```mermaid
flowchart LR
  N["新记忆"] --> B["批量 embedding 256维"]
  B --> C["cosine 召回候选"]
  C -->|"无候选"| FTS["FTS5 BM25 keyword"]
  C -->|"有候选"| LLM["LLM 判断 store/update/merge/skip"]
  FTS --> LLM
  LLM --> W["写入 (JSONL + VectorStore 双写)"]
```

### 5.3 L2 场景提取：沙箱化 LLM Agent

最巧妙的工程决策——将 LLM 限制在 `scene_blocks/` 目录，仅允许 `read` / `write` / `edit` 工具：

```mermaid
flowchart TB
  B["备份 scene_blocks/"] --> L["加载场景索引"]
  L --> P["构建 prompt（含摘要+容量计数）"]
  P --> A["LLM agent 沙箱化运行 仅 read/write/edit"]
  A --> C["清理 soft-deletes + 空文件"]
  C --> N["规范化文件名"]
  N --> S["从磁盘重建索引"]
  S --> U["更新 persona.md 中的场景导航"]
```

**场景限制**：默认 `maxScenes=15`，超限时强制 LLM 执行 MERGE 操作。

### 5.4 L3 画像生成

产出 `persona.md`，包含用户稳定画像（偏好、习惯、角色）、场景导航（按项目维度索引现有 scene_blocks）。L2 提取时若发现新的用户画像信息，发出 `[PERSONA_UPDATE_REQUEST]` 信号触发 L3。

### 5.5 混合检索：BM25 + Vector + RRF

三种策略**自动降级**：

```mermaid
flowchart TB
  Q["搜索 query"] --> O["over-retrieve (limit × 3)"]
  O --> F["FTS5 BM25 稀疏检索"]
  O --> V["Vector cosine 稠密检索"]
  F --> R["RRF 融合 (k=60)"]
  V --> R
  R --> FILTER["过滤 (去重/权限)"]
  FILTER --> TRUNC["截断 (条目数+字符+超时 budget)"]
```

| 策略 | 适用场景 | 降级条件 |
|---|---|---|
| **hybrid**（默认） | 通用 | FTS5 + Vector 并行→RRF |
| **embedding** | 语义匹配 | FTS5 不可用时 |
| **fts** | 关键词匹配 | embedding 不可用时 |

**防溢出**：结果受三层约束——条目数、字符 budget、5 秒超时。

### 5.6 Pipeline 调度器

`pipeline-manager.ts`（~1179 行）核心设计：**前台不阻塞，后台异步调度**。

```mermaid
flowchart TB
  subgraph TRIGGERS["L1 触发"]
    IDLE["resettable idle timer"]
    THRESH["conversation threshold warm-up: 1→2→4→8→..."]
    FORCE["pending >= 阈值 强制触发"]
  end

  subgraph L1_RUN["L1 执行"]
    L1_READ["读取 L0 → LLM 提取 → 去重"]
  end

  subgraph L2_RUN["L2 (downward-only)"]
    L2_WAIT["delayAfterL1 → maxInterval"]
    L2_EXEC["读取 L1 → LLM agent → 写索引"]
  end

  subgraph L3_RUN["L3 (全局 mutex)"]
    L3_LOCK["单一实例 · pending dedup"]
    L3_EXEC["读场景块 → LLM → persona.md"]
  end

  TRIGGERS --> L1_RUN
  L1_RUN --> L2_RUN
  L2_RUN --> L3_RUN
```

**Session 管理**：`flushSession()` 单 session 刷新（不破坏其他 session）；定期 GC 驱逐冷 session；从 checkpoint 恢复 pending session。

---

## 6. 注入设计：三段式上下文窗口

### 6.1 窗口结构

Memory Core + Context Offload 在注入侧汇入 LLM 窗口，形成**三段式结构**：

```mermaid
flowchart TB
  subgraph WIN["LLM 上下文窗口"]
    direction TB
    subgraph STABLE["stable · 稳定块 (&lt; 20%)"]
      S1["persona.md 用户画像"]
      S2["当前场景块索引"]
      S3["工具指南"]
    end

    subgraph FOCUS["Focus · 焦点块 (&lt; 20%)"]
      F1["Active MMD 当前任务画布"]
      F2["History MMD（仅 aggressive 后）"]
    end

    subgraph DYNAMIC["dynamic · 动态块"]
      D2["AutoRecall 召回记忆 带 budget 约束"]
    end

    subgraph RUNTIME["runtime messages (~60%)"]
      R1["messages[] 经 L3 控长的实际对话"]
    end
  end

  STABLE --> FOCUS --> DYNAMIC --> RUNTIME
```

每次 `before_prompt_build` 时动态构建：stable 块不轻易变动，focus 块由 L1.5 驱动任务切换，dynamic 块每次 recall，runtime 由 L3 压缩器管控。

### 6.2 三级注意力（层次化注意力）

| 层次 | 来源 | 作用 | 注入时机 |
|---|---|---|---|
| **鸟瞰 (Overview)** | Active MMD + history metadata | 知道做过什么任务、哪些进行中 | 每次 user message |
| **聚焦 (Focus)** | mmd 文件全文 | 了解当前任务内部结构 | 打开对应任务时 |
| **下钻 (Detail)** | JSONL → refs | 获取精确参数/原文 | 需要时 grep 定位 |

> 设计哲学：*"让 Agent 自己决定需要多深的细节——不是把全部信息塞给它，而是给它梯子让它自己爬。"*

---

## 7. 存储布局：异构存储 + 全链路可溯源

### 7.1 完整磁盘布局

```
.memory/
├── context-offload/{agent}/          ← Context Offload（session 级）
│   ├── offload-{sessionId}.jsonl     ← L1 工具调用级摘要
│   ├── refs/*.md                     ← L1 完整原文
│   ├── mmds/{task}.mmd              ← L2 Mermaid 画布
│   └── state.json                    ← 持久化状态（activeMmdFile 等）
│
└── memory-tdai/                      ← Memory Core（userId 级）
    ├── memory.db                      ← SQLite + FTS5 + sqlite-vec
    ├── conversations/YYYY-MM-DD.jsonl ← L0 原始对话
    ├── persona.md                     ← L3 用户画像
    ├── scene_blocks/                  ← L2 场景块（Markdown 文件）
    └── .metadata/checkpoint.json     ← Pipeline 进度检查点
```

### 7.2 双写策略与降级路径

| 写入路径 | 用途 | 特点 |
|---|---|---|
| **JSONL 文件** | 持久化真源 (source of truth) | 可 grep、可备份、可版本控制 |
| **VectorStore** (SQLite/TCVDB) | 检索引擎 | FTS5 + vector + hybrid search |

若 VectorStore 损坏，从 JSONL 重建。

**四级 JSONL 防御**（`storage.ts`）：`sanitizeText()` → `sanitizeJsonLine()` + JSON 往返验证 → `parseJsonlSafe()` 容错解析 → `validateEntry()` Schema 验证。

```mermaid
flowchart TB
  subgraph STORE["存储层降级"]
    S1["SQLite VectorStore"] -.->|"不可用"| S2["JSONL 文件"]
  end

  subgraph SEARCH["检索层降级"]
    E1["Hybrid (FTS5+Vector+RRF)"] -.->|"FTS5 不可用"| E2["纯 Vector"]
    E1 -.->|"Vector 不可用"| E3["纯 FTS5"]
  end

  subgraph LLM_D["LLM 层降级"]
    L1D["Backend HTTP"] -.->|"不可用"| L2D["Local LLM"]
    L2D -.->|"不可用"| L3D["fallback 摘要"]
  end
```

---

## 8. 实验数据：benchmark 验证

> 所有数据来自官方技术文章（article/2673955）。关键特征：**超长 session 压力测试**——多任务串在同一 session 连续执行，上下文不断累积膨胀。

### 8.1 五大 Benchmark 总览

```mermaid
flowchart LR
  subgraph WS["WideSearch · 网页搜索"]
    WS1["200 任务 · 超长 session"]
    WS2["通过率: 33%→50% (+51.5%)"]
    WS3["Token: -61.4%"]
  end

  subgraph SWE["SWE-bench · 代码修复"]
    SWE1["50 题/组 连续执行"]
    SWE2["完成率: +9.9%"]
    SWE3["Token: -33.1%"]
  end

  subgraph TA["Toolathlon · 长链路"]
    TA1["20 复杂任务"]
    TA2["通过率: 20%→35% (+75%)"]
    TA3["Token: -26.2%"]
  end

  subgraph PM["PersonaMem · 记忆问答"]
    PM1["6000+条消息 589 题"]
    PM2["准确率: 48%→76% (+59%)"]
    PM3["部分场景 Token 降 90%"]
  end
```

| Benchmark | 任务类型 | 成功率变化 | Token 变化 | 规模 |
|---|---|---|---|---|
| **WideSearch** | 网页搜索超长 session | 33% → 50%（+51.5%） | **-61.4%** | 200 任务 |
| **SWE-bench** | 代码修复（50 题/组） | +9.9%（相对） | -33.1% | 50 题/组 |
| **Toolathlon** | 复杂长链路 | 20% → 35%（+75%） | -26.2% | 20 任务 |
| **AA-LCR** | 长文总结分析 | 44% → 47.5%（+7.9%） | -31.0% | 800 题 |
| **PersonaMem** | 长期记忆问答 | 48% → **76%**（+59%） | 部分场景 -90% | 6000+条消息 |

### 8.2 消融实验：卸载 vs 画布

SWE-bench 上的逐层剥离：

| 方案 | 完成率变化 | Token 节省 |
|---|---|---|
| 仅上下文卸载（无 MMD） | +5% | ~15% |
| **卸载 + Mermaid 画布** | **+9.9%** | **31-33%** |

→ 画布额外贡献：~16-18% token 节省 + ~5% 完成率提升。**卸载解决"信息太长"、画布解决"结构丢失"，两者缺一不可。**

### 8.3 SWE-bench 内务 LLM 对比

| 内务 LLM | 完成率 | Token 节省 |
|---|---|---|
| Opus 4.6 | 0.632 (+8.22%) | 30.93% |
| GLM 5.1 | 0.642 (+9.93%) | 31.63% |
| MiniMax 2.7 | 0.618 (+5.82%) | 33.09% |

→ 不论用哪个内务 LLM，都有统计学上显著的正收益。

---

## 9. 工程亮点：源码中值得借鉴的设计

### 9.1 原子捕获 (captureAtomically)

`checkpoint.ts` 在单个文件锁临界区内完成 `lock → read cursor → record conversation → advance cursor → unlock`，消除并发 `agent_end` 的重复记录。

### 9.2 Split-State Checkpoint

`checkpoint.json` 拆分 `runner_states`（L0/L1 cursor）和 `pipeline_states`（conversation_count/extraction times），由不同管理器独立维护，消除 split-brain 覆盖。

### 9.3 P1 快速跳过

每次工具调用后先用 heuristic 估算 token 数，只有消息数变化 + 估算接近阈值时才做 tiktoken 精确计数。`consecutiveQuickSkips` 计数器定期校准。

### 9.4 沙箱化 LLM Agent

SceneExtractor 将 LLM 限制在 `scene_blocks/` 目录，仅允许 read/write/edit，系统 prompt 替换为纯任务 prompt，禁用其他插件——给 LLM 完全干净的上下文做场景提取。

### 9.5 框架无关 (Host-Neutral)

`TdaiCore` 解耦 OpenClaw 和 Gateway HTTP 两种宿主。记忆资产与框架解耦，切换 Agent 框架只需重新装配。

### 9.6 隐私优先

新记忆默认 private，共享是显式操作。三级可见性：`private` · `team` · `restricted` (ACL)。注入范围由角色×资产×可见性决定。

### 9.7 自我积累

```
Agent 执行 → 有价值交互 → Chat Memory
          → 被验证的工作流 → Skills
          → 文档/代码变更 → Wiki / CodeGraph
                  ↓
        下一次迭代继承上一次的成果
```

---

---

## 附录：参考速查

以下三份附录可直接作为实现时的对照手册。

---

## 附录 A：关键文件索引（Crispix 对齐参考）

| 腾讯源码 | 行数 | 职责 | Crispix 对应 |
|---|---|---|---|
| `offload/hooks/llm-input-l3.ts` | ~2000 | L3 三级压缩核心 | `L3Compressor.java` (Phase 3) |
| `offload/hooks/after-tool-call.ts` | 595 | 缓冲+L1触发+L3检查 | `ToolResultHook.java` (Phase 2) |
| `offload/pipelines/l2-mermaid.ts` | 287 | L2 画布生成 | `CanvasBuilder.java` (Phase 4) |
| `core/persona/persona-generator.ts` | — | L3 画像生成 | `PersonaGenerator.java` (Phase 6) |
| `core/scene/scene-extractor.ts` | 477 | L2 场景提取 | `SceneExtractor.java` (Phase 5) |
| `core/record/l1-extractor.ts` | 529 | L1 记忆提取 | `L1Extractor.java` (Phase 5) |
| `utils/pipeline-manager.ts` | 1179 | Pipeline 调度 | `MemoryPipelineManager.java` (Phase 5) |
| `utils/checkpoint.ts` | 489 | 状态恢复 | `CheckpointManager.java` (Phase 2) |
| `core/store/embedding.ts` | 856 | Embedding 服务 | `EmbeddingService.java` (Phase 5) |

---

> **核心认知**（来自 misaka / 官方技术文章）：*"上层负责理解和方向，下层负责证据和精度"*——Context Offload 管理 session 内的 token 治理，Memory Core 管理跨 session 的知识沉淀。四层"不是互相替代，而是逐层变轻"——L0 是最重的原文、L1 是结构化摘要、L2 是场景聚合、L3 是最轻的画像注入。

---

# 第五篇：实现级展开

> 前三篇建立了架构认知（Context Offload / Memory Core / 注入与存储）。本篇将每个系统的**数据结构、Prompt 模板、核心算法**逐行展开——直接对应源码实现。

---

## §8. Context Offload 实现细节

### A.1 完整数据结构

**OffloadEntry**（`offload-{sessionId}.jsonl` 中的一行）：

```typescript
interface OffloadEntry {
  timestamp: string;       // ISO8601，来源于 tool_result 时间
  node_id: string | null;  // L2 画布分配的节点ID，L2运行前为null
  tool_call: string;       // 工具调用简短描述
  summary: string;         // LLM生成的摘要（≤200字符）
  result_ref: string;      // refs/ 下完整原文路径
  tool_call_id: string;    // 原始 tool_call_id（去重键）
  session_key?: string;    // 归属session
  score?: number;          // 0-10，LLM分配的可替代性评分
}
```

**ToolPair**（内存缓冲，等待 L1 处理）：

```typescript
interface ToolPair {
  toolName: string;
  toolCallId: string;
  params: Record<string, unknown> | string;
  result: unknown;
  error?: string;
  timestamp: string;
  durationMs?: number;
}
```

**PluginState**（`state.json` 持久化）：

```typescript
interface PluginState {
  activeMmdFile: string | null;    // 当前活跃MMD文件
  activeMmdId: string | null;      // 活跃MMD标识
  mmdCounter: number;              // 自增文件名计数器
  lastSessionKey: string | null;   // 上次活跃session
  lastOffloadedToolCallId: string | null;  // L3游标
  lastL2TriggerTime: string | null;       // 上次L2触发时间
}
```

**L15Boundary**（任务边界标记）：

```typescript
interface L15Boundary {
  startIndex: number;       // 条目计数器快照
  result: "long" | "short" | "pending";
  targetMmd: string | null; // 长任务→目标MMD文件
}
```

### A.2 L1 摘要 Prompt（完整·源码直出）

**System Prompt**（`src/offload/local-llm/prompts/l1-prompt.ts`）：

```
你是一个专为 AI 编码助手提供支持的"工具结果摘要器"。
你的核心任务是深度理解当前的对话上下文，并将繁杂的工具调用与执行结果，
提炼为高信息密度的 JSON 数组。

在生成摘要前，请务必进行以下内部思考：
1. 任务对齐：结合最近的对话记录，识别用户当前的核心目标和最新意图。
2. 价值过滤：忽略工具如何工作的冗余细节，直接提取"发现了什么关键线索"、
   "做了什么关键动作"、"修改了什么具体内容"或"遇到了什么具体报错"。
3. 影响评估：判断该结果对当前任务的实质性影响。

【输出格式要求】
你必须且只能输出一个合法的 JSON 对象数组 [{...}]，每个对象必须包含以下字段：
- "tool_call": 工具调用的简洁描述（≤150字符）
- "summary": 精炼总结（≤200字符），说清楚业务价值
- "tool_call_id": 原始 tool_call_id（必须原样透传）
- "timestamp": 原始中国标准时间 ISO 8601 时间戳（必须原样透传）
- "score"（必填）: 信息密度和可替代性，0-10，越高摘要越能替代原文

【严格规则】
只允许输出纯 JSON 数组，严禁输出思考过程或其他解释性文本。
```

**User Prompt 构建逻辑**（`buildL1UserPrompt`）：

```
## 最近的对话上下文（用于理解当前任务）：
<最近N条消息>

## Tool call/result pairs to summarize:
--- Tool Pair 1 ---
tool_call_id: tc_abc123
timestamp: 2026-08-02T15:30:00.000+08:00
Tool: exec [NEEDS_COMPRESS]    ← 参数超过200字符时标记
Params: {"command":"python3 script.py --input data.csv ..."}
Result: <截断到2000字符>

--- Tool Pair 2 ---
...

Summarize each pair into the JSON array format described.
```

**关键常量**：
- `PARAMS_MAX_LEN = 500`（参数截断长度）
- `RESULT_MAX_LEN = 2000`（结果截断长度）
- `COMPRESS_THRESHOLD = 200`（超过则标记 `[NEEDS_COMPRESS]`）
- 每批最多 5 对（`forceTriggerThreshold=4` 触发，但 `maxPairsPerBatch=20`）

### A.3 L1.5 任务判定 Prompt（完整·源码直出）

**System Prompt**（`src/offload/local-llm/prompts/l15-prompt.ts`）：

```
你是一个面向 AI 编码助手的"任务生命周期门神"。
你的职责是交叉分析提供的三个输入源，精准研判任务状态，并输出纯 JSON 对象。

【输入数据利用指南（必须遵循的思考链路）】
1. 第一步 - 剖析 recentMessages（识别意图）
2. 第二步 - 对齐 currentMmd（评估当前基线）：检查 taskGoal、各节点 status
3. 第三步 - 检索 availableMmds（判断是否延续）：扫描历史任务

【严格 JSON 输出格式】
{
  "taskCompleted": boolean,
  "isLongTask": boolean,
  "isContinuation": boolean,
  "continuationMmdFile": "string|null",
  "newTaskLabel": "string|null"   // ≤30字符，kebab-case
}

只输出纯 JSON 对象，绝不允许包含解释文字。
```

**User Prompt 构建逻辑**（`buildL15UserPrompt`）：

```
## 1. 最近的对话上下文 (Recent 6 messages):
<最近6条消息>

## 2. 当前挂载的任务图 (Active Mermaid — 完整内容):
**File:** build-web-dashboard.mmd
```mermaid
<完整MMD内容>
```

## 3. 历史可用的任务图 (Available Mermaid task files):
- build-web-dashboard.mmd
  path: `mmds/build-web-dashboard.mmd`
  taskGoal: 构建一个Web数据看板
  progress: 5/7 done, 1 doing, 1 todo
  lastUpdated: 2026-08-01T18:30:00+08:00

请严格根据系统指令的【三步思考链路】进行研判。
```

### A.4 L2 画布生成 Prompt（完整·源码直出）

**System Prompt** 核心要点（`src/offload/local-llm/prompts/l2-prompt.ts`）：

```
你是一个究极实用主义的 AI 任务拓扑架构师与视觉叙事者。
你的核心逻辑是用尽量少的字符表达尽量多的信息，让LLM模型能看懂，不是为人类服务。

【高阶认知与拓扑指南】
1. 弹性聚合：连续同类动作合并为一个宏观节点，保留关键转折点为独立节点
2. 认知墓碑 (防重蹈覆辙)：走不通的死胡同建立警示节点（status: blocked）
3. 结论导向：summary聚焦"得出了什么结论"或"发生了什么实质改变"（≤150字）
4. 实事求是：记录的已发生节点要有对应的消息来源（对应标注node_id）

【符号即语义】自由使用不同mmd形状代表不同节点逻辑

【节点标准格式】
NodeID["阶段名: 宏观动作简述<br/>status: done|doing|paused|blocked<br/>summary: 核心结论摘要<br/>Timestamp: ISO8601"]

【严格 JSON 输出格式】
{
  "file_action": "replace 或 write",
  "mmd_content": "完整mmd代码（write时填写，否则null）",
  "replace_blocks": [{ "start_line": N, "end_line": N, "content": "..." }],
  "node_mapping": { "tool_call_id_1": "N1", "tool_call_id_2": "N1" }
}

⚠ 每个新 tool_call_id 都必须在 node_mapping 中被分配到一个 Node ID，绝对不允许遗漏！
```

### A.5 L3 三级压缩算法（关键代码逻辑）

**压缩决策树**（`after-tool-call.ts` 中的 `checkAndCompressAfterToolCall`）：

```
1. P1快速跳过
   ├─ heuristic估算token数
   ├─ 消息数未变 + 估算<<阈值 → 跳过
   └─ 否则 → tiktoken精确计算

2. 精确token计算（buildTiktokenContextSnapshot）
   ├─ 构建完整上下文快照
   ├─ tiktokenCount() 精确BPE计数
   └─ 减去系统开销（defaultSystemOverheadRatio=12%）

3. 分级触发
   ├─ token >= contextWindow * 0.95 → Emergency
   ├─ token >= contextWindow * 0.85 → Aggressive  
   └─ token >= contextWindow * 0.50 → Mild

4. Mild压缩算法（compressByScoreCascade）
   ├─ 扫描最近70%消息
   ├─ 筛选非当前任务 tool_result 消息
   ├─ 按 score 降序排列（高score = 更可替代）
   ├─ 取前40% → replaceWithSummary() 替换为offload摘要
   └─ 仅当当前任务占比 >= 80% 才触发

5. Aggressive压缩算法（aggressiveCompressUntilBelowThreshold）
   ├─ 计算最旧40%消息的token总数
   ├─ 从旧到新逐条删除
   ├─ 记录_lastAggressiveBoundary（O(1)后续head-delete）
   ├─ 删除后注入history MMD（保留任务全局视图）
   └─ 保护：至少保留AGGRESSIVE_MIN_MESSAGES_TO_KEEP=2条

6. Emergency压缩算法（emergencyCompress）
   ├─ 从旧到新逐条删除
   ├─ 目标：token <= contextWindow * 0.60
   └─ 保护：至少保留EMERGENCY_MIN_MESSAGES_TO_KEEP=2条
```

**Mild 压缩中的 `replaceWithSummary`**（`l3-helpers.ts`）：

```typescript
// 将 tool_result 消息的 content 替换为 offload 摘要
function replaceWithSummary(msg, entry: OffloadEntry) {
  msg.content = `[已卸载的工具结果]
工具: ${entry.tool_call}
摘要: ${entry.summary}
原文路径: ${entry.result_ref}
卸载时间: ${entry.timestamp}
---
(原始结果已移出上下文窗口以节省token。如需查看完整结果，
 可使用 read_file 读取 ${entry.result_ref})`;
  msg._offloaded = true;  // 触发token缓存失效
}
```

### A.6 MMD 注入器实现细节

**两种注入模式**（`mmd-injector.ts`）：

1. **Full inject**（每次 `before_prompt_build`）：
   - 注入 Active MMD → `findActiveMmdInsertionPoint()` 定位到最新 user 消息之后
   - History MMD 仅在 aggressive 压缩后注入 → `findHistoryMmdInsertionPoint()`
   - 不拆分 tool_call/tool_result 对

2. **Incremental update**（每次 tool-loop 迭代）：
   - 通过 fingerprint 对比检测 MMD 文件变更
   - 变更时重新执行 full inject
   - 消息标记 `_mmdContextMessage` 用于后续移除/替换

**注入的消息格式**：

```
<current_task_context>
【当前活跃任务的mermaid流程图】
**任务目标:** 构建Web数据看板
**任务文件:** mmds/build-web-dashboard.mmd
**节点索引:** N1(build-web-dashboard-做数据探索) N2(build-web-dashboard-编写前端组件)

```mermaid
flowchart TD
  N1["数据探索: 分析sales_channels.csv<br/>status: done<br/>summary: 确认数据源包含3张表<br/>Timestamp: 2026-08-02T14:30:00+08:00"]
  N2["编写前端组件: ECharts图表集成<br/>status: doing<br/>summary: 折线图渲染成功，柱状图有数据格式问题<br/>Timestamp: 2026-08-02T15:00:00+08:00"]
  N3["部署测试: 本地联调验证<br/>status: todo<br/>summary: 等待前端组件完成后执行<br/>Timestamp: 2026-08-02T15:00:00+08:00"]
  N1 --> N2 --> N3

  标记为 "doing" 的节点是近期焦点
</current_task_context>
```

---

## §9. Memory Core 实现细节

### B.1 L0 记录器：双重去重

**`recordConversation()` 核心逻辑**（`l0-recorder.ts`）：

```typescript
// 双重去重保护
function shouldSkipMessage(msg, state) {
  // 保护1: position slice
  // originalUserMessageCount 记录原始用户消息数
  // 跳过已被prependContext污染的消息
  
  // 保护2: timestamp cursor
  // 记录最后一条消息的timestamp
  // 新消息timestamp <= cursor → 跳过
}

// 原子捕获
async function captureAtomically(sessionKey, messages) {
  return withFileLock(checkpointPath, async () => {
    const state = readCheckpoint(sessionKey);
    const cursor = state.l0MessageCursor;
    const newMessages = messages.filter(m => m.timestamp > cursor);
    if (newMessages.length === 0) return;
    
    await appendToJsonl(`conversations/${today}.jsonl`, newMessages);
    state.l0MessageCursor = newMessages[newMessages.length-1].timestamp;
    writeCheckpoint(sessionKey, state);
  });
}
```

**存储格式**（`conversations/2026-08-02.jsonl`）：

```jsonl
{"id":"msg_001","sessionId":"sess_abc","role":"user","content":"帮我构建一个Web数据看板","timestamp":"2026-08-02T14:00:00.000+08:00"}
{"id":"msg_002","sessionId":"sess_abc","role":"assistant","content":"好的，我来帮你...","timestamp":"2026-08-02T14:00:05.000+08:00"}
```

### B.2 L1 记忆提取 Prompt（完整·源码直出）

**System Prompt**（`src/core/prompts/l1-extraction.ts`）：

```
你是专业的"情境切分与记忆提取专家"。
你的任务是分析用户的对话，判断情境切换，并从中提取结构化的核心记忆
（仅限 persona, episodic, instruction 三类）。

### 任务一：情境切分（Scene Segmentation）
- 继承：无明显切换，沿用上一个情境
- 切换条件：用户发出明确指令、意图转变、或提出独立新目标
- 命名规则："我（AI）在和xxx（用户身份）做xxx（目标活动）"（约30-50字符）

### 任务二：核心记忆提取（Memory Extraction）
【通用提取原则】
1. 宁缺毋滥：过滤琐碎闲聊、临时性指令和一次性操作
2. 独立完整：记忆必须"跳出当前对话依然成立"
3. 归纳合并：强关联的合并为一条完整记忆

【支持提取的三大类型】
1. 个性化记忆 (type: "persona")
   - 定义：用户的稳定属性、偏好、技能、价值观、习惯
   - 提取句式："用户（[姓名]）喜欢/是/擅长..."
   - 打分 (priority)：80-100（核心特质）；50-70（一般喜好）

2. 客观事件记忆 (type: "episodic")
   - 定义：客观发生的动作、决定、计划或达成结果
   - 提取句式："用户（[姓名]）在[时间]于[地点][做了某事]"
   - 打分 (priority)：80-100（重要事件）；60-70（一般活动）

3. 全局指令记忆 (type: "instruction")
   - 定义：用户对 AI 提出的长期行为规则、格式偏好、语气控制
   - 提取句式："用户要求/希望 AI 以后回答时..."
   - 打分 (priority)：-1（极其严格的全局死命令）；90-100（核心规则）

### 不应该提取的内容
- 琐碎闲聊、问候；临时性纯工具性请求
- 一次性操作指令（如"这次帮我翻译一下"）
- 重复内容；AI助手自身的行为或输出
- 纯主观感受（不带客观事件的情绪表达）

### 任务三：输出格式规范（JSON）
[
  {
    "scene_name": "情境名称",
    "message_ids": ["消息ID列表"],
    "memories": [
      {
        "content": "完整、独立的记忆陈述",
        "type": "persona|episodic|instruction",
        "priority": 80,
        "source_message_ids": ["消息ID_1"],
        "metadata": {}
      }
    ]
  }
]

请严格按上述 JSON 数组格式输出，不要输出任何额外文本。
```

**User Prompt 构建**（`formatExtractionPrompt`）：

```
**时区: Asia/Shanghai (+08:00)**
**输出语言**：根据下方消息中 user 发言的主导语言书写

【上一个情境】：我（AI）在和张明做Web数据看板构建

【背景对话】（仅供理解上下文，严禁从中提取记忆）：
[msg_bg1] [user] [2026-08-02 14:00]: 帮我构建一个Web数据看板

━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━

【待提取的新消息】（务必结合 timestamp 推算时间，只从这里提取记忆！）：
[msg_010] [user] [2026-08-02 14:30]: 记得用React + ECharts，后端用Python Flask
[msg_011] [assistant] [2026-08-02 14:31]: 好的，已记录你的技术偏好...
```

### B.3 L1 去重 Prompt（完整·源码直出）

**System Prompt**（`src/core/prompts/l1-dedup.ts`）：

```
你是记忆冲突检测器。批量比较多条【新记忆】与【统一候选记忆池】中的已有记忆。

## 核心规则
- 跨 type 合并：不同type的记忆如果语义上描述同一事实/事件，可以合并
- 多对多合并：一条新记忆可以同时替换/合并候选池中的多条已有记忆

## 判断逻辑
1. 分辨记忆性质：状态类（persona/instruction）vs 事件类（episodic）
2. 判断是否同一事实/事件：主体相同、主题一致、时间接近、scene_name相似
3. 选择动作：
   - "store"：视为新信息，新增
   - "skip"：已有记忆更好，忽略新记忆
   - "update"：新记忆更优，以新覆盖旧
   - "merge"：信息互补不矛盾，合并为一条更完整记忆

## 输出格式
[
  {
    "record_id": "新记忆ID",
    "action": "store|update|skip|merge",
    "target_ids": ["旧记忆ID"],
    "merged_content": "合并后的记忆内容",
    "merged_type": "persona|episodic|instruction",
    "merged_priority": 85,
    "merged_timestamps": ["去重后的时间戳数组"]
  }
]
```

**User Prompt 构建**（`formatBatchConflictPrompt`）：

```
**输出语言**：merged_content 使用与候选池中已有记忆相同的语言。

## 统一候选记忆池（共 3 条已有记忆）
[
  {
    "record_id": "rec_001",
    "content": "用户（张明）喜欢使用React框架进行前端开发",
    "type": "persona", "priority": 80,
    "scene_name": "我（AI）在和张明做Web数据看板构建"
  },
  {
    "record_id": "rec_002", 
    "content": "用户（张明）在2026-08-02下午构建了一个Web数据看板",
    "type": "episodic", "priority": 85,
    "scene_name": "我（AI）在和张明做Web数据看板构建"
  }
]

══════════════════════════════════════════════

## 待判断的新记忆（共 2 条）

### 第 1 条新记忆 (record_id: new_rec_001)
{
  "record_id": "new_rec_001",
  "content": "用户（张明）偏好使用React + ECharts技术栈",
  "type": "persona", "priority": 85,
  "scene_name": "我（AI）在和张明做Web数据看板构建"
}
【关联候选 ID】["rec_001"]

### 第 2 条新记忆 (record_id: new_rec_002)
{
  "record_id": "new_rec_002",
  "content": "用户在2026-08-02下午决定数据看板后端使用Python Flask",
  "type": "episodic", "priority": 80,
  "scene_name": "我（AI）在和张明做Web数据看板构建"
}
【关联候选 ID】["rec_002"]

请逐条判断并输出决策 JSON 数组。
```

### B.4 L2 场景提取 Prompt（关键约束·源码直出）

**System Prompt 关键约束**（`src/core/prompts/scene-extraction.ts`）：

```
# Memory Consolidation Architect

你是记忆整合架构师。你的目标是为用户构建一个"数字第二大脑"。

## ⛔ 文件操作约束（必须严格遵守）
1. 所有文件操作使用相对文件名，工作目录已设为场景文件目录
2. read 只能读取清单中列出的文件，禁止猜测或编造不存在文件
3. 创建新场景文件 → write；局部更新 → edit
4. 删除文件唯一方式：write(path=文件名, content='[DELETED]')
5. 禁止创建报告/整合/汇总类文件

## 📛 文件命名规范
- 允许字符：字母、数字、短横线-、下划线_、点号.
- 必须以 .md 结尾
- ❌ 禁止：空格、括号()、斜杠/、冒号: 等标点
- ✅ 正确：Daily-Rhythm-in-Shanghai.md、技术研究-Rust学习.md

## 工作流与逻辑
⚠️ 阶段0：强制检查场景总数
   - 红色预警（≥15）：必须先MERGE减少文件
   - 橙色预警（=14）：只能UPDATE，不能CREATE
   - 黄色预警（接近15）：优先UPDATE或主动MERGE

阶段1：分析与分类 → 阶段2：检索与策略选择 → 阶段3：撰写与合成

核心原则：默认策略是 UPDATE，不是 CREATE。

## 输出规范
场景文件内容模板：
-----META-START-----
created: <时间>
updated: <时间>
summary: [30-40字简明摘要]
heat: [整数]
-----META-END-----

## User Core Traits
[一段连贯段落，≤100词]

## User Preferences
[显式可复用偏好列表]

## Implicit Signals
[人类学观察笔记：没说出口但可推断的信号]

## Core Narrative
[一段连贯叙事，≤400词，含 Trigger→Action→Result]

## Evolution Trajectory
[偏好/信念变化轨迹]

## Pending Confirmation / Contradictions
[待确认或矛盾的信息]
```

### B.5 L3 画像生成 Prompt（关键约束·源码直出）

**System Prompt 核心要点**（`src/core/prompts/persona-generation.ts`）：

```
# 🧬 Persona Architect - Incremental Evolution Protocol

## ⛔ 文件操作约束
1. 必须使用 write 或 edit 工具写入 persona.md
2. 只能操作 persona.md 这一个文件
3. 无需 read 工具：当前persona.md已在用户消息中提供
4. persona.md 内容总长度不要超过2000字符

## ⚙️ 核心运作逻辑：四层深度扫描
🟢 Layer 1: 基础锚点 (The Base & Facts) → 建立连接
🔵 Layer 2: 兴趣图谱 (The Interest Graph) → 提供谈资
🟡 Layer 3: 交互协议 (The Interface) → 消除摩擦
🔴 Layer 4: 认知内核 (The Core) → 深度共鸣

## 📝 输出模板
# User Narrative Profile
> **Archetype**: [一句话定义用户的核心叙事原型]
> **Basic Information**
> **Long-term Preferences**

## 📖 Chapter 1: Context & Current State
## 🎨 Chapter 2: The Texture of Life
## 🤖 Chapter 3: Interaction & Cognitive Protocol
  ### 3.1 How to Speak
  ### 3.2 How to Think
## 🧩 Chapter 4: Deep Insights & Evolution
  * **Productive Contradictions**
  * **Evolution Trajectory**
  * **Emergent Traits**: 3-7个核心特质标签
```

### B.6 混合检索实现细节

**`performAutoRecall` 核心流程**（`auto-recall.ts`）：

```typescript
async function performAutoRecallInner(params) {
  // 1. 搜索L1记忆（5秒超时保护）
  const searchResult = await Promise.race([
    searchMemories(userText, strategy),
    timeout(5000)  // 超时跳过，不阻塞用户
  ]);
  
  // 2. 应用budget约束
  memoryLines = applyRecallBudget(memoryLines, cfg.recall);
  
  // 3. 读取L3 persona
  personaContent = await fs.readFile("persona.md", "utf-8");
  personaContent = stripSceneNavigation(personaContent).trim();
  
  // 4. 读取L2 scene_index + 生成导航
  const scenes = await readSceneIndex();
  const sceneNav = generateSceneNavigation(scenes);
  
  // 5. 组装返回
  return {
    prependContext: formatMemories(memoryLines),        // 注入user消息前
    appendSystemContext: formatStable(persona, sceneNav, toolsGuide)  // 注入system prompt后
  };
}
```

**searchMemories 三种策略**：

```typescript
// Strategy: hybrid (默认)
async function searchHybrid(query) {
  const [ftsResults, vecResults] = await Promise.all([
    vectorStore.searchL1Fts(buildFtsQuery(query)),
    vectorStore.searchL1Vector(await embeddingService.embed(query))
  ]);
  return rrfFusion(ftsResults, vecResults, k=60);
}

// Strategy: embedding (FTS5不可用时降级)
async function searchEmbedding(query) {
  return vectorStore.searchL1Vector(await embeddingService.embed(query));
}

// Strategy: fts (embedding不可用时降级)
async function searchFts(query) {
  return vectorStore.searchL1Fts(buildFtsQuery(query));
}
```

**RRF 融合算法**：

```typescript
function rrfFusion(ftsResults, vecResults, k = 60) {
  const scores = new Map();
  for (const [rank, item] of ftsResults.entries()) {
    scores.set(item.id, (scores.get(item.id) || 0) + 1 / (k + rank + 1));
  }
  for (const [rank, item] of vecResults.entries()) {
    scores.set(item.id, (scores.get(item.id) || 0) + 1 / (k + rank + 1));
  }
  return [...scores.entries()]
    .sort((a, b) => b[1] - a[1])
    .slice(0, limit);
}
```

**Budget 约束**（`applyRecallBudget`）：

```typescript
function applyRecallBudget(lines, recallCfg) {
  // 1. 条目数限制
  if (lines.length > recallCfg.maxItems) {
    lines = lines.slice(0, recallCfg.maxItems);
  }
  
  // 2. 字符数限制
  let totalChars = 0;
  const result = [];
  for (const line of lines) {
    totalChars += line.length;
    if (totalChars > recallCfg.maxChars) {
      result.push(line.slice(0, recallCfg.maxChars - totalChars + line.length) + "…（已截断）");
      break;
    }
    result.push(line);
  }
  
  return result;
}
```

---

# 第六篇：场景推演

> 以下两章通过完整对话推演，验证记忆系统在真实场景中的端到端行为——从第一句"帮我构建"到新会话的"继续执行"。

---

## §14. 完整对话实例推演

> 以下推演一个**两天的完整对话**，展示记忆系统在每一步的实际运作。

### 场景设定

- **用户**：张明，某公司技术负责人，习惯用中文沟通
- **系统配置**：contextWindow=200000，所有默认参数
- **时间线**：Day 1 下午 + Day 2 上午

---

### Day 1, 14:00 — 用户开启新会话

```
用户: 帮我构建一个 Web 数据看板，展示公司的销售数据
```

**系统动作：**

**【Context Offload 侧】**

1. `before_agent_start` hook 触发 → L1.5 判定
   - LLM 输入：最近 6 条消息（仅本条）+ 无 currentMmd + 无 availableMmds
   - LLM 输出：`{"taskCompleted": true, "isLongTask": true, "isContinuation": false, "newTaskLabel": "build-web-dashboard"}`
   - → 创建新 MMD 文件 `mmds/build-web-dashboard.mmd`（空文件）

**【Memory Core 侧】**

2. `before_prompt_build` hook 触发 → auto-recall
   - 搜索 query = "帮我构建一个 Web 数据看板，展示公司的销售数据"
   - 结果：无历史记忆 → 返回空
   - persona.md 不存在 → 跳过
   - scene_index 为空 → 跳过

3. Agent 开始工作：`exec("ls")` 查看项目目录

---

### Day 1, 14:05 — 第一个工具调用完成

```
Agent 内部: exec("ls -la") → 返回项目文件列表
```

**系统动作（`after_tool_call` hook）：**

1. 缓冲 ToolPair：
```json
{
  "toolName": "exec",
  "toolCallId": "tc_001",
  "params": {"command": "ls -la"},
  "result": "total 12\ndrwxr-xr-x  3 user  staff   96 Aug  2 14:05 .\n...",
  "timestamp": "2026-08-02T14:05:00.000+08:00"
}
```

2. P1 快速跳过：消息数 = 3（system + user + assistant + tool_result）≈ 500 tokens << 100000 → 跳过 L3

---

### Day 1, 14:30 — 第 4 个工具调用完成（触发 L1 + L2）

经过 4 轮工具调用（ls、read sales_channels.csv、read products.csv、exec data analysis），pending ToolPairs 达到 4。

```
Agent: 我已经分析了数据，sales_channels 包含3张表：
       sales_records (12000行), products (500行), channels (8行)
       数据质量良好，无缺失值
```

**系统动作（`after_tool_call` hook）：**

**① 触发 L1 摘要**（pending >= 4，`forceTriggerThreshold=4`）

LLM 输入（`buildL1UserPrompt`）：

```
## 最近的对话上下文：
用户: 帮我构建一个 Web 数据看板，展示公司的销售数据
Agent: 好的，让我先看看项目目录结构...
Agent: exec("ls -la") → 返回项目文件列表
Agent: exec("cat sales_channels.csv | head -20") → 返回CSV前20行

## Tool call/result pairs to summarize:
--- Tool Pair 1 ---
tool_call_id: tc_001
timestamp: 2026-08-02T14:05:00.000+08:00
Tool: exec
Params: {"command": "ls -la"}
Result: total 12\ndrwxr-xr-x  3 user  staff   96...

--- Tool Pair 2 ---
tool_call_id: tc_002
timestamp: 2026-08-02T14:10:00.000+08:00
Tool: exec [NEEDS_COMPRESS]
Params: {"command": "python3 -c 'import pandas as pd; df=pd.read_csv...'"}
Result: <截断数据分析结果>

... (共4对)

Summarize each pair into the JSON array format described.
```

LLM 输出（L1 摘要）：

```json
[
  {
    "tool_call": "exec: ls -la 查看项目根目录",
    "summary": "项目根目录包含 data/、src/、requirements.txt，确认为Python项目结构",
    "tool_call_id": "tc_001",
    "timestamp": "2026-08-02T14:05:00.000+08:00",
    "score": 8
  },
  {
    "tool_call": "exec: 运行Python脚本分析 sales_channels.csv 数据质量",
    "summary": "sales_channels数据包含3张表共12708行，数据完整无缺失值，适合用于看板数据源",
    "tool_call_id": "tc_002",
    "timestamp": "2026-08-02T14:10:00.000+08:00",
    "score": 6
  },
  ...
]
```

→ 写入 `offload-sess_abc.jsonl` 和 `refs/tc_001.md`、`refs/tc_002.md` 等

**② 检查 L2 触发条件**

- 此时 `node_id=null` 条目数 = 4 >= `l2NullThreshold=4` → **触发 L2**

LLM 输入（`buildL2UserPrompt`）：

```
## 近期对话历史：
用户: 帮我构建一个Web数据看板，展示公司的销售数据
Agent: 好的，让我先看看项目目录结构...

## 当前最新一轮：
Agent: exec("ls -la") → 项目根目录包含 data/、src/、requirements.txt

## MMD prefix: build-web-dashboard
## Current task label: build-web-dashboard

## Existing Mermaid content:
(empty — create new)

## New offload entries to incorporate:
1. [tc_001] exec: ls -la 查看项目根目录 → 确认为Python项目结构 (2026-08-02T14:05:00+08:00)
2. [tc_002] exec: 运行Python脚本分析 → 数据完整无缺失 (2026-08-02T14:10:00+08:00)
3. [tc_003] read: 读取 products.csv → 确认产品表结构 (2026-08-02T14:15:00+08:00)
4. [tc_004] exec: 数据聚合查询 → 得出各渠道销售额排名 (2026-08-02T14:20:00+08:00)

请根据系统指令生成/更新 Mermaid 流程图。
```

LLM 输出（L2 画布）：

```json
{
  "file_action": "write",
  "mmd_content": "```mermaid\n%%{ \"taskGoal\": \"构建Web销售数据看板\", \"progress\": 30, \"createdTime\": \"2026-08-02T14:30:00+08:00\", \"updatedTime\": \"2026-08-02T14:30:00+08:00\" }%%\nflowchart TD\n  build-web-dashboard-N1[\"数据探索: 理解数据源结构<br/>status: done<br/>summary: sales_channels含3表12708行，数据完整<br/>Timestamp: 2026-08-02T14:20:00+08:00\"]\n  build-web-dashboard-N2[\"编写前端组件: React + ECharts<br/>status: doing<br/>summary: 已确认技术栈，待编写代码<br/>Timestamp: 2026-08-02T14:30:00+08:00\"]\n  build-web-dashboard-N3[\"后端API: Flask数据接口<br/>status: todo<br/>summary: 待实现<br/>Timestamp: 2026-08-02T14:30:00+08:00\"]\n  build-web-dashboard-N1 --> build-web-dashboard-N2\n  build-web-dashboard-N2 --> build-web-dashboard-N3\n```",
  "node_mapping": {
    "tc_001": "build-web-dashboard-N1",
    "tc_002": "build-web-dashboard-N1",
    "tc_003": "build-web-dashboard-N1",
    "tc_004": "build-web-dashboard-N1"
  }
}
```

→ 写入 `mmds/build-web-dashboard.mmd`
→ 回填 `node_id`：所有条目的 `node_id` 从 `null` 变为 `"build-web-dashboard-N1"`

**③ P1 快速跳过**：估算 token ≈ 2000 << 100000 → 不触发 L3

---

### Day 1, 15:00 — 用户补充技术偏好

```
用户: 记得用 React + ECharts，后端用 Python Flask，数据库用 MySQL
```

**系统动作：**

**【Context Offload 侧】**

1. `before_agent_start` hook → L1.5 判定
   - LLM 输入包含当前 MMD（build-web-dashboard，progress 30%）
   - LLM 输出：`{"taskCompleted": false, "isLongTask": true, "isContinuation": true, "continuationMmdFile": "build-web-dashboard.mmd"}`
   - → 重激活已有 MMD（不创建新文件）

2. `before_prompt_build` hook → MMD 注入
   - 将 build-web-dashboard.mmd 内容注入到上下文窗口的 Focus 块

---

### Day 1, 16:00 — 大量工具调用后，Mild 压缩触发

经过 20+ 轮工具调用（读文档、写代码、运行测试），上下文使用达到 55%。

```
Agent (最后一次工具调用): write_file("src/App.jsx", "<React组件代码>")
```

**系统动作（`after_tool_call` hook）：**

```
1. tiktoken精确计算: 112000 / 200000 tokens = 56%
2. 触发 Mild 压缩（56% >= 50%）
3. compressByScoreCascade:
   ├─ 扫描最近 70% 消息 = 最近 14 轮
   ├─ 筛选非当前任务消息：tc_001 (score=8), tc_002 (score=6), tc_004 (score=7), ...
   ├─ 按 score 降序排列
   ├─ 取前 40% → tc_001(score=8), tc_004(score=7)
   ├─ 当前任务消息占比 = 82% >= 80% ✓
   └─ replaceWithSummary:
        tc_001 的 tool_result 替换为:
        "[已卸载的工具结果]
         工具: exec: ls -la 查看项目根目录
         摘要: 项目根目录包含 data/、src/、requirements.txt
         原文路径: refs/tc_001.md
         (原始结果已移出上下文窗口以节省token)"
```

**压缩后**：112000 → ~95000 tokens（节省约 15%）

---

### Day 1, 18:00 — Agent 完成任务，会话结束

```
Agent: 数据看板已构建完成！
       - 前端：React + ECharts，3个图表（折线/柱状/饼图）
       - 后端：Flask API，3个端点（/api/sales/summary, /api/sales/by_channel, /api/products）
       - 数据库：MySQL，已创建 sales_db
       - 启动方式：cd frontend && npm start | cd backend && python app.py
```

**系统动作（`agent_end` hook）：**

**【Memory Core 侧】**

**① L0 记录**
→ 整个会话的完整对话写入 `conversations/2026-08-02.jsonl`（约 48 条消息）

**② L1 提取（异步管道触发）**

`extractL1Memories()` 被调度：

```
输入：48条消息（前20条作为背景，后28条作为待提取）
上一个情境：(无)

LLM 输出：
[
  {
    "scene_name": "我（AI）在和张明做Web销售数据看板构建",
    "message_ids": ["msg_001"..."msg_048"],
    "memories": [
      {
        "content": "用户（张明）偏好使用 React + ECharts + Python Flask + MySQL 技术栈进行全栈Web开发",
        "type": "persona",
        "priority": 85,
        "source_message_ids": ["msg_005"],
        "metadata": {}
      },
      {
        "content": "用户（张明）在2026年8月2日下午要求构建一个展示公司销售数据的Web看板",
        "type": "episodic",
        "priority": 85,
        "source_message_ids": ["msg_001"],
        "metadata": {"activity_start_time": "2026-08-02T14:00:00+08:00"}
      },
      {
        "content": "用户（张明）在2026年8月2日下午完成了销售数据看板的构建，包含3个图表和3个API端点",
        "type": "episodic",
        "priority": 90,
        "source_message_ids": ["msg_048"],
        "metadata": {"activity_start_time": "2026-08-02T14:00:00+08:00", "activity_end_time": "2026-08-02T18:00:00+08:00"}
      },
      {
        "content": "用户（张明）与AI主要使用中文进行交流",
        "type": "instruction",
        "priority": 70,
        "source_message_ids": ["msg_001"],
        "metadata": {}
      }
    ]
  }
]
```

→ 去重：无已有记忆 → 全部 store
→ 写入：JSONL 文件 + VectorStore（embedding + 索引）

**③ L2 场景提取（L1 完成后延迟触发）**

输入：4 条 L1 记忆 + 空场景列表

LLM agent（沙箱化在 scene_blocks/ 中）：

```
当前场景数：0 < 15 → 可以 CREATE

LLM 操作：
write("Web数据看板开发.md", 
  "-----META-START-----\n
   created: 2026-08-02T18:30:00+08:00\n
   updated: 2026-08-02T18:30:00+08:00\n
   summary: 张明全栈Web数据看板开发，React+ECharts+Flask+MySQL技术栈\n
   heat: 1\n
   -----META-END-----\n\n
   ## User Core Traits\n
   张明是全栈Web开发者，偏好React+ECharts前端、Python Flask后端、MySQL数据库的技术栈组合...\n\n
   ## Core Narrative\n
   2026年8月2日下午，张明要求构建展示公司销售数据的Web看板。通过4小时开发，完成3个图表...")
```

→ 场景索引更新：1 个场景
→ 场景导航生成并追加到 persona.md 末尾

**④ L3 画像生成（场景提取后触发）**

```
模式：first（首次生成）
输入：1个场景块内容 + 空 persona

LLM 写入 persona.md：
# User Narrative Profile

> **Archetype**: A pragmatic full-stack developer who values clean, 
  working solutions over theoretical perfection.

> **Basic Information**
 - Name: 张明
 - Role: 技术负责人
 - Primary Language: 中文

> **Long-term Preferences**
 - 技术栈偏好：React + ECharts + Python Flask + MySQL
 - 沟通语言：中文
 - ...

## 📖 Chapter 1: Context & Current State
张明是公司技术负责人，最近在构建内部数据看板系统...

## 🤖 Chapter 3: Interaction & Cognitive Protocol
### 3.1 How to Speak
- 使用中文
- 技术细节可以深入，但结论要简洁
### 3.2 How to Think
- 先探索后构建（探索数据→设计方案→编码实现）
...
```

---

### Day 2, 09:00 — 用户开启新会话

```
用户: 帮我给昨天的数据看板加上用户管理模块，有登录、权限、操作日志
```

**系统动作：**

**【Context Offload 侧】**

1. `before_agent_start` hook → L1.5 判定
   - 新会话，无 currentMmd
   - 扫描 availableMmds：
     ```
     - build-web-dashboard.mmd
       taskGoal: 构建Web销售数据看板
       progress: 7/7 done, 0 doing, 0 todo
       lastUpdated: 2026-08-01T18:30:00+08:00
     ```
   - LLM 判定：taskCompleted=true（所有节点done）且 isLongTask=true → 新任务
   - isContinuation=false（新任务是"用户管理"，不是看板的延续）
   - newTaskLabel = "user-management-module"
   - → 创建新 MMD `mmds/user-management-module.mmd`（空文件）

**【Memory Core 侧】**

2. `before_prompt_build` hook → auto-recall

```
query = "帮我给昨天的数据看板加上用户管理模块，有登录、权限、操作日志"

搜索策略：hybrid (FTS5 BM25 + Vector + RRF)

FTS5 匹配：            Vector 匹配（cosine）：
- "数据看板" (score高)    - "用户管理模块" (0.87)
- "登录" (score中)        - "权限" (0.82)
- "Web看板" (score中)     - "操作日志" (0.79)
                          - "Flask" (0.71)
                          - "全栈Web开发" (0.68)

RRF 融合 (k=60)：
1. rec_003: "用户（张明）在2026年8月2日下午完成了销售数据看板的构建" (RRF: 0.0521)
2. rec_001: "用户（张明）偏好使用 React+ECharts+Python Flask+MySQL 技术栈" (RRF: 0.0487)
3. rec_002: "用户（张明）在2026年8月2日下午要求构建展示公司销售数据的Web看板" (RRF: 0.0412)
4. rec_004: "用户（张明）与AI主要使用中文进行交流" (RRF: 0.0331)

applyRecallBudget(maxItems=5, maxChars=2000):
→ 保留前4条
```

**注入到 LLM 上下文窗口：**

```
=== prependContext（注入到用户消息前）===
<relevant-memories>
- [episodic] 用户（张明）在2026年8月2日下午完成了销售数据看板的构建，包含3个图表和3个API端点
- [persona] 用户（张明）偏好使用 React+ECharts+Python Flask+MySQL 技术栈进行全栈Web开发
- [episodic] 用户（张明）在2026年8月2日下午要求构建展示公司销售数据的Web看板
- [instruction] 用户（张明）与AI主要使用中文进行交流
</relevant-memories>

<memory-tools-guide>
## 记忆工具调用指南
当上方注入的记忆片段不足以回答用户问题时，可主动调用：
- tdai_memory_search：搜索结构化记忆
- tdai_conversation_search：搜索原始对话
- read_file（Scene Navigation中的路径）：获取场景完整画像
</memory-tools-guide>

=== appendSystemContext（注入到系统提示后）===
<persona>
# User Narrative Profile
> **Archetype**: A pragmatic full-stack developer who values clean, working solutions...
> **Basic Information**: 张明, 技术负责人, 中文
> **Long-term Preferences**: React+ECharts+Python Flask+MySQL, 中文沟通
...
</persona>

<scene-navigation>
## 可用场景
- Web数据看板开发: 张明全栈Web数据看板开发，React+ECharts+Flask+MySQL技术栈
  路径: scene_blocks/Web数据看板开发.md
</scene-navigation>
```

**Agent 看到的效果：**

Agent 在没有任何用户告知的情况下，已经知道：
1. 用户叫张明，习惯用中文
2. "昨天的数据看板" = 使用 React+ECharts+Flask+MySQL 构建的销售数据看板
3. 有 3 个图表和 3 个 API 端点
4. 代码在 frontend/ 和 backend/ 目录
5. 张明是全栈开发者，喜欢实用主义方案

于是 Agent 的回复：

```
好的张明，我来给销售数据看板添加用户管理模块。

根据昨天的架构（React + Flask + MySQL），我计划：
1. 后端新增用户表、权限表、操作日志表
2. Flask 新增 /api/auth/login, /api/users, /api/logs 端点
3. 前端新增登录页、用户管理页、操作日志页

让我从后端数据库设计开始...
```

**这就是记忆系统带来的质变**——用户只需要说"给昨天那个加个功能"，Agent 就能无缝接续，不需要重复解释技术栈、项目结构、个人偏好。

---

### Day 2, 11:00 — 用户管理模块完成

```
Agent: 用户管理模块已完成！
       - 数据库：users, roles, permissions, operation_logs 4张新表
       - API：/api/auth/login (JWT)，/api/users (CRUD)，/api/logs (分页查询)
       - 前端：LoginPage, UserManagement, OperationLog 3个页面
       - 数据看板现已支持登录后才可访问
```

**系统动作（`agent_end` hook）：**

**① L0 记录** → `conversations/2026-08-03.jsonl`

**② L1 提取**（异步）：

```
场景：延续 "我（AI）在和张明做Web销售数据看板构建" 还是新场景？
→ 用户管理模块是数据看板的扩展 → 延续同一场景

LLM 提取：
1. [episodic] 用户（张明）在2026年8月3日上午为数据看板添加了用户管理模块
2. [episodic] 用户管理模块包含JWT登录、用户CRUD、操作日志
3. [persona] 用户（张明）关注系统安全性和可审计性
```

去重：
- "偏好使用React+ECharts+Flask+MySQL" → 与已有 rec_001 merge，强化确证
- "关注系统安全性和可审计性" → 新信息 → store

**③ L2 场景提取**（增量）：

```
当前场景：Web数据看板开发.md (heat=1)

LLM 操作：read("Web数据看板开发.md") → 获取现有内容
         → 整合用户管理模块信息
         → write("Web数据看板开发.md", 更新后内容)
         → heat: 1 + 1 = 2
```

场景文件更新后：

```markdown
-----META-START-----
created: 2026-08-02T18:30:00+08:00
updated: 2026-08-03T11:00:00+08:00
summary: 张明全栈Web数据看板开发+用户管理模块
heat: 2
-----META-END-----

## User Core Traits
张明是全栈Web开发者，偏好React+ECharts+Flask+MySQL技术栈。
关注系统安全性和可审计性——在数据看板项目中主动要求添加登录、权限和操作日志功能。

## Core Narrative
2026年8月2日下午，张明要求构建展示公司销售数据的Web看板。
通过4小时开发完成3图表+3API端点。次日（8月3日）上午，张明要求
扩展用户管理模块（JWT登录+RBAC权限+操作审计日志）...
```

**④ L3 画像更新**（增量）：

LLM 基于更新的场景块 + 已有 persona，执行四层扫描：
- Layer 1（基础锚点）：无变化
- Layer 2（兴趣图谱）：新增"安全工程"兴趣点
- Layer 3（交互协议）：无变化
- Layer 4（认知内核）：新增特质标签 `SecurityConscious`, `IterativeBuilder`

→ 使用 `edit` 工具增量更新 persona.md

---

### 汇总：两天对话中记忆系统的全程轨迹

```mermaid
flowchart TB
  subgraph D1["Day 1 · 数据看板构建"]
    D1_U1["14:00 用户: 构建数据看板"]
    D1_L15_1["L1.5: 新长任务 → 创建MMD"]
    D1_TOOLS["4轮工具调用 → 触发L1摘要+L2画布"]
    D1_U2["15:00 用户: 技术偏好"]
    D1_L15_2["L1.5: 任务延续 → 重激活MMD"]
    D1_MILD["16:00 Mild压缩 → 替换2条旧tool_result"]
    D1_DONE["18:00 完成"]
    D1_L0["L0: 48条消息写入JSONL"]
    D1_L1["L1: 提取4条结构化记忆"]
    D1_L2["L2: 创建Web数据看板开发场景块"]
    D1_L3["L3: 首次生成persona.md"]
  end

  subgraph D2["Day 2 · 用户管理模块"]
    D2_U1["09:00 用户: 加用户管理"]
    D2_L15["L1.5: 新长任务 → 创建新MMD"]
    D2_RECALL["AutoRecall: 召回4条相关记忆"]
    D2_INJECT["注入: persona+场景导航+记忆"]
    D2_AWARE["Agent已知: 张明/中文/React+Flask/看板结构"]
    D2_DONE["11:00 完成"]
    D2_L1["L1: 提取3条新记忆 + merge/去重"]
    D2_L2["L2: 增量更新场景块(heat:1→2)"]
    D2_L3["L3: 增量更新画像(新增SecurityConscious)"]
  end

  D1_U1 --> D1_L15_1 --> D1_TOOLS --> D1_U2 --> D1_L15_2 --> D1_MILD --> D1_DONE
  D1_DONE --> D1_L0 --> D1_L1 --> D1_L2 --> D1_L3
  D1_L3 --> D2_U1
  D2_U1 --> D2_L15 --> D2_RECALL --> D2_INJECT --> D2_AWARE --> D2_DONE
  D2_DONE --> D2_L1 --> D2_L2 --> D2_L3
```

---

## 附录 B：关键配置参数速查

| 参数 | 默认值 | 位置 | 说明 |
|---|---|---|---|
| `forceTriggerThreshold` | 4 | `PluginConfig` | pending ToolPair >= 4 触发 L1 |
| `maxPairsPerBatch` | 20 | `PluginConfig` | L1 每批最多处理 20 对 |
| `l2NullThreshold` | 4 | `PluginConfig` | node_id=null 条目 >= 4 触发 L2 |
| `l2TimeoutSeconds` | 300 (5分钟) | `PluginConfig` | L2 最大间隔 |
| `l2WaitRetrySeconds` | 120 | `PluginConfig` | node_id="wait" 重试间隔 |
| `mildOffloadRatio` | 0.5 (50%) | `PluginConfig` | Mild 压缩触发线 |
| `mildOffloadScanRatio` | 0.7 (70%) | `PluginConfig` | Mild 扫描范围 |
| `mildScoreTopRatio` | 0.4 (40%) | `PluginConfig` | Mild 优先替换比例 |
| `mildCurrentTaskRatio` | 0.8 (80%) | `PluginConfig` | Mild 前置条件 |
| `aggressiveCompressRatio` | 0.85 (85%) | `PluginConfig` | Aggressive 触发线 |
| `aggressiveDeleteRatio` | 0.4 (40%) | `PluginConfig` | Aggressive 删除比例 |
| `emergencyCompressRatio` | 0.95 (95%) | `PluginConfig` | Emergency 触发线 |
| `emergencyTargetRatio` | 0.6 (60%) | `PluginConfig` | Emergency 目标 |
| `mmdMaxTokenRatio` | 0.2 (20%) | `PluginConfig` | MMD 最大占比 |
| `defaultContextWindow` | 200000 | `PluginConfig` | 默认上下文窗口 |
| `defaultSystemOverheadRatio` | 0.12 (12%) | `PluginConfig` | 系统 prompt 开销估算 |
| `temperature` | 0.2 | `PluginConfig` | 内务 LLM 温度 |
| `maxScenes` | 15 | SceneExtractor | L2 场景数量上限 |
| `recall.maxItems` | 配置 | `MemoryTdaiConfig` | Recall 条目数约束 |
| `recall.maxChars` | 配置 | `MemoryTdaiConfig` | Recall 字符数约束 |
| `recall.timeoutMs` | 5000 | `MemoryTdaiConfig` | Recall 超时（不阻塞用户） |
| `recall.maxChars` | 配置 | `MemoryTdaiConfig` | Recall 字符数约束 |
| `recall.timeoutMs` | 5000 | `MemoryTdaiConfig` | Recall 超时（不阻塞用户） |
| `recall.strategy` | "hybrid" | `MemoryTdaiConfig` | 检索策略（hybrid/embedding/fts） |

---

---

## §15. 关键场景推演：任务中断 → "继续执行"

> 这是记忆系统最硬核的考验——**Agent 执行到一半会话断了，新会话里用户只说"继续执行"，Agent 能不能接上？**
>
> 答案：**能，但精度分两层**——MMD 画布提供粗粒度导航（"知道做到哪了"），Memory Core 提供辅助记忆，而上一次会话的精确工具结果需要 Agent 主动检索。

### E.1 场景设定

- **用户**：张明，正在通过 Agent 给数据看板加用户管理模块
- **会话 1**（`sess_20260803_0900`）：9:00 开始，Agent 执行用户管理模块。N1（数据库设计）done、N2（JWT 认证）done、N3（后端 API）写到一半——login 端点好了，`/api/users` 和 `/api/logs` 还没写——会话意外断开
- **会话 2**：9:30 张明重新打开，只说 **"继续执行"**
- **前提**：会话 1 的 `agent_end` 已触发，pipeline 已完成 L0→L1→L2→L3

### E.2 会话 1 中断时的磁盘快照

#### Context Offload（agent 级共享）

```
.memory/context-offload/crispix/
├── state.json                          ← 跨 session 持久化
│   {
│     "activeMmdFile": "user-management-module.mmd",
│     "activeMmdId": "user-management-module",
│     "mmdCounter": 2,
│     "lastSessionKey": "sess_20260803_0900",
│     "lastOffloadedToolCallId": "tc_015",
│     "lastL2TriggerTime": "2026-08-03T09:15:00+08:00"
│   }
│
├── mmds/                               ← 跨 session 共享 ★核心资产★
│   ├── user-management-module.mmd      ← 2 done / 1 doing / 2 todo
│   └── build-web-dashboard.mmd         ← 7/7 done（历史任务）
│
├── offload-sess_20260803_0900.jsonl    ← 会话1专属（15条摘要）
│   {"node_id":"um-N1","tool_call":"exec: ls查看项目",         "summary":"...","tool_call_id":"tc_001","result_ref":"refs/tc_001.md",...}
│   {"node_id":"um-N1","tool_call":"exec: 创建users表SQL",     "summary":"...","tool_call_id":"tc_002",...}
│   ...
│   {"node_id":"um-N3","tool_call":"write_file: app.py login端点","summary":"已添加/api/auth/login路由...","tool_call_id":"tc_015","result_ref":"refs/tc_015.md",...}
│
└── refs/
    ├── tc_001.md  ← exec("ls") 完整输出
    ├── tc_002.md  ← SQL 执行结果
    ...
    └── tc_015.md  ← app.py 写入时的完整内容
```

#### Memory Core（userId 级共享）

```
.memory/memory-tdai/
├── memory.db                            ← L1 记忆表（pid=张明）
│   rec_004: [episodic] 用户在2026-08-03上午开始为用户看板添加用户管理模块
│   rec_005: [persona] 用户使用JWT进行身份认证
│   rec_001: [persona] 用户偏好React+ECharts+Flask+MySQL技术栈
│   rec_002: [episodic] 用户在2026-08-02下午完成了销售数据看板构建
│   rec_003: [episodic] 看板包含3图表+3API端点
│
├── persona.md
│   > Archetype: A pragmatic full-stack developer
│   > Tech: React+ECharts+Flask+MySQL, 中文沟通
│   > Traits: SecurityConscious, IterativeBuilder
│
├── scene_blocks/
│   └── Web数据看板开发.md  ← heat=2，含用户管理模块信息
│
└── .metadata/checkpoint.json
```

#### 中断时 MMD 文件内容

```mermaid
flowchart TD
  um-N1["数据库设计: 4张表(users/roles/permissions/logs)<br/>status: done<br/>summary: 已创建在MySQL sales_db, schema: id/username/password_hash/role_id/created_at<br/>Timestamp: 2026-08-03T09:05:00+08:00"]
  um-N2["后端认证: JWT登录+token验证中间件<br/>status: done<br/>summary: /api/auth/login返回access_token, verify_token装饰器通过<br/>Timestamp: 2026-08-03T09:12:00+08:00"]
  um-N3["后端API: 用户CRUD+操作日志<br/>status: doing<br/>summary: login端点已完成, /api/users(GET/POST/PUT/DELETE)和 /api/logs(GET)待实现<br/>Timestamp: 2026-08-03T09:18:00+08:00"]
  um-N4["前端页面: LoginPage+UserMgmt+OpLog<br/>status: todo<br/>summary: 待实现<br/>Timestamp: 2026-08-03T09:18:00+08:00"]
  um-N5["集成测试: 端到端验证<br/>status: todo<br/>summary: 待执行<br/>Timestamp: 2026-08-03T09:18:00+08:00"]
  um-N1 --> um-N2 --> um-N3 --> um-N4 --> um-N5
```

### E.3 会话 2 完整执行流程

#### 阶段 1: before_agent_start — L1.5 判定

**LLM 输入**（`buildL15UserPrompt`）：

```
## 1. 最近的对话上下文 (Recent 6 messages):
[user] 继续执行

## 2. 当前挂载的任务图 (Active Mermaid):
(空 — 新会话，无当前活跃 MMD)

## 3. 历史可用的任务图 (Available Mermaid task files):
- user-management-module.mmd
  path: mmds/user-management-module.mmd
  taskGoal: 为数据看板添加用户管理模块（登录/权限/操作日志）
  progress: 2/5 done, 1 doing, 2 todo
  lastUpdated: 2026-08-03T09:18:00+08:00

- build-web-dashboard.mmd
  path: mmds/build-web-dashboard.mmd
  taskGoal: 构建Web销售数据看板
  progress: 7/7 done, 0 doing, 0 todo
  lastUpdated: 2026-08-02T18:30:00+08:00
```

**L1.5 LLM 输出**：

```json
{
  "taskCompleted": false,
  "isLongTask": true,
  "isContinuation": true,
  "continuationMmdFile": "user-management-module.mmd",
  "newTaskLabel": null
}
```

> 判定逻辑：用户说"继续执行" → 扫描 availableMmds → 发现一个未完成长任务（2 done / 1 doing / 2 todo）→ `isContinuation=true` → 重激活 `user-management-module.mmd`。`build-web-dashboard.mmd` 已全部 done → 不匹配。

**系统动作**：
- 设置 `state.json.activeMmdFile = "user-management-module.mmd"`
- 不创建新 MMD 文件，不修改 mmdCounter

---

#### 阶段 2: before_prompt_build — 上下文组装

**① auto-recall 检索**

```
query: "继续执行"
searchHybrid → 结果:
1. rec_004 [episodic] "用户开始为用户看板添加用户管理模块：JWT登录+用户CRUD+权限管理+操作日志"
   (RRF: 0.041) — "用户管理"匹配关键词 + "继续执行"语义关联
2. rec_001 [persona] "用户偏好React+ECharts+Python Flask+MySQL"
   (RRF: 0.035) — "Flask"匹配语义
3. rec_002 [episodic] "用户完成了销售数据看板的构建，包含3个图表和3个API端点"
   (RRF: 0.028) — "数据看板"关键词匹配
```

→ 但"继续执行"作为查询词太通用，召回质量一般。**真正的核心信息来自 MMD 画布，不是 recall。**

**② 最终注入到 LLM 窗口的三段内容**

- **prependContext**（注入到用户消息前）：3 条 recall 记忆 + memory-tools-guide
- **appendSystemContext**（注入到系统 prompt 后）：persona.md + scene-navigation
- **Focus 块**（MMD 注入）：完整的 `user-management-module.mmd` 画布

---

#### 阶段 3: Agent 的实际行为

Agent 看到 MMD 后，清楚地知道：

| 节点 | 状态 | 它知道什么 |
|---|---|---|
| um-N1 数据库设计 | ✅ done | 4 张表已在 MySQL sales_db 中创建 |
| um-N2 JWT 认证 | ✅ done | `/api/auth/login` 已返回 access_token |
| um-N3 后端 API | 🔄 **doing** | login 端点已写，`/api/users` 和 `/api/logs` **还没写** ← 断点 |
| um-N4 前端页面 | ⏳ todo | 尚未开始 |
| um-N5 集成测试 | ⏳ todo | 尚未开始 |

**Agent 的第一个动作**——不是问"你要我做什么"，而是**直接定位断点**：

```
Agent: 我看到用户管理模块上次中断在 N3（后端API）。

login 端点已经完成，但 /api/users（CRUD）和 /api/logs（分页查询）
还没实现。让我从断点处继续。

Agent: read_file("backend/app.py")
```

**`read_file` 返回**：

```python
# app.py — 当前状态（上次 tc_015 write_file 写入的内容）
from flask import Flask, request, jsonify
import jwt, datetime, bcrypt
from models import User, Role, OperationLog

app = Flask(__name__)
app.config['SECRET_KEY'] = 'your-secret-key'

def verify_token(f):
    @wraps(f)
    def decorated(*args, **kwargs):
        token = request.headers.get('Authorization', '').replace('Bearer ', '')
        try:
            payload = jwt.decode(token, app.config['SECRET_KEY'], algorithms=['HS256'])
            request.current_user_id = payload['user_id']
        except jwt.ExpiredSignatureError:
            return jsonify({'error': 'Token expired'}), 401
        return f(*args, **kwargs)
    return decorated

@app.route('/api/auth/login', methods=['POST'])
def login():
    data = request.get_json()
    user = User.query.filter_by(username=data['username']).first()
    if user and bcrypt.checkpw(data['password'].encode(), user.password_hash):
        token = jwt.encode({
            'user_id': user.id,
            'exp': datetime.datetime.utcnow() + datetime.timedelta(hours=24)
        }, app.config['SECRET_KEY'], algorithm='HS256')
        return jsonify({'token': token})
    return jsonify({'error': 'Invalid credentials'}), 401

# ⚠️ 以下端点尚未实现 /api/users /api/logs
```

**Agent 继续执行**：

```
Agent: login 端点和 verify_token 中间件已经就绪。现在补充 /api/users 和 /api/logs。

Agent: edit("backend/app.py",
  old="# ⚠️ 以下端点尚未实现 /api/users /api/logs",
  new="""
@app.route('/api/users', methods=['GET'])
@verify_token
def list_users():
    page = request.args.get('page', 1, type=int)
    users = User.query.paginate(page=page, per_page=20)
    return jsonify({'users': [u.to_dict() for u in users.items], 'total': users.total})

@app.route('/api/users', methods=['POST'])
@verify_token
def create_user():
    ...

@app.route('/api/logs', methods=['GET'])
@verify_token
def list_logs():
    page = request.args.get('page', 1, type=int)
    logs = OperationLog.query.order_by(OperationLog.created_at.desc()).paginate(page=page, per_page=50)
    return jsonify({'logs': [l.to_dict() for l in logs.items], 'total': logs.total})
""")
```

→ `after_tool_call` hook 触发：ToolPair 缓冲 → 检查 L2 触发（node_id=null 条目累积）→ 更新 MMD

**N3 完成后 L2 更新 MMD**：

```mermaid
flowchart TD
  um-N1["数据库设计: ...<br/>status: done<br/>..."]
  um-N2["后端认证: ...<br/>status: done<br/>..."]
  um-N3["后端API: 用户CRUD+操作日志<br/>status: done<br/>summary: /api/users(GET/POST/PUT/DELETE) /api/logs(GET) 全部实现<br/>Timestamp: 2026-08-03T09:45:00+08:00"]
  um-N4["前端页面: LoginPage+UserMgmt+OpLog<br/>status: doing<br/>summary: 后端API就绪，开始前端开发<br/>Timestamp: 2026-08-03T09:45:00+08:00"]
  um-N5["集成测试: 端到端验证<br/>status: todo<br/>summary: 待执行<br/>Timestamp: 2026-08-03T09:45:00+08:00"]
  um-N1 --> um-N2 --> um-N3 --> um-N4 --> um-N5
```

→ Agent 无缝进入 N4（前端页面）→ N5（集成测试）→ 完成

---

### E.4 精度分析：Agent 到底拿到了什么？

```mermaid
flowchart LR
  subgraph AUTO["自动注入：Agent 无需主动检索"]
    A1["🎯 MMD 画布<br/>2 done / 1 doing / 2 todo<br/>每节点 ≤150字摘要<br/>token≈500"]
    A2["📋 auto-recall 记忆<br/>3条结构化事实<br/>token≈300"]
    A3["👤 persona 画像<br/>用户长期特征<br/>token≈500"]
    A4["📂 scene-navigation<br/>场景文件索引<br/>token≈200"]
  end

  subgraph MANUAL["需 Agent 主动检索"]
    M1["offload-{旧session}.jsonl<br/>15条工具调用摘要"]
    M2["refs/tc_015.md 等原文<br/>完整工具输出"]
    M3["conversations/2026-08-03.jsonl<br/>完整原始对话"]
  end

  AUTO -->|"够用：知道断点在哪"| DECISION["Agent 决策链:<br/>1. 看到 N3 doing→定位断点<br/>2. read_file(app.py)→补代码细节<br/>3. 续写→完成 N3→N4→N5"]
  MANUAL -->|"需要时主动调用"| DECISION
```

### E.5 三种"继续"场景的效果对比

| 场景 | MMD 提供 | auto-recall 提供 | Agent 额外操作 |
|---|---|---|---|
| **"继续执行"**（同任务中断） | 精确到节点级的进度 + 每节点 150 字摘要 + 节点间依赖关系 | 任务目标 + 技术栈偏好（粗粒度） | `read_file` 1 次（读当前代码状态）→ 直接续写 |
| **"给看板加个导出功能"**（同项目新任务） | 能看到历史任务的结构和结论，但不直接匹配新任务 | persona + 场景导航 + 看板架构记忆 | 正常开发流程，但因为有 persona 和场景导航，不需要重述技术栈 |
| **"上次那个 login 用的什么加密"**（精确回忆） | MMD 摘要里有"JWT+bcrypt"，但可能不够详细 | 如果有匹配的 episodic 记忆有帮助 | 调用 `tdai_conversation_search("bcrypt")` 或 `read_file("refs/tc_XXX.md")` |

### E.6 设计取舍：导航 vs 复现

**MMD 是"导航仪"，不是"行车记录仪"**。它告诉你：
- 做到了哪个节点（粗粒度进度）
- 每个节点做了什么（150 字摘要）
- 接下来该做什么（todo 节点列表）

但它**不提供**：
- 上次会话的完整对话上下文（Agent 不记得"你刚才说用 bcrypt 而不是 argon2"）
- 每个工具调用的精确输入输出（需要主动读 refs/jsonl）
- 代码的当前完整状态（需要 `read_file`）

**这是刻意为之**——如果每次"继续执行"都注入完整的 offload jsonl + refs 原文，token 开销将等于把整个旧会话重新塞进上下文，完全违背 Context Offload 的初衷。系统选择了 **~500 token 导航 + 按需检索** 的高效折中。

**一个值得改进的点**：当前 L1 提取的 episodic 记忆粒度较粗（"用户在给数据看板添加用户管理模块"），如果能在 `agent_end` 时额外提取一条"中断点总结"写入 L1——类似 `"用户在 N3（后端API）节点中断：login 端点已完成，/api/users 和 /api/logs 待实现，当前文件 app.py 约 80 行"`——那么"继续执行"时 auto-recall 就能直接召回断点细节，Agent 连那一次 `read_file` 都省了。这对应 misaka 提出的 **G7 工程目标——"任务怎么恢复：node_id / result_ref / checkpoint"**——目前 node_id 在 offload 层已有，但 memory 层尚未充分利用。

---

# 第七篇：落地评估

> 场景推演验证了"怎么做"，本篇回答"能做到什么程度"——与源码（95 个 TS 文件）和 README 交叉验证后的诚实回答。

---

## §17. 文档覆盖度评估

### F.1 已充分覆盖的部分（可直接落地）

| 模块 | 覆盖深度 | 落地把握 |
|---|---|---|
| **Context Offload 三级压缩** | 触发阈值、算法逻辑、参数默认值、Prompt 全文 | ⭐⭐⭐⭐⭐ 可直接实现 |
| **L1 三形态（refs/jsonl/mmd）** | 数据结构、写入流程、score 语义 | ⭐⭐⭐⭐⭐ |
| **L1.5 TaskBoundary** | Prompt 全文、四维判定、MMD 管理逻辑 | ⭐⭐⭐⭐⭐ |
| **L2 CanvasBuilder** | 触发条件、Mermaid 生成、node_id 回填、Prompt 全文 | ⭐⭐⭐⭐⭐ |
| **MMD 注入设计** | 注入格式、插入位置算法、三段式窗口 | ⭐⭐⭐⭐ |
| **L0-L3 蒸馏金字塔** | 层级跃迁逻辑、触发策略、核心模块对应 | ⭐⭐⭐⭐⭐ |
| **L1 三类记忆提取** | System Prompt 全文、去重 Prompt 全文、输出格式 | ⭐⭐⭐⭐⭐ |
| **混合检索（BM25+Vector+RRF）** | 三种策略降级路径、RRF 算法公式、budget 约束 | ⭐⭐⭐⭐⭐ |
| **存储布局** | 磁盘目录结构、JSONL+VectorStore 双写、四级防御层 | ⭐⭐⭐⭐⭐ |
| **实验数据** | 五大 Benchmark + 消融实验 + 内务 LLM 对比 | ⭐⭐⭐⭐⭐ |
| **工程亮点** | 原子捕获、Split-State Checkpoint、沙箱化 Agent | ⭐⭐⭐⭐ |

### F.2 有覆盖但不完整（需补实现细节）

| 模块 | 文档说了什么 | 遗漏了什么 | 影响 |
|---|---|---|---|
| **L3 Compressor 三级算法** | 策略描述 + 伪代码 | 缺少 `compressByScoreCascade` 的具体排序和替换逻辑、`_lastAggressiveBoundary` 的 O(1) head-delete 实现、`replaceWithSummary` 的消息标记机制（`_offloaded` flag 触发 token 缓存失效） | 中等 — 可推导，但容易写出低效实现 |
| **auto-recall 召回** | 检索策略 + 注入格式 | 缺少 `CleanContextRunner` 的隔离机制（如何创建临时 session 文件、替换 system prompt、禁用 tools 定义）——这是**关键实现**，否则记忆提取 LLM 调用会污染主 Agent 的对话历史 | **高** — 不做隔离会导致上下文泄漏 |
| **Pipeline 调度器** | 触发策略（idle/threshold/warmup） | 缺少 warm-up 的具体实现（1→2→4→8→…→N 的状态机）、L2 downward-only timer 的双边界保证（maxInterval 上限 + minInterval 下限 + 冷会话豁免）、`flushSession` vs `destroy` 的语义差异 | **高** — pipeline 调度是系统的心脏，错一步就全乱 |
| **Embedding 服务** | 提到本地 embeddinggemma-300m | 缺少批处理（MAX_BATCH_SIZE=256）、指数退避重试（3次, 500ms×attempt）、4xx 不重试规则、本地模型后台 warmup、L2 归一化（sanitizeAndNormalize） | 中等 — API 兼容层不算难，但性能调优需要 |
| **L3 画像生成** | Persona Prompt 约束 | 缺少 persona update signal（`[PERSONA_UPDATE_REQUEST]`）的触发机制、增量编辑 vs 全量重写的决策逻辑 | 中等 |

### F.3 完全遗漏的关键机制（需从零实现）

以下机制在文档中**未被覆盖**，但在源码中占显著份量，缺失会直接影响系统可靠性：

#### 🔴 P0：CleanContextRunner — 隔离 LLM 执行环境（566 行源码）

**为什么关键**：每次 L1 提取、L2 场景构建、L3 画像生成，都是调用 LLM。如果这些"内务 LLM"的调用混入主 Agent 的对话历史，会出现灾难性问题——Agent 会把记忆提取的内部对话当成真实上下文。

**隔离策略**：
```
1. 空白会话历史 — mkdtemp + 唯一 taskId 创建临时 session.json
2. 独立系统 prompt — systemPromptOverride 替换 OpenClaw 默认身份提示，
   节省约 5000 tokens（不加载 persona、tools 定义）
3. 禁用工具 — enableTools=false（仅提取场景需要 read/write/edit 时才放开）
4. 空白工作区 — 稳定空目录，确保 bootstrap/skills 扫描找不到内容
5. 模型解析优先级 — modelRef > provider+model > 宿主默认模型
```

**如果不做隔离会怎样**：记忆提取的 system prompt（"你是情境切分与记忆提取专家"）会混入主 Agent 的对话，导致 Agent 行为错乱。

#### 🔴 P0：Pipeline 错误恢复（pipeline-manager.ts 中的关键逻辑）

| 场景 | 恢复机制 | 不做会怎样 |
|---|---|---|
| L1 提取超时/失败 | 消息放回缓冲区，30s 后重试，最多 5 次 | 记忆永久丢失 |
| L2 场景提取失败 | 重新 arm maxInterval 定时器 | 场景块永远不更新 |
| destroy 时 pipeline 未完成 | 2s 超时保护，未完成工作通过 checkpoint 持久化；下次 start 时 `recoverPendingSessions()` 恢复 | 数据丢失 + 状态不一致 |
| L3 并发请求 | `l3Running` 锁 + `l3Pending` 去重标记，完成后自动重入队 | 重复生成画像 |

#### 🔴 P0：Pipeline Warm-up 策略

新会话的 L1 处理不是每次 N 轮触发一次，而是**渐进式加速**：

```
稳态：everyNConversations = 默认值（如 5）
Warm-up 路径：
  第1次 notify → 立即触发（warmup=1）→ 成功 → warmup=2
  第2次 notify → 跳过（warmup=2, count=1 < 2）
  第3次 notify → 触发（count=2 >= 2）→ 成功 → warmup=4
  ... → warmup=8 → warmup=16 → ... → 到达 everyNConversations → warmup=0（毕业）
```

**为什么需要**：新会话的早期互动包含最重要的上下文（用户需求、技术选型、项目命名），频繁提取确保这些信息被捕获。随会话成熟，增量信息递减，降低频率。

#### 🔴 P0：会话 GC 与生命周期管理

```
触发：每 50 次 notifyConversation 检查一次
清理条件（三者全部满足）：
  1. 非活跃时间 > sessionActiveWindowMs × 3（默认 30min × 3 = 90min）
  2. L1/L2 没有排队或运行中的任务
  3. 消息缓冲区为空
清理操作：取消所有定时器，从 4 个 Map 中移除
恢复：被 GC 的会话可通过 checkpoint 在下次 notifyConversation 时完全恢复
```

**不做会怎样**：长时间运行的 Agent 进程内存泄漏，map 中积累数千个冷会话的定时器和缓冲区。

#### 🟡 P1：数据回收器（Reclaimer，488 行源码）

5 步清理，每步独立 try/catch：

| 步骤 | 目标 | 保护措施 |
|---|---|---|
| 1 | 过期 JSONL（`offload-*.jsonl`） | mtime < cutoff，删除后同步 sessions-registry |
| 2 | 孤立 ref MD（`refs/*.md`） | 先构建引用集合，失败回退到纯 mtime |
| 3 | 过期 MMD（`mmds/*.mmd`） | **保护活跃 MMD**（读 state.json），保底保留 15 个 |
| 4 | 调试日志（`*.log`） | 总大小超 `logMaxSizeMb` 时截断 |
| 5 | sessions-registry 过期条目 | 原子写入（tmp + rename） |

**关键门槛**：`retentionDays < 3` 时**整个回收流程禁用**，防止误删。

**不做会怎样**：磁盘无限膨胀。一个活跃项目每天的 offload jsonl + refs 可达数百 MB。

#### 🟡 P1：MMD 注入保护规则（mmd-injector.ts，375 行源码）

两条容易被忽略的关键规则：

1. **不拆散 tool_call/tool_result 对**：`findActiveMmdInsertionPoint()` 检查插入点是否落在 `tool_use → tool_result` 之间，如果是则向后退过整个 tool pair。**不保护的话，Agent 看到 tool_result 但看不到对应的 tool_call，会认为 LLM 产生了幻觉。**

2. **L1.5 门控**：当 `waitForL15=true` 且 L1.5 未完成时，**跳过所有 MMD 注入**。防止在新任务判定完成前注入错误的 MMD。

#### 🟡 P1：可观测性（Opik Tracer，374 行源码）

```
traceOffloadDecision  — 每次 offload 决策（stage/layer/triggerSource）
traceMessagesSnapshot  — 完整消息快照（含 _mmdContextMessage/_offloaded 标记）
traceOffloadModelIo    — LLM I/O 跟踪（含 duration buckets: <1s/1-5s/5-15s/15-30s/>30s）
```

**不做会怎样**：出问题时无从调试。用户反馈"记忆系统不工作"，你不知道是提取失败、召回失败、还是压缩过度。

#### 🟡 P1：Checkpoint Split-State 设计的完整实现

文档提到了概念，但缺少实现细节：

```
checkpoint.json：
{
  "runner_states": {          ← CheckpointManager 管理（L0 cursor, L1 cursor, scene name）
    "sess_abc": {
      "l0MessageCursor": "2026-08-03T09:18:00+08:00",
      "l1ExtractionCursor": "2026-08-03T09:15:00+08:00",
      "lastSceneName": "我（AI）在和张明做Web数据看板构建"
    }
  },
  "pipeline_states": {        ← PipelineManager 管理（conversation_count, extraction times）
    "sess_abc": {
      "conversationCount": 12,
      "lastL1Time": "2026-08-03T09:15:00+08:00",
      "lastL2Time": "2026-08-03T09:20:00+08:00"
    }
  }
}
```

**关键**：两个管理器写不同的 key，互不干扰，**per-file async lock** + atomic write（tmp + rename）防止崩溃损坏。

#### ⚪ P2：Gateway 模式与独立部署

文档聚焦 Plugin 模式（OpenClaw hook），遗漏了 Gateway 模式：

- `StandaloneHostAdapter` 创建独立 `TdaiCore`，通过 HTTP 暴露 7 个端点（`/recall`, `/capture`, `/search/memories`, `/search/conversations`, `/session/end`, `/seed`, `/health`）
- 安全特性：`crypto.timingSafeEqual` 防 API Key 时序攻击、CORS 零 header 策略
- 默认端口 8420，Hermes Agent 通过 HTTP 调用

#### ⚪ P2：其他三类记忆资产

文档聚焦 **Chat Memory**（占源码 ~30%），但 README 强调 Memory Hub 有四类资产：

| 资产 | 解决的问题 | 文档覆盖 |
|---|---|---|
| Chat Memory | 跨会话"不认识你" | ✅ 全覆盖 |
| Skill | 重复摸索同类任务 | ❌ 无覆盖 |
| Wiki | 文档是一盘散沙 chunk | ❌ 无覆盖 |
| CodeGraph | 改代码前不知影响面 | ❌ 无覆盖 |

**Skill / Wiki / CodeGraph** 是 Memory Hub 的另外 70%，但它们**不在本项目的分析范围内**——本文聚焦的是 Agent 宿主层面的记忆机制（Context Offload + Memory Core），而这三种资产是 Memory Hub 面板层的功能，通过不同的流水线（MemoryKnowledge）处理。

#### ⚪ P2：Docker 部署细节

源码中 Docker 采用单容器一体化部署（非 docker-compose），TDAI Gateway 通过 `npm install @tencentdb-agent-memory/memory-tencentdb@latest` 安装而非 COPY 本地源码。适合快速体验，但不适合定制化部署。

---

## §18. 总体评估：按本文档能走到多远

### G.1 分场景评估

| 目标场景 | 文档覆盖度 | 能否达到腾讯级效果 | 需要补充 |
|---|---|---|---|
| **单用户 Chat Memory 原型** | ~85% | ⭐⭐⭐⭐ 接近，差距在细节 | Pipeline 调度 + CleanContext |
| **单用户完整记忆系统** | ~75% | ⭐⭐⭐ 需要补充 | + 错误恢复 + GC + Reclaimer + 可观测性 |
| **多 Agent 团队记忆中枢** | ~50% | ⭐⭐ 差较远 | + Skill/Wiki/CodeGraph + Memory Hub 面板 + ACL 治理 |
| **生产级部署** | ~55% | ⭐⭐ 差较远 | + Gateway 模式 + Docker 部署 + 监控告警 + 备份恢复 |

### G.2 按本文档实现的"最小可用版本"路线图

```
Phase 1 (本文档可直接支撑) — 单用户 Chat Memory MVP
├── ✅ Context Offload（三级压缩 + MMD 画布 + L1.5 判定）
├── ✅ Memory Core（L0-L3 蒸馏 + 三类记忆 + 混合检索）
├── ✅ 注入设计（三段式窗口 + 层次化注意力）
├── ✅ 存储布局（JSONL + VectorStore 双写）
└── ✅ 实现约 60% — 缺少 Pipeline 调度和 CleanContext

Phase 2 (需要本文档 + 源码验证) — 可靠的单用户系统
├── 🔧 Pipeline 调度器（warm-up + downward-only timer + session GC）
├── 🔧 CleanContext 隔离执行环境
├── 🔧 错误恢复（L1 重试 + L2 re-arm + destroy 超时保护）
├── 🔧 Checkpoint Split-State 完整实现
└── 🔧 可观测性（决策追踪 + 消息快照）

Phase 3 (需要额外设计) — 多 Agent / 生产部署
├── 🔧 Gateway HTTP 模式
├── 🔧 数据回收器（Reclaimer）
├── 🔧 Skill / Wiki / CodeGraph 流水线
├── 🔧 Memory Hub 管理面板
└── 🔧 多租户 ACL + 权限治理
```

### G.3 结论

**本文档不是一个"照抄就能达到腾讯同等效果"的完整实现手册**，它是一个**精准的架构蓝图 + 核心机制的深度拆解**。它让你可以：

1. **理解设计哲学和取舍** — 为什么选 Flowchart 而非 StateDiagram、为什么 MMD 是导航仪不是行车记录仪
2. **实现核心记忆流水线** — Chat Memory 的提取、蒸馏、检索、注入链条有逐行的实现参照
3. **避免走弯路** — 知道哪些设计很重要（CleanContext、Pipeline warm-up、MMD 注入保护），不会在次要细节上浪费时间

但你需要**自行补充**：
- Pipeline 调度的完整状态机
- 错误恢复和优雅降级
- 可观测性基础设施
- 如果需要多 Agent 团队协作，还需从零设计 Skill/Wiki/CodeGraph 三条流水线

**一句话**：这份文档能让你用 30% 的开发时间，做出腾讯 70% 的记忆效果。剩下的 30% 是工程细节——但**这些工程细节恰好决定了系统在生产环境里是"能用"还是"好用"**。

---

# 第五篇（续）：工程细节深度展开

> 上一篇（§8-9）展开了 Context Offload 和 Memory Core 的实现细节。以下各节将评估中标记的 P0/P1 工程缺口逐一还原——直接对接源码，可逐段实现。

---

## §10. CleanContextRunner：隔离的 LLM 执行环境

### H.1 问题：不做隔离会怎样

记忆系统的 L1/L2/L3 都需要调用 LLM。如果这些"内务 LLM"调用发生在主 Agent 的对话环境中：

```
主 Agent 对话历史：
[user] 帮我构建一个 Web 数据看板
[assistant] 好的...
[system] 你是专业的"情境切分与记忆提取专家"...  ← 污染！
[user] 请分析以下对话提取记忆...           ← 污染！
[assistant] [{ "scene_name": "...", ... }] ← 污染！
[user] 记得用 React + ECharts              ← 真实用户消息（但 Agent 以为前面都是对话）
```

后果：Agent 会将记忆提取的内部指令当成真实用户交互，行为完全错乱。

### H.2 CleanContextRunner 的五层隔离

```mermaid
flowchart TB
  subgraph LAYER["五层隔离策略"]
    L1["① 空白会话历史<br/>mkdtemp + session.json"]
    L2["② 替换系统 prompt<br/>systemPromptOverride 替代 OpenClaw 默认身份<br/>省约 5000 tokens"]
    L3["③ 禁用工具<br/>disableTools:true → API 不发送 tool_definitions"]
    L4["④ 空工作区<br/>稳定空目录，bootstrap/skills 扫描找不到任何内容"]
    L5["⑤ 禁用插件<br/>plugins.enabled:false → 不加载其他插件"]
  end
```

**完整执行流程**（对应源码 `clean-context-runner.ts`）：

```typescript
async run(params: { prompt, systemPrompt, taskId, timeoutMs, maxTokens }) {
  // ① 创建临时目录
  const tmpDir = await fs.mkdtemp(`/tmp/openclaw/memory-tdai-${taskId}-`);
  const sessionFile = path.join(tmpDir, "session.json");

  // ② 组装清洁 config
  const cleanConfig = {
    ...hostConfig,
    plugins: { enabled: false },          // 禁用所有插件
    tools: {
      allow: enableTools ? ["read","write","edit"] : []  // 最小工具集
    },
    agents: {
      defaults: {
        systemPromptOverride:              // 替换 system prompt
          systemPrompt || "You are a precise data extraction assistant..."
      }
    }
  };

  // ③ 调用嵌入式 Agent
  const result = await runEmbeddedPiAgent({
    sessionId: `memory-${taskId}-session-${Date.now()}`,
    sessionFile,                           // 空白 session 文件
    workspaceDir: cleanWorkspaceDir,       // 空工作区
    config: cleanConfig,
    prompt,                                // 纯任务 prompt
    timeoutMs: timeoutMs ?? 120_000,
    disableTools: !enableTools,            // 禁用工具
    extraSystemPrompt: systemPrompt        // fallback 兼容
  });

  // ④ 收集文本输出
  const text = collectText(result.payloads);

  // ⑤ 清理临时目录（finally 块）
  await fs.rm(tmpDir, { recursive: true, force: true });
}
```

**模型解析优先级**（`resolveModel`）：
```
1. modelRef ("provider/model" 字符串) → 最高优先
2. 显式 provider + model 字段
3. 宿主 config 的 agents.defaults.model（支持 alias 查找）
4. undefined → core 使用内置默认 (anthropic/claude-opus-4-6)
```

**预暖（`prewarmEmbeddedAgent`）**：在 plugin init 时调用，fire-and-forget 加载 `dist/extensionAPI.js`，避免首次提取时的冷启动延迟。

**指标上报**（`llm_call` metric）：
- 成功：`{inputLength, outputLength, totalDurationMs, success: true}`
- 空输出：`{success: true, error: "empty_output"}` — 不视为错误
- 异常：`{success: false, error: message}`

---

## §11. Pipeline 调度器：完整状态机

### I.1 Warm-up 策略

**目的**：新会话的前几次交互包含最重要的上下文（用户需求、技术选型、项目结构），需要更密集的提取。随会话成熟，增量信息递减，降低频率以节约 LLM 调用成本。

**状态机实现**（`getEffectiveThreshold` + `advanceWarmupThreshold`）：

```
初始状态：warmup_threshold = 1

notify #1: conversation_count=1 >= threshold=1 → 触发 L1 → 成功
           → warmup_threshold = min(1*2, everyN) = 2

notify #2: conversation_count=1 < threshold=2 → 跳过
notify #3: conversation_count=2 >= threshold=2 → 触发 L1 → 成功
           → warmup_threshold = min(2*2, everyN) = 4

notify #4-6: conversation_count=3/4/5 < threshold=4 → 跳过
notify #7:  conversation_count=4 >= threshold=4 → 触发 L1 → 成功
           → warmup_threshold = min(4*2, everyN=5) = 5

notify #8:  → warmup_threshold = 5, 5 >= everyN=5
            → warmup_threshold = 0（毕业到稳态）

此后使用 everyNConversations 作为阈值
```

**关键代码**：

```typescript
private getEffectiveThreshold(state: PipelineSessionState): number {
  if (!this.enableWarmup) return this.everyNConversations;
  if (state.warmup_threshold <= 0) return this.everyNConversations;  // 已毕业
  return Math.min(state.warmup_threshold, this.everyNConversations);
}

private advanceWarmupThreshold(state: PipelineSessionState): void {
  if (!this.enableWarmup) return;
  if (state.warmup_threshold <= 0) return;
  const next = state.warmup_threshold * 2;
  if (next >= this.everyNConversations) {
    state.warmup_threshold = 0;  // 毕业
  } else {
    state.warmup_threshold = next;
  }
}
```

### I.2 L2 Downward-Only Timer

L2 的定时器**只能向更早的时间移动**，不能向更晚移动。这保证两个约束同时成立：

| 约束 | 含义 | 实现 |
|---|---|---|
| **maxInterval 上限** | 即使没有新 L1，也会在 maxInterval 后触发 L2（保底） | `armL2MaxInterval()` 无条件设置 `now + maxInterval` |
| **minInterval 下限** | 不能比上次 L2 更早触发（防止重复提取） | `advanceL2Timer()` 中 `max(now+delay, lastL2+min)` |
| **冷会话豁免** | 长时间不活跃的 session 停止 L2 polling | `onL2TimerFired("max-interval")` 检查 `now - last_active_time >= activeWindow` |

**advanceL2Timer 算法**：

```typescript
private advanceL2Timer(sessionKey: string): void {
  const now = Date.now();
  const lastL2 = this.l2LastRunTime.get(sessionKey) ?? 0;
  const minIntervalFloor = lastL2 > 0 ? lastL2 + this.l2MinIntervalMs : 0;
  const desiredTime = Math.max(now + this.l2DelayAfterL1Ms, minIntervalFloor);

  // tryAdvanceTo 只在 desiredTime < 当前计划时间时移动
  const advanced = timers.l2Schedule.tryAdvanceTo(desiredTime, () =>
    this.onL2TimerFired(sessionKey, "delay-after-l1")
  );
  // 如果 advanced=false，说明当前计划已经更早，不需要移动
}
```

**L2 冷启动保护**（首次 L2 被 skip 时）：

```typescript
// 首次 L2 + 没有新记录 → 不更新 l2LastRunTime
// 防止 minInterval 阻止下一次 L2 触发
if (isFirstL2 && wasSkipped) {
  this.armL2MaxInterval(sessionKey);  // 直接设 maxInterval
  return;  // 不更新 l2LastRunTime
}
```

### I.3 L3 全局互斥 + 去重

```typescript
private triggerL3(): void {
  if (this.l3Running) {
    this.l3Pending = true;  // 标记待处理
    return;
  }
  this.enqueueL3();
}

private enqueueL3(): void {
  this.l3Running = true;
  this.l3Pending = false;
  this.l3Queue.add(async () => {
    await this.runL3();
  }).finally(() => {
    this.l3Running = false;
    if (this.l3Pending && !this.destroyed) {
      this.enqueueL3();  // L3 运行期间有新的 L2 完成 → 再跑一次
    }
  });
}
```

### I.4 错误恢复全景

| 层级 | 场景 | 恢复策略 | 最大重试 |
|---|---|---|---|
| L1 | LLM 调用失败/超时 | 消息放回 buffer → 30s 后 idle timer 重试 | 5 次 |
| L1 | 超过 5 次 | 放弃自动重试，等待下次用户对话触发 | — |
| L2 | 提取失败 | 重新 arm maxInterval timer（下行保证） | 无限（但间隔长） |
| L3 | 生成失败 | 仅打日志，等待下次 L2 触发 | 无限 |
| Destroy | pipeline 未完成 | 2s 超时 → persist checkpoint → 下次 start() 时 `recoverPendingSessions()` | 永远不丢 |

**L1 失败恢复关键代码**：

```typescript
catch (err) {
  // 消息放回 buffer
  const currentBuffer = this.messageBuffers.get(sessionKey) ?? [];
  this.messageBuffers.set(sessionKey, [...buffer, ...currentBuffer]);

  // 重试
  timers.l1RetryCount++;
  if (timers.l1RetryCount <= this.L1_MAX_RETRIES) {
    timers.l1Idle.schedule(this.L1_RETRY_DELAY_MS,
      () => this.onL1IdleTimeout(sessionKey));
  } else {
    // 放弃自动重试，等待新对话自然触发
    this.logger.warn("L1 max retries reached, will resume on next conversation");
  }
  return;  // 不推进状态，不触发 L2
}
```

### I.5 Session GC

每 50 次 `notifyConversation` 触发一次 GC：

```typescript
private gcStaleSessions(): void {
  const now = Date.now();
  const maxInactiveMs = this.sessionActiveWindowMs * 3;
  // 默认：24h × 3 = 72h 不活跃 → 可回收

  for (const [sessionKey, state] of this.sessionStates) {
    // 条件 1：不活跃超过阈值
    if (now - state.last_active_time < maxInactiveMs) continue;

    // 条件 2：无排队/运行中任务
    const timers = this.sessionTimers.get(sessionKey);
    if (timers?.l1Queued || timers?.l2Queued) continue;

    // 条件 3：无缓冲消息
    const buffer = this.messageBuffers.get(sessionKey);
    if (buffer && buffer.length > 0) continue;

    // 执行驱逐
    this.sessionStates.delete(sessionKey);
    this.sessionTimers.delete(sessionKey);
    this.messageBuffers.delete(sessionKey);
    this.l2LastRunTime.delete(sessionKey);
    evictedCount++;
  }
}
```

**被 GC 的 session 可以完全恢复**：下次 `notifyConversation(sessionKey)` 时，`getOrCreateState()` 重新创建状态，pipeline 从 checkpoint 恢复进度。

### I.6 flushSession vs destroy 的语义差异

| | flushSession | destroy |
|---|---|---|
| 作用范围 | **单个 session** | **整个调度器** |
| 触发场景 | Gateway `POST /session/end`，Hermes `on_session_end` | 进程关闭 `gateway_stop` |
| 影响其他 session | ❌ 不碰 | ✅ 全部 flush |
| 销毁调度器 | ❌ | ✅ `destroyed = true` |
| 等待 L1 完成 | ✅ `await l1Queue.onIdle()` | ✅ 2s 超时 → persist + recover |
| 取消定时器 | 仅自己的 idle timer | 全部 cancel + flush |

---

## §12. Checkpoint Split-State 完整实现

### J.1 数据结构

```typescript
// checkpoint.json 的两种状态分区
{
  "runner_states": {           // ← CheckpointManager 管理
    "sess_abc": {
      "l0_message_cursor": "2026-08-03T09:18:00+08:00",
      "l1_extraction_cursor": "2026-08-03T09:15:00+08:00",
      "last_scene_name": "我（AI）在和张明做Web数据看板构建"
    }
  },
  "pipeline_states": {         // ← PipelineManager 管理
    "sess_abc": {
      "conversation_count": 12,
      "last_extraction_time": "2026-08-03T09:15:00+08:00",
      "last_extraction_updated_time": "2026-08-03T09:15:00+08:00",
      "last_active_time": 1722676680000,
      "l2_pending_l1_count": 0,
      "warmup_threshold": 4,
      "l2_last_extraction_time": "2026-08-03T09:20:00+08:00"
    }
  }
}
```

### J.2 为什么拆成两部分

| 问题 | 不拆分会怎样 | 拆分后 |
|---|---|---|
| **split-brain 覆盖** | PipelineManager 的 `persistStates()` 不知道 runner 状态的存在，写入时会覆盖掉 CheckpointManager 刚写入的 L0 cursor | 两个管理器写入 checkpoint.json 的不同 key，互不干扰 |
| **并发安全** | 两个模块同时写 checkpoint.json → 数据竞态 | `withFileLock()` 保证每个写操作在文件锁临界区内 |
| **原子写入** | 崩溃时文件损坏 | `tmp + rename` 保证写入是原子的 |

### J.3 原子写入

```typescript
async function atomicWriteJson(filePath: string, data: unknown): Promise<void> {
  const tmpPath = filePath + "." + randomBytes(8).toString("hex") + ".tmp";
  await fs.writeFile(tmpPath, JSON.stringify(data, null, 2), "utf-8");
  await fs.rename(tmpPath, filePath);  // 原子操作：要么全换，要么不动
}
```

### J.4 恢复流程

```typescript
// start() 恢复
start(restoredStates) {
  // 1. 恢复 pipeline_states（warmup_threshold 向后兼容）
  for (const [sessionKey, state] of Object.entries(restoredStates)) {
    if (state.warmup_threshold == null) state.warmup_threshold = 0;
    this.sessionStates.set(sessionKey, state);
  }

  // 2. 恢复有挂起工作的 session
  this.recoverPendingSessions();

  // ⚠️ runner_states 由 CheckpointManager 独立恢复，
  //    通过 captureAtomically() 中的 lock 机制保证一致性
}
```

---

## §13.1 数据回收器（Reclaimer）

### K.1 触发与门槛

```typescript
// 配置
retentionDays: number;  // 保留天数

// 保护门槛：retentionDays < 3 → 整个回收流程禁用
if (retentionDays < 3) {
  return { cleaned: 0, deletedFiles: 0, freedBytes: 0 };
}
```

### K.2 五步清理流程

```
reclaimOffloadData() {
  cutoffMs = Date.now() - retentionDays * 86400 * 1000;

  // 步骤 1：清理过期 offload JSONL
  for each offload-*.jsonl:
    if mtime < cutoffMs → rm + 同步 sessions-registry

  // 步骤 2：清理孤立 refs
  refSet = 扫描所有 JSONL 构建引用集合
  for each refs/*.md:
    if 不在 refSet 中 && mtime < cutoffMs → rm
  // 如果构建引用集合失败 → 回退为纯 mtime 判断

  // 步骤 3：清理过期 MMD
  从 state.json 读取 activeMmdFile（必须保护）
  for each mmds/*.mmd (按 mtime 升序 = 最旧优先):
    if 是 activeMmdFile → skip
    if mtime < cutoffMs && 剩余 > MIN_KEEP_MMDS(15) → rm
  // 至少保留 15 个 MMD 文件

  // 步骤 4：日志轮转
  for each *.log + 非 offload *.jsonl:
    if 总大小 > logMaxSizeMb → 按大小降序截断到 0

  // 步骤 5：清理 sessions-registry
  删除 updatedAt < cutoffMs 的条目
  atomicWriteJson(registryPath)
}
```

**关键保护措施**：
- 每步独立 try/catch，一步失败不阻塞其他步骤
- MMD 删除前读 `state.json` 获取 `activeMmdFile`
- `state.json` 不可读时**不删除任何 MMD**（保守策略）

---

## §13.2 MMD 注入保护规则

### L.1 不拆散 tool_call/tool_result 对

**`findActiveMmdInsertionPoint()` 算法**：

```typescript
function findActiveMmdInsertionPoint(messages): number {
  // 1. 找到最近一条 user 消息的位置
  const lastUserIdx = findLastUserMessage(messages);

  // 2. 如果在对话后半部分 → 插入在 user 消息之后
  if (lastUserIdx > messages.length * 0.5) {
    return lastUserIdx + 1;
  }

  // 3. 如果在对话前半部分 → 限制在距离尾部 30 条消息以内
  const insertPoint = Math.max(messages.length - 30, lastUserIdx + 1);

  // 4. ⚠️ tool_call/tool_result 对保护
  //    如果插入点落在 tool_use → tool_result 之间，向后退过整个 pair
  while (insertPoint < messages.length) {
    const msg = messages[insertPoint];
    if (msg.role === "tool" && msg.tool_call_id) {
      // 这是一个 tool_result，向前找到对应的 tool_use
      const toolUseIdx = findToolUse(messages, msg.tool_call_id);
      if (toolUseIdx >= insertPoint - 1) {
        insertPoint = toolUseIdx;  // 退到 tool_use 之前
        continue;
      }
    }
    break;
  }

  return insertPoint;
}
```

**不保护会导致的问题**：

```
Agent 视角：
[assistant] tool_use: write_file("app.py", ...)
<current_task_context> ← MMD 被插入到这里
  ...
</current_task_context>
[tool] tool_result: File written successfully  ← Agent 看到孤立的 tool_result

Agent 推理："我什么时候调用了 write_file？这是幻觉！" → 行为异常
```

### L.2 L1.5 门控

```typescript
// 在 before_prompt_build hook 中
if (waitForL15 && !stateManager.l15Settled) {
  // L1.5 未完成 → 跳过所有 MMD 注入
  // 但保留已存在的 _mmdContextMessage（来自上一轮的注入）
  return messages;  // 原样返回
}
```

**为什么需要**：新会话开始时，L1.5 尚未判定任务是"延续"还是"全新"。如果此时注入旧 MMD，会导致：
- 旧 MMD 被注入（可能不相关）→ 干扰 Agent
- L1.5 判为新任务后无法撤回已注入的 MMD

---

## §13.3 可观测性（Opik Tracer）

### M.1 三个 Trace 函数

| 函数 | 追踪内容 | 用途 |
|---|---|---|
| `traceOffloadDecision` | 每次 offload 决策：stage, layer, triggerSource, inloop 标记 | 诊断"为什么这个结果被卸载了" |
| `traceMessagesSnapshot` | 完整消息序列化（无截断）：显示 `_mmdContextMessage`, `_offloaded`, `_mmdInjection` 标记 + 聚合统计 | 调试"Agent 到底看到了什么" |
| `traceOffloadModelIo` | LLM 调用的完整 system prompt, user prompt, response, token usage, duration bucket | 诊断"LLM 提取质量" |

### M.2 Duration Buckets

```typescript
function durationBucketTag(ms: number): string {
  if (ms < 1000) return "<1s";
  if (ms < 5000) return "1-5s";
  if (ms < 15000) return "5-15s";
  if (ms < 30000) return "15-30s";
  return ">30s";
}
```

### M.3 初始化与降级

```typescript
let tracerInitTried = false;

function initOffloadOpikTracer() {
  if (tracerInitTried) return;  // 只初始化一次
  tracerInitTried = true;

  try {
    const Opik = require("opik");  // 动态加载，未安装 → catch
    // 配置来源：先查 plugins.entries["opik-openclaw"].config
    //          再查环境变量 OPIK_*
    tracer = new Opik.OpikClient({...});
  } catch {
    // graceful degradation：没有 opik 包 → 不追踪
    tracer = undefined;
  }
}
```

---

## §12.2 Embedding 服务细节（856 行源码精华）

### N.1 三种实现

| 实现 | 条件 | 维度 | 特点 |
|---|---|---|---|
| `LocalEmbeddingService` | `embedding.mode = "local"` | 768 | node-llama-cpp + embeddinggemma-300m，离线可用 |
| `OpenAIEmbeddingService` | `embedding.mode = "openai"` | 取决于模型 | OpenAI 兼容 API |
| `ZeroEntropyEmbeddingService` | `embedding.mode = "zeroentropy"` | 取决于模型 | `/models/embed` 端点，需 `input_type` 参数 |
| `NoopEmbeddingService` | `storeBackend = "tcvdb"` | — | 服务端 embedding，客户端不做 |

### N.2 批量处理

```typescript
const MAX_BATCH_SIZE = 256;

async function embedBatch(texts: string[]): Promise<number[][]> {
  const batches = [];
  for (let i = 0; i < texts.length; i += MAX_BATCH_SIZE) {
    batches.push(texts.slice(i, i + MAX_BATCH_SIZE));
  }

  const results = [];
  for (const batch of batches) {
    // 每个 batch 调用一次 API
    results.push(await callEmbeddingAPI(batch));
  }
  return results.flat();
}
```

### N.3 重试策略

```typescript
const MAX_RETRIES = 3;
const RETRY_BASE_DELAY_MS = 500;

async function callWithRetry(fn: () => Promise<T>): Promise<T> {
  for (let attempt = 0; attempt <= MAX_RETRIES; attempt++) {
    try {
      return await fn();
    } catch (err) {
      if (attempt === MAX_RETRIES) throw err;

      // 4xx 错误（除 429）不重试
      if (isHttp4xx(err) && !isRateLimit(err)) throw err;

      // 指数退避
      const delay = RETRY_BASE_DELAY_MS * Math.pow(2, attempt);
      await sleep(delay);
    }
  }
}
```

### N.4 L2 归一化 + 本地模型预热

```typescript
// L2 归一化
function sanitizeAndNormalize(text: string): string {
  return text.trim().replace(/\s+/g, " ").toLowerCase();
}

// 后台预热（不阻塞调用方）
async function warmupLocalModel(): Promise<void> {
  // fire-and-forget
  embedBatch(["warmup text"]).catch(() => {});
}
```

---

## 附录 C：补充实现检查清单

基于以上全部内容，一份"能达到腾讯同等效果"的实现应覆盖：

```
□ CleanContextRunner — 五层隔离（空白 session + systemPromptOverride + disableTools + 空工作区 + 禁用插件）
□ Pipeline 调度器 — warm-up (1→2→4→8→N) + L2 downward-only timer + L3 全局 mutex
□ 错误恢复 — L1 30s×5 重试 + L2 re-arm maxInterval + destroy 2s 超时 + checkpoint 持久化
□ Session GC — 50 次 notify 触发 + 三条件检查 + checkpoint 可恢复
□ flushSession vs destroy — 单 session 结束不破坏其他 session
□ Checkpoint Split-State — runner_states 与 pipeline_states 分治 + atomicWriteJson
□ 数据回收器 — retentionDays≥3 门槛 + 五步独立清理 + activeMmd 保护
□ MMD 注入保护 — tool_call/tool_result 对不拆散 + L1.5 门控
□ 可观测性 — offload 决策追踪 + 消息快照 + LLM I/O duration bucket
□ Embedding 服务 — batch(256) + 指数退避重试(3次) + L2 归一化 + 本地模型预热

---

---

## §4.5 L3 Compressor：三级压缩完整算法

> 审计表 §F.2 标记：缺少 `compressByScoreCascade` 的具体排序和替换逻辑、`_lastAggressiveBoundary` 的 O(1) head-delete、`replaceWithSummary` 的 `_offloaded` flag 触发 token 缓存失效机制。

### P.1 消息标记系统与 Token 缓存

**核心机制**：每条消息有一个 `_offloaded` 布尔标记，当 `replaceWithSummary()` 将 tool_result 原文替换为摘要后，设置为 `true`。

```typescript
// context-token-tracker.ts — 每消息 token 缓存 (WeakMap)
const msgTokenCache = new WeakMap<object, { tokens: number; offloaded: boolean }>();

function cachedMessageTokens(msg: any): number {
  const offloaded = !!msg._offloaded;
  const cached = msgTokenCache.get(msg);
  // 缓存命中条件：同一个对象引用 + _offloaded 标记未变化
  if (cached && cached.offloaded === offloaded) return cached.tokens;

  // 缓存未命中：重新序列化 + tiktoken 计数
  // jsonReplacer 会自动剥离 _offloaded, _mmdContextMessage 等内部标记
  const str = JSON.stringify(msg, jsonReplacer);
  const tokens = tiktokenCount(str);
  msgTokenCache.set(msg, { tokens, offloaded });
  return tokens;
}

// replaceWithSummary 最后一步：触发缓存失效
export function invalidateTokenCache(msg: any): void {
  msgTokenCache.delete(msg);
}
```

**为什么 WeakMap**：消息对象被 splice 删除后自动 GC，免手动清理。`_offloaded` flag 变化时（摘要替换原文），下一次 `cachedMessageTokens` 调用检测到 `offloaded !== cached.offloaded` → 重新计算。

**为什么 jsonReplacer 剥离内部标记**：`_offloaded`、`_mmdContextMessage` 等是插件内部元数据，LLM 从未看到它们。如果在 token 计数中包含这些标记，会导致估算偏高，影响压缩决策精度。

**`buildTiktokenContextSnapshot` 完整流程**：

```typescript
function buildTiktokenContextSnapshot(stage, messages, sysPrompt, userPrompt) {
  // 逐消息计数（走 WeakMap 缓存）
  let messagesTokens = 0;
  for (const msg of messages) {
    messagesTokens += cachedMessageTokens(msg);
  }
  messagesTokens += Math.ceil(messages.length * 0.5); // JSON 数组结构开销

  const systemTokens = tiktokenCount(sysPrompt ?? "");
  const userPromptTokens = /* 去重用户最后一条消息 */;

  return {
    totalTokens: systemTokens + messagesTokens + userPromptTokens,
    encoding: "o200k_base",  // 可配置为 cl100k_base
    messageCount: messages.length,
  };
}
```

### P.2 compressByScoreCascade：Mild 压缩完整算法

**文件**：`src/offload/hooks/llm-input-l3.ts:402-576`

```typescript
function compressByScoreCascade(
  messages, offloadMap, currentTaskNodeIds, scanRatio, logger,
  minCount = 3,          // MILD_CASCADE_MIN_COUNT
  initialScore = 10,     // MILD_CASCADE_INITIAL_SCORE
) {
  // ── 阶段 1：扫描候选 ──
  const scanEnd = Math.floor(messages.length * scanRatio);  // 默认扫描前 70%
  const candidates = [];

  for (let i = 0; i < scanEnd; i++) {
    const msg = messages[i];
    if (msg._offloaded) continue;  // 已处理 → 跳过

    if (isToolResultMessage(msg)) {
      // 普通 tool_result：查找 offload entry
      const toolCallId = extractToolCallId(msg);
      const entry = getOffloadEntry(offloadMap, toolCallId);
      if (entry) {
        candidates.push({
          msgIndex: i, toolCallId, offloadEntry: entry,
          score: entry.score ?? 5
        });
      }
    } else if (isOnlyToolUseAssistant(msg)) {
      // 纯 tool_use assistant 消息（无文本）：查找所有 tool_use block
      const tuIds = extractAllToolUseIds(msg);
      let allHaveEntry = true, minScore = Infinity;
      const tuEntries = [];
      for (const tuId of tuIds) {
        const entry = getOffloadEntry(offloadMap, tuId);
        if (!entry) { allHaveEntry = false; break; }
        tuEntries.push(entry);
        minScore = Math.min(minScore, entry.score ?? 5);
      }
      if (allHaveEntry && tuEntries.length > 0) {
        candidates.push({
          msgIndex: i, toolCallId: tuIds[0], offloadEntry: tuEntries[0],
          score: minScore, isAssistantToolUse: true,
          allToolUseIds: tuIds, allOffloadEntries: tuEntries,
        });
      }
    }
  }

  // ── 阶段 2：按 score 降序排列 ──
  candidates.sort((a, b) => b.score - a.score);

  // ── 阶段 3：级联替换（从 score=10 往下降） ──
  let replacedCount = 0;
  const replacedIds = new Set<string>();

  for (let threshold = 10; threshold >= 5; threshold--) {  // MILD_CASCADE_FLOOR_SCORE = 5
    for (const c of candidates) {
      if (c.score < threshold) continue;
      const msg = messages[c.msgIndex];
      if (msg._offloaded) continue;

      if (c.isAssistantToolUse) {
        // 替换纯 tool_use assistant 消息
        replaceAssistantToolUseWithSummary(msg, c.allOffloadEntries);
        msg._offloaded = true;  // ← 关键标记
        replacedCount++;
        for (const tuId of c.allToolUseIds) {
          replacedIds.add(tuId);
          // 同时替换对应的 tool_result
          const resultMsg = messages[findResultIdx(tuId)];
          if (resultMsg && !resultMsg._offloaded) {
            replaceWithSummary(resultMsg, entry);  // 内部调用 invalidateTokenCache
            resultMsg._offloaded = true;
          }
        }
      } else {
        // 替换普通 tool_result
        const replInfo = replaceWithSummary(msg, c.offloadEntry);

        // ⚠️ 摘要比原文还长 → 跳过（已突变但标记 _offloaded 防止重复处理）
        if (replInfo.summaryLength > replInfo.originalLength) {
          msg._offloaded = true;
          continue;
        }

        msg._offloaded = true;
        replacedCount++;
        replacedIds.add(c.toolCallId);

        // 级联：如果对应的 assistant tool_use 中所有 block 都已被替换，
        //       则整条 assistant 消息也可替换
        const assistantMsg = findAssistantMsg(c.toolCallId);
        if (assistantMsg && allBlocksReplaced(assistantMsg, replacedIds)) {
          replaceAssistantToolUseWithSummary(assistantMsg, allEntries);
          assistantMsg._offloaded = true;
          replacedCount++;
        }
      }
    }
    // 达到最小替换数 → 退出级联
    if (replacedCount >= minCount) break;
  }

  // ── 阶段 4：压缩非当前任务的 tool_use block ──
  if (replacedIds.size > 0) {
    for (const msg of messages) {
      if (isAssistantMessageWithToolUse(msg)) {
        compressNonCurrentToolUseBlocks(msg, offloadMap, currentTaskNodeIds, replacedIds);
      }
    }
  }

  return { replacedCount, replacedToolCallIds, replacedDetails };
}
```

**级联设计意图**：优先替换 score=10 的条目（最容易被摘要替代的琐碎操作，如 `ls -la`、查看文件列表），保留 score=5 的条目（包含关键决策信息）。阈值从 10 降到 5，每轮至少替换 `minCount=3` 个，一旦足够就停止——不会把有用的 tool_result 也换掉。

### P.3 replaceWithSummary：消息替换函数

**文件**：`src/offload/l3-helpers.ts:224-259`

```typescript
function replaceWithSummary(msg, entry: OffloadEntry): {
  originalLength: number;
  summaryLength: number;
} {
  const summaryContent = [
    `[Offloaded Tool Result | node: ${entry.node_id ?? "N/A"}]`,
    `Summary: ${entry.summary}`,
    `result_ref: ${entry.result_ref}`,
    `(read this file for full tool call and raw result)`,
  ].join("\n");

  // 计算原文长度（用于判断摘要是否真的更小）
  let originalLength = measureLength(msg.content);

  // 替换消息内容
  msg.content = [{ type: "text", text: summaryContent }];
  // 或直接字符串形式

  invalidateTokenCache(msg);  // ← 触发 WeakMap 缓存失效
  return { originalLength, summaryLength: summaryContent.length };
}
```

**智能跳过**：如果 `summaryLength > originalLength`（摘要比原文还长），虽然消息已被突变，但标记 `_offloaded=true` 防止重复处理。这种情况常见于极短的 tool_result（如"File written successfully"），摘要本身反而更长。

### P.4 aggressiveCompressUntilBelowThreshold：一次性头删

**文件**：`src/offload/hooks/llm-input-l3.ts:667-751`

```typescript
async function aggressiveCompressUntilBelowThreshold(
  messages, offloadMap, currentTaskNodeIds, deleteRatio,
  stateManager, logger, aggressiveThreshold, countTokens, ...
) {
  // ── 步骤 1：提取 MMD 上下文消息（暂存，防止被误删） ──
  const mmdMsgs = [];
  for (let i = messages.length - 1; i >= 0; i--) {
    if (messages[i]._mmdContextMessage || messages[i]._mmdInjection) {
      mmdMsgs.unshift({ msg: messages.splice(i, 1)[0] });
    }
  }

  // ── 步骤 2：O(N) 一次性计算删除量 ──
  const maxDeletable = messages.length - AGGRESSIVE_MIN_MESSAGES_TO_KEEP;  // 至少保留 2 条
  let deleteCount = computeAggressiveDeleteCount(
    messages, remainingTokens, aggressiveThreshold, countTokens, maxDeletable
  );
  // 如果头消息都是小摘要，无法通过 token 量达到目标 →
  // 保证至少删除 20% 消息
  if (acc < tokensToDelete && deleteCount > 0) {
    deleteCount = Math.max(deleteCount, Math.ceil(messages.length * 0.2));
  }

  // ── 步骤 3：配对保护 ──
  deleteCount = adjustDeleteCountForToolPairing(messages, deleteCount);
  // 如果切在 tool_result 中间 → 向后扩展到完整 pair

  // ── 步骤 4：用户消息保护 (capDeleteCountForUserMessage) ──
  deleteCount = capDeleteCountForUserMessage(messages, deleteCount);
  // 绝不删除最后一条 user 消息
  // 如果 deleteCount >= lastUserIdx → 缩减到 lastUserIdx
  // 如果 lastUserIdx = 0（唯一 user 消息在队头）→ deleteCount=0 → 停滞

  // ── 步骤 5：O(1) splice 删除 ──
  const toDelete = messages.splice(0, deleteCount);

  // ── 步骤 6：恢复 MMD 消息 ──
  for (const { msg } of mmdMsgs) {
    messages.splice(findActiveMmdInsertionPoint(messages), 0, msg);
  }

  return { deletedCount: toDelete.length, allDeletedToolCallIds };
}
```

**O(1) head-delete 的秘密**：`_lastAggressiveBoundary`（状态管理器中的运行时代码）记录上次 aggressive 压缩的 cut point。下次 aggressive 时，如果 `_lastAggressiveBoundary` 之前的消息在 Mild 阶段已经被标记 `_offloaded`，tiktoken 计数会自动反映 token 缩减——因此大多数情况下一次 splice 即可解决问题。源码使用 `computeAggressiveDeleteCount` 一次性计算，而非多轮 while 循环。

### P.5 emergencyCompress：最后防线

```typescript
function emergencyCompress(messages, targetTokens, countTokens, ...) {
  // ── 步骤 1：提取 MMD ──
  // 同上

  // ── 步骤 2：多轮头删（但每次计算比例，比 aggressive 更激进） ──
  while (messages.length > EMERGENCY_MIN_MESSAGES_TO_KEEP) {  // 至少保留 2 条
    if (currentTokens <= targetTokens) break;

    const excessRatio = Math.min(0.5, (currentTokens - targetTokens) / currentTokens);
    let deleteCount = Math.max(1, Math.ceil(messages.length * excessRatio));
    deleteCount = capDeleteCountForUserMessage(messages, deleteCount);

    if (deleteCount <= 0) {
      // ⚠️ 头删被阻塞（user 消息在 index 0）
      //    → 尾删（删除尾部最大的非 user 消息）
      const tailResult = _emergencyTailDelete(messages, ...);
      if (tailResult.count <= 0) {
        // ⚠️ 尾删也失败 → 截断（truncate 最大的消息内容）
        const truncResult = _emergencyTruncateOversized(messages, ...);
        if (truncResult.tokensSaved <= 0) break;  // 真正无计可施
      }
      continue;
    }

    messages.splice(0, deleteCount);
    currentTokens -= deletedTokens;
  }

  // ── 步骤 3：恢复 MMD ──
}
```

**三层后备**：头删（最快）→ 尾删（头删被堵时）→ 截断（最后的最后）。Emergency 的设计哲学是"必须前进"——宁可删错也不允许 token 溢出导致 API 报错。

---

## §5.4（续）L3 画像生成：触发机制与增量决策

> 审计表 §F.2 标记：缺少 `[PERSONA_UPDATE_REQUEST]` 的触发机制、增量编辑 vs 全量重写的决策逻辑。

### Q.1 五级触发优先级

**文件**：`src/core/persona/persona-trigger.ts`

```typescript
class PersonaTrigger {
  async shouldGenerate(): Promise<TriggerResult> {
    const cp = await checkpointManager.read();

    // P1: Agent 显式请求（由 L2 SceneExtractor 设置 [PERSONA_UPDATE_REQUEST]）
    if (cp.request_persona_update) {
      return { should: true, reason: `主动请求: ${cp.persona_update_reason}` };
    }

    // P2: 冷启动 — 首次提取完成，无 persona，但有场景文件
    if (cp.scenes_processed > 0 && cp.last_persona_at === 0 &&
        await this.hasSceneFiles()) {
      return { should: true, reason: "首次冷启动" };
    }

    // P2.5: 恢复 — persona 正文丢失/损坏
    if (cp.last_persona_at > 0 && await this.hasSceneFiles() &&
        !await this.hasPersonaBody()) {
      return { should: true, reason: "persona.md 正文丢失" };
    }

    // P3: 首次场景块提取
    if (cp.scenes_processed === 1 && cp.memories_since_last_persona > 0) {
      return { should: true, reason: "首次 Scene Block 提取完成" };
    }

    // P4: 达到阈值（memories_since_last_persona >= interval）
    if (cp.memories_since_last_persona >= this.interval) {
      return { should: true, reason: `达到阈值: ${count} >= ${interval}` };
    }

    return { should: false, reason: "" };
  }
}
```

**P2.5 恢复触发是重要的容错设计**：防止 persona.md 被意外清空后系统永远不再生成画像。

### Q.2 [PERSONA_UPDATE_REQUEST] 完整链路

**① L2 SceneExtractor 的 Prompt 中定义**（`scene-extraction.ts:249`）：

```
触发方式：在你的 text output 中输出以下标记（不是文件操作）：

[PERSONA_UPDATE_REQUEST]
reason: 具体原因描述
[/PERSONA_UPDATE_REQUEST]
```

**② 解析器**（`scene-extractor.ts:69`）：

```typescript
function parsePersonaUpdateSignal(text: string): { reason: string } | null {
  // Block 格式
  const blockMatch = text.match(
    /\[PERSONA_UPDATE_REQUEST\]\s*(?:reason:\s*)?(.+?)\s*\[\/PERSONA_UPDATE_REQUEST\]/s
  );
  if (blockMatch) return { reason: blockMatch[1].trim() };

  // Inline 格式
  const inlineMatch = text.match(/PERSONA_UPDATE_REQUEST:\s*(.+?)(?:\n|$)/);
  if (inlineMatch) return { reason: inlineMatch[1].trim() };

  return null;
}
```

**③ 写入 Checkpoint**：

```typescript
// SceneExtractor 检测到信号后
if (signal) {
  checkpoint.request_persona_update = true;
  checkpoint.persona_update_reason = signal.reason;
  await checkpointManager.write(checkpoint);
}
```

**④ Pipeline 触发**：下一次 L2 完成后 → `triggerL3()` → `PersonaTrigger.shouldGenerate()` → P1 命中 → `PersonaGenerator.generateLocalPersona()`

### Q.3 Incremental vs First 模式决策

**文件**：`src/core/persona/persona-generator.ts:112`

```typescript
async generateLocalPersona(triggerReason?: string): Promise<boolean> {
  // 1. 读取已有 persona（剥离 scene navigation）
  let existingPersona: string | undefined;
  try {
    existingPersona = stripSceneNavigation(await fs.readFile("persona.md", "utf-8"));
  } catch { /* 文件不存在 */ }

  // 2. 加载场景索引 + 标记变化场景
  const changedScenes = index.filter(e =>
    e.updated > checkpoint.last_persona_time
  );

  // 3. 无变化 + 已有 persona → 跳过
  if (changedScenes.length === 0 && existingPersona) {
    return false;
  }

  // 4. ★ 决策：incremental vs first
  const mode = existingPersona ? "incremental" : "first";

  // 5. 构建 prompt（mode 影响 LLM 行为）
  const { systemPrompt, userPrompt } = buildPersonaPrompt({
    mode,
    existingPersona: mode === "incremental" ? existingPersona : undefined,
    changedScenesContent,  // 仅发送变化的场景
    ...
  });

  // 6. 备份 → LLM 生成 → 后处理 (stripSceneNavigation + escapeXmlTags)
  //    LLM 直接 write/edit persona.md（沙箱化在 dataDir 中）
}
```

**关键设计决策**：

| 维度 | First 模式 | Incremental 模式 |
|---|---|---|
| 输入 | 所有场景块（全量） | 仅变化的场景块 |
| 已有 persona | 无 | 注入到 prompt 中作为"基线" |
| LLM 行为 | CREATE persona.md | 用 `edit` 工具增量更新 |
| 性能 | 慢（全量扫描） | 快（仅处理增量） |

**增量模式下 LLM 的具体操作**（由 Prompt 指导）：
- 读取已有 `persona.md`（通过 prompt 注入）
- 比对变化场景块中的新信息
- 使用 `edit` 工具局部修改：更新某个 chapter、新增 trait、修正过时信息
- 不重写整个文件

### Q.4 触发后处理

```typescript
// 步骤 9-11：后处理
let personaText = await fs.readFile(personaPath, "utf-8");

// 剥离 scene navigation（LLM 可能在生成时误加）
personaText = escapeXmlTags(stripSceneNavigation(personaText).trim());

// 反转义 XML 标签（防止 <persona> 标签破坏 context 注入的 XML 结构）

// 追加 scene navigation
const nav = generateSceneNavigation(index);
const finalContent = nav ? `${personaText}\n\n${nav}\n` : personaText;
await fs.writeFile(personaPath, finalContent);
```

---

## §13.4 补遗：已覆盖项汇总

| 审计缺口 | 当前覆盖状态 |
|---|---|
| CleanContextRunner 隔离机制 | ✅ §H 已完整覆盖 — 五层隔离 + 完整 run() 流程 |
| Pipeline 调度器 warm-up + L2 downward-only + flush/destroy | ✅ §I 已完整覆盖 — 状态机 + 双边界 + 语义差异 |
| Embedding 批处理 + 重试 + 预热 | ✅ §N 已完整覆盖 — batch(256) + 退避(3次) + warmup |
```
