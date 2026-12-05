# Crispix Agent 智能体产品文档

<div align="center">

**版本：v1.0 | 最后更新：2026-06-23**

</div>

---

## 目录

1. [产品概述](#1-产品概述)
2. [核心架构设计](#2-核心架构设计)
3. [多智能体系统](#3-多智能体系统)
4. [上下文窗口管理](#4-上下文窗口管理)
5. [跨会话记忆系统](#5-跨会话记忆系统)
6. [Skill 技能系统](#6-skill-技能系统)
7. [工具系统](#7-工具系统)
8. [流式通信协议](#8-流式通信协议)
9. [页面路由与中间件](#9-页面路由与中间件)
10. [使用场景](#10-使用场景)
11. [技术指标与性能](#11-技术指标与性能)

---

## 1. 产品概述

### 1.1 产品定位

Crispix Agent 智能体是一个面向图像处理与 AI 创作的多智能体协作平台。它通过 **Planner（规划代理）+ Executor（执行代理）+ ReAct Agent（反应代理）** 三层架构，将用户的复杂图像处理需求自动拆解、分步执行、智能总结，实现"一句话完成复杂图像任务"的体验。

> **注意**：智能体（Agent）与图像处理工具集是项目中两个独立模块。Agent 通过 SSE 流式对话自主调度内部工具（SeedDreamTool、NanoBanana2Tool 等），而 13 个图像处理工具通过独立的 REST 接口和工具页面提供表单一键提交体验。本文档聚焦于 Agent 智能体模块。

### 1.2 核心能力

| 能力 | 说明 |
|------|------|
| 智能任务规划 | 自动将复杂需求拆解为 ≤5 步可执行子任务 |
| 多模式执行 | 支持 ReAct（简单任务）和 Plan-Solve（复杂任务）两种模式 |
| 上下文窗口管理 | 多层压缩策略，支持超长对话，token 预算 75% 阈值自动触发压缩 |
| 跨会话记忆 | 跨 session 持久化记忆，Redis L1 + MySQL L2 双缓存 |
| 可扩展技能系统 | 运行时动态加载 Skill，支持通用和可选两层分类 |
| 13 个专业工具 | 图像超分、增强、分层、精修、风格转换、电商场景等 |
| 实时流式通信 | SSE 协议，支持心跳保活、超时处理、连接异常监控 |
| 多模态支持 | 图片理解与生成，支持视觉模型通道 |

### 1.3 技术架构

```
┌─────────────────────────────────────────────────────────────────┐
│                        前端 (Next.js 16)                         │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌────────────────┐  │
│  │ 对话界面 │  │ 工具页面 │  │ 项目管理 │  │ Redux 状态管理 │  │
│  └──────────┘  └──────────┘  └──────────┘  └────────────────┘  │
└──────────────────────────┬──────────────────────────────────────┘
                           │ SSE (Server-Sent Events)
┌──────────────────────────┴──────────────────────────────────────┐
│                     后端 (Spring Boot 3.2.2)                      │
│  ┌─────────────────────────────────────────────────────────────┐ │
│  │                    GenieController                           │ │
│  │            POST /AutoAgent (SSE 流式调度入口)                  │ │
│  └──────────────────────────┬──────────────────────────────────┘ │
│                             │                                    │
│  ┌──────────────────────────┴──────────────────────────────────┐ │
│  │                  AgentHandlerFactory                         │ │
│  │              (策略模式，根据 AgentType 路由)                    │ │
│  └──────────────┬───────────────────────────────┐               │
│                 │                               │               │
│  ┌──────────────┴──────────┐  ┌─────────────────┴──────────┐   │
│  │   ReactHandlerImpl      │  │  PlanSolveHandlerImpl     │   │
│  │   (AgentType.REACT)     │  │  (AgentType.PLAN_SOLVE)   │   │
│  │                         │  │                           │   │
│  │  ReactImplAgent         │  │  PlanningAgent            │   │
│  │  └─ think() → act()     │  │  └─ 任务规划              │   │
│  │                         │  │  ExecutorAgent            │   │
│  │                         │  │  └─ 逐步执行              │   │
│  │                         │  │                           │   │
│  │  SummaryAgent           │  │  SummaryAgent             │   │
│  │  └─ 最终总结            │  │  └─ 最终总结              │   │
│  └─────────────────────────┘  └───────────────────────────┘   │
│                                                                  │
│  ┌──────────────────────────────────────────────────────────┐   │
│  │                    基础设施层                                │   │
│  │  ┌──────────────┐ ┌──────────────┐ ┌──────────────────┐  │   │
│  │  │ 上下文压缩    │ │ 跨会话记忆    │ │ Skill 技能系统   │  │   │
│  │  │ (滑动窗口+   │ │ (Redis+MySQL │ │ (动态加载+注入)  │  │   │
│  │  │  ObsMasking) │ │  双缓存+CAS) │ │                  │  │   │
│  │  └──────────────┘ └──────────────┘ └──────────────────┘  │   │
│  │  ┌──────────────┐ ┌──────────────┐ ┌──────────────────┐  │   │
│  │  │ 工具系统      │ │ LLM 客户端    │ │ SSE 输出器       │  │   │
│  │  │ (13个工具)   │ │ (OpenAI兼容) │ │ (流式事件推送)   │  │   │
│  │  └──────────────┘ └──────────────┘ └──────────────────┘  │   │
│  └──────────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────────┘
```

---

## 2. 核心架构设计

### 2.1 Agent 状态机

所有 Agent 继承自 `BaseAgent`，共享统一的状态机：

```
                    ┌──────────────────────┐
                    │        IDLE          │
                    │     (初始空闲)        │
                    └──────────┬───────────┘
                               │ run(query)
                               ▼
                    ┌──────────────────────┐
                    │       RUNNING        │
                    │  (step 循环执行中)     │
                    └─────┬──────────┬─────┘
                          │          │
              任务完成    │          │  异常
                          ▼          ▼
                    ┌─────────┐ ┌─────────┐
                    │FINISHED │ │  ERROR  │
                    │(任务完成)│ │(异常终止)│
                    └─────────┘ └─────────┘
```

### 2.2 主循环流程 (BaseAgent.run)

```
用户请求
  │
  ├─ 1. 构建用户消息，注入附件信息
  │     └─ 多模态模式：图片 URL 传入视觉通道
  │
  ├─ 2. 进入 step 循环 (currentStep < maxSteps)
  │     │
  │     ├─ 2a. Observation Masking（选择性折叠旧工具输出）
  │     │
  │     ├─ 2b. Context Compression（token 超 75% 阈值时触发摘要压缩）
  │     │
  │     └─ 2c. step() 执行单步逻辑
  │           │
  │           └─ think() → act()（ReAct 模式）
  │               plan() → execute()（Plan-Solve 模式）
  │
  └─ 3. 循环结束 → 返回最终结果
```

### 2.3 设计模式

| 模式 | 应用场景 |
|------|----------|
| **模板方法** | `BaseAgent.run()` 定义主循环骨架，子类实现 `step()` / `think()` / `act()` |
| **策略模式** | `AgentHandlerFactory` 通过 `support()` 方法匹配不同 AgentType |
| **建造者模式** | `AgentContext`、`Message`、`ToolOutput` 等使用 Builder 构建 |
| **工厂模式** | `Message` 提供 `userMessage()`、`systemMessage()`、`toolMessage()` 等静态工厂 |
| **命令模式** | `PlanningTool` 使用 `commandHandlers` Map 分发不同命令 |
| **双缓存模式** | `ConversationContextMemoryService` 使用 Redis L1 + MySQL L2 |

---

## 3. 多智能体系统

### 3.1 两种执行模式

系统根据用户请求复杂度自动选择执行模式：

| 模式 | AgentType | 适用场景 | 核心 Agent |
|------|-----------|----------|------------|
| **ReAct 模式** | REACT(5) | 简单对话、单步图像处理 | ReactImplAgent |
| **Plan-Solve 模式** | PLAN_SOLVE(3) | 多步骤复杂任务 | PlanningAgent + ExecutorAgent |

**模式决策逻辑**：前端通过 `deepThink` 参数控制，`deepThink == 0` 使用 ReAct 模式，否则使用 Plan-Solve 模式。

### 3.2 ReAct 模式（ReactImplAgent）

采用 **Think-Act-Observe** 循环，适合简单直接的任务：

```
用户: "帮我把这张图片放大2倍"
  │
  ▼
┌─────────────────────────────────────────────────────────┐
│  think()                                                 │
│  ├─ 注入 Skill 快照（若匹配）                             │
│  ├─ 追加跨会话记忆块                                      │
│  ├─ 计量上下文窗口（SSE 推送 context_usage）              │
│  └─ 调用 LLM askTool() → 获取 toolCalls                   │
│     输出: tool_thought SSE 事件                           │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  act()                                                   │
│  ├─ ① 推送工具 running 状态 (tool_status SSE)             │
│  ├─ ② 并发执行工具 (executeToolsRaw)                      │
│  ├─ ③ 判断成功/失败                                      │
│  ├─ ④ 推送终态 (tool_status: success/failed)              │
│  ├─ ⑤ 推送工具产物 (image/file/tool_result SSE)           │
│  └─ ⑥ 写入 LLM 记忆                                      │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
                    (循环回到 think())
```

**关键特性**：
- 排除 React 模式不需要的工具：`image_ocr_tool`（视觉模型自带分析能力）
- 工具状态机：`RUNNING → SUCCESS/FAILED`，通过 `tool_status` SSE 事件通知前端
- 失败检测：优先读取 `ToolOutput.failed` 标志，兜底做字符串匹配
- 工具产物通过 `ToolOutput` 统一协议推送

### 3.3 Plan-Solve 模式（PlanningAgent + ExecutorAgent）

采用 **Plan-then-Execute** 架构，适合复杂多步骤任务：

```
用户: "帮我做一张电商海报：先用这张产品图，生成白底精修图，再做成618促销海报"
  │
  ▼
┌─────────────────────────────────────────────────────────┐
│  阶段一: 初始规划 (PlanningAgent)                         │
│  ├─ 注入 SOP 提示词                                       │
│  ├─ 规划前缀: "我需要你帮我规划执行以下任务: ..."          │
│  └─ 调用 PlanningTool 创建计划:                            │
│      Step 1: 电商产品精修 [in_progress]                    │
│      Step 2: 电商宣传海报 [not_started]                    │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  阶段二: 迭代执行                                         │
│  ┌─────────────────────────────────────────────────┐    │
│  │  循环: 获取当前任务 → 执行 → 更新计划 → 规划下一步  │    │
│  │                                                   │    │
│  │  ExecutorAgent (每个子任务创建独立实例)              │    │
│  │  ├─ generateDigitalEmployee() 选择数字员工         │    │
│  │  ├─ think() → act() 执行当前任务                    │    │
│  │  └─ 产出: task_summary / task_thought SSE          │    │
│  │                                                   │    │
│  │  多任务并发: 子任务用 <sep> 分隔时，创建多个          │    │
│  │  ExecutorAgent 通过 CountDownLatch 同步            │    │
│  │                                                   │    │
│  │  终止条件:                                         │    │
│  │  ├─ 计划返回 "finish"                              │    │
│  │  ├─ 达到最大步数                                    │    │
│  │  └─ 状态变为 ERROR                                 │    │
│  └─────────────────────────────────────────────────┘    │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  阶段三: 总结 (SummaryAgent)                              │
│  ├─ 截断超长消息（messageSizeLimit）                      │
│  ├─ 注入 {{taskHistory}}、{{query}}、{{fileNameDesc}}    │
│  ├─ 调用 LLM (temperature=0.01, 非流式)                   │
│  ├─ 解析: 以 $$$ 分隔符拆分 summary 和文件列表            │
│  └─ 输出: TaskSummaryResult (含 summary、files、usage)    │
└─────────────────────────────────────────────────────────┘
```

### 3.4 Agent 对比

| 维度 | ReAct 模式 | Plan-Solve 模式 |
|------|-----------|----------------|
| 适用场景 | 简单对话、单步操作 | 多步骤复杂任务 |
| 流程 | Think-Act-Observe 循环 | Plan → Execute → Summarize |
| 输出方式 | 流式输出 (stream=true) | 非流式输出 (stream=false) |
| 工具执行 | executeToolsRaw（保留原始对象） | executeTools（返回 String） |
| 数字员工 | 通过 context 透传 | 每子任务前调用 generateDigitalEmployee |
| 上下文清理 | 不清理 | 支持 clearToolMessage 配置 |
| 最大步数 | 10 | 可配置 |

### 3.5 SummaryAgent（总结代理）

所有模式在任务完成后都会调用 SummaryAgent 生成最终总结：

- **输入**：完整的消息历史（含工具调用记录）
- **处理**：截断超长消息，注入任务历史和查询信息
- **输出**：结构化总结（含文件列表和 token 用量）
- **参数**：temperature=0.01（极低温度，保证输出一致性）

---

## 4. 上下文窗口管理

### 4.1 双层计量体系

系统采用用户层和系统层双层窗口计量：

| 层级 | 指标 | 分母 | 用途 |
|------|------|------|------|
| **用户层** | `contextUsagePercent` | `modelWindow`（模型窗口大小） | UI 圆环展示，用户可见 |
| **系统层** | `runtimeUsage` | `runtimeBudget`（运行时预算） | 驱动压缩触发、记忆注入策略 |

**预算策略**：
- 分离窗口模型（如 Gemini）：`runtimeBudgetRatio = 1.0`（使用全窗口）
- 共享窗口模型（如 GPT-4）：`runtimeBudgetRatio = 0.65`（预留 35% 给 LLM 推理）

### 4.2 六组件分层

上下文窗口按六个组件分层计量：

```
上下文窗口 = systemBase + tools + files + skill + memory + history
```

| 组件 | 说明 | 来源 |
|------|------|------|
| `systemBase` | 系统提示词 | ToolCallPrompt / PlanningPrompt |
| `tools` | 工具定义 | availableTools 转 JSON |
| `files` | 文件清单 | FileManifestRenderer 渲染 |
| `skill` | 技能提示词 | SkillSnapshot.skillsPrompt |
| `memory` | 上下文记忆块 | contextMemoryBlock |
| `history` | 对话历史 | Memory.messages |

**输出方式**：
- SSE `context_usage` 事件（每次 think() 后实时推送）
- DB `conversation_context_metric` 表（节流写入，delta < 0.5% 跳过）

### 4.3 两级压缩策略

系统采用**先低风险后高风险**的两级压缩策略：

```
┌─────────────────────────────────────────────────────────┐
│  第一级: Observation Masking（低风险）                    │
│  ├─ 触发时机: 每轮 step() 前                              │
│  ├─ 策略: 折叠较早的冗长工具输出                           │
│  ├─ 保护: 永不 mask 最近 N 条消息                         │
│  ├─ 调试保护: 检测到 error/exception 时本轮不 mask         │
│  └─ 格式: [工具输出已折叠 | 关键: <前N字符>]              │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼ (Observation Masking 后仍超预算)
┌─────────────────────────────────────────────────────────┐
│  第二级: Context Compression（高风险）                    │
│  ├─ 触发时机: token 预算超过 75% 阈值                     │
│  ├─ 策略: Anchored Iterative Summarization               │
│  │   ┌──────────────────────────────────────┐           │
│  │   │ 原始消息: [锚点] [中间历史...] [最近N轮] │           │
│  │   │ 压缩后:   [锚点] [摘要消息] [最近N轮]   │           │
│  │   └──────────────────────────────────────┘           │
│  ├─ LLM 摘要: 结构化要点列表，每条 ≤80 字                  │
│  └─ 降级: LLM 失败时用规则提取 ASSISTANT 消息文本          │
└─────────────────────────────────────────────────────────┘
```

---

## 5. 跨会话记忆系统

### 5.1 架构设计

跨会话记忆系统采用**双缓存 + 乐观锁**架构：

```
┌─────────────────────────────────────────────────────────┐
│                    写入链路 (appendTurn)                  │
│                                                         │
│  会话结束                                                   │
│    │                                                    │
│    ├─ 1. 收集用户上传图片和 Agent 产出文件                  │
│    ├─ 2. 写入顶层 artifacts 索引                          │
│    ├─ 3. 构建新轮次 Turn，追加到 recentTurns               │
│    ├─ 4. 滑动窗口: 超过 maxRecentTurns 时压缩到 summary     │
│    ├─ 5. 提取 userPreferences（规则检测 + LLM 提取）       │
│    ├─ 6. 重新计算 tokenStats                              │
│    └─ 7. 持久化: 乐观锁 CAS 写 DB → 同步刷新 Redis         │
│                                                         │
└─────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────┐
│                    加载链路 (loadMemory)                  │
│                                                         │
│  新会话开始                                                   │
│    │                                                    │
│    ├─ Redis L1 命中 → 直接返回                            │
│    └─ Redis 未命中 → DB L2 回源 → 回填 Redis              │
│                                                         │
└─────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────┐
│                    注入链路 (injectContextMemory)          │
│                                                         │
│  计算 runtimeUsage = (summary + preferences + turns)     │
│                      / (maxInputTokens × budgetRatio)    │
│                                                         │
│  ├─ ratio < 0.80 (full):    全量注入                      │
│  ├─ 0.80 ≤ ratio < 0.90 (partial): 注入最近 6 轮          │
│  └─ ratio ≥ 0.90 (forced):  触发强制压缩后注入尾部 N 轮    │
│                                                         │
└─────────────────────────────────────────────────────────┘
```

### 5.2 System Prompt 记忆块格式

注入到 system prompt 尾部的记忆块采用 XML 结构化格式：

```xml
<USER_PREFERENCES>
  imageStyle: 科技感、简约风
  language: 中文
  outputFormat: PNG
</USER_PREFERENCES>

<CONVERSATION_MEMORY>
  <INITIAL_REQUEST>用户最初的需求描述</INITIAL_REQUEST>
  <USER_INTENT>通过对话推断的用户意图</USER_INTENT>
  <KEY_DECISIONS>用户确认的关键决策点</KEY_DECISIONS>
  <ARTIFACTS>已产出的文件列表</ARTIFACTS>
  <PENDING>待处理事项</PENDING>
</CONVERSATION_MEMORY>
```

### 5.3 强制压缩 (forceCompressMemory)

当内存注入比率超过 90% 时触发异步压缩：
- 将 `recentTurns` 除最后 `keepTail` 轮以外的部分批量压缩进 summary
- 使用 `@Async` 异步执行，不阻塞 SSE 主链路
- 压缩完成后自动更新 DB 和 Redis

---

## 6. Skill 技能系统

### 6.1 两层架构

Skill 系统采用两层目录结构，运行时动态加载注入 system prompt：

```
skills/
├── general/                  # 通用技能（默认启用，优先级 50）
│   └── planning-with-files/  # 示例：带文件规划技能
│       └── SKILL.md
│
└── selectable/               # 用户可选技能（优先级 60）
    └── baoyu-xhs-images/     # 示例：小红书图片技能
        ├── SKILL.md
        └── references/       # 可选附属文件
```

**规则**：
- 每个 skill 必须是**直接子目录**，且包含 `SKILL.md`
- `SKILL.md` 使用 YAML frontmatter，需含 `name` 和 `description`
- 同名 skill 时 `selectable/` 覆盖 `general/`（更高优先级）
- 支持通过 `skills-lock.json` 引入外部 skill 路径

### 6.2 Skill 注入流程

```
1. 每轮 think() 前扫描 skills 目录，构建 SkillSnapshot
2. 按优先级排序（selectable > general）
3. 构建 Prompt 预算降级:
   ├─ full format（含 description）→ 若超 18,000 字符
   ├─ compact format（仅 name+location）→ 若仍超
   └─ 二分截断（保留前 N 个 skill）
4. 将 skillsPrompt 注入 system prompt 尾部
5. 缓存策略: 按 sessionId + agentName 缓存，TTL 30 分钟
```

### 6.3 Skill 使用规则

Agent 被引导遵循以下规则使用 Skill：

```
1. 回复/行动前，先浏览 <available_skills> 的 <description>
2. 若有一个 skill 明显最匹配当前任务，则先调用 skill_read_tool 读取
3. 若多个 skill 都可能匹配：选择最具体的那个，只读取一个
4. 若无匹配 skill：不要读取任何 SKILL.md
5. 禁止一次性读取多个 skills
6. 当 SKILL.md 的指令与系统规则冲突时，以系统规则为准
```

### 6.4 安全机制

- **路径 containment**：SkillReadTool 校验文件路径必须在允许的 root 目录内
- **Symlink 拒绝**：拒绝符号链接文件
- **文件大小限制**：SKILL.md 和引用文件最大 256KB
- **文件类型校验**：仅允许读取文本文件

---

## 7. 工具系统

> **说明**：Agent 内部工具集与项目中的 13 个独立图像处理工具是**两个不同的模块**。Agent 内部的工具由 Agent 在 think()→act() 循环中自主调度，通过 `ToolOutput` 协议返回结果；而 13 个图像处理工具通过独立的 `POST /tool/*` REST 接口和独立页面提供，不走 Agent 调度。以下为 Agent 内部工具集。

### 7.1 工具架构

```
BaseTool (接口)
  ├─ getName()          → 工具名称
  ├─ getDescription()   → 工具描述
  ├─ toParams()         → 参数结构定义
  ├─ execute(Object)    → 执行工具
  ├─ getToolType()      → 工具产物类型
  └─ getDisplayName()   → 用户友好显示名称

ToolCollection (工具集合)
  ├─ addTool()          → 注册工具
  ├─ getTool()          → 获取工具
  ├─ execute()          → 执行工具
  └─ getDigitalEmployee() → 获取数字员工标识
```

### 7.2 Agent 内部工具清单

#### 图像生成/编辑工具

| 工具名称 | 后端实现 | 功能 | 模型服务 |
|----------|----------|------|----------|
| `seed_dream` | SeedDreamTool | 高分辨率图像编辑/生成 | Replicate |
| `nano_banana2` | NanoBanana2Tool | 文生图，风格一致性高 | Replicate |
| `gpt_image2` | GptImage2Tool | 文生图/图像编辑 | WaveSpeed |

#### 辅助工具

| 工具名称 | 后端实现 | 功能 |
|----------|----------|------|
| `image_ocr_tool` | ImageOcrTool | 多模态视觉理解（ReAct 模式自动排除，视觉模型自带分析） |
| `prompt_opt_tool` | PromptOptTool | 提示词优化（阿里云百炼） |
| `skill_read_tool` | SkillReadTool | 读取 Skill 文件 |
| `list_session_files` | ListSessionFilesTool | 查询当前会话文件清单 |
| `planning` | PlanningTool | 计划管理（仅 Plan-Solve 模式，含 create/update/mark_step/finish 命令） |

### 7.3 与独立工具集的关系

| 维度 | Agent 内部工具 | 独立图像处理工具集 |
|------|---------------|-------------------|
| **数量** | 8 个 | 13 个 |
| **调度方式** | Agent think()→act() 自动调用 | 用户手动选择工具页面，提交表单 |
| **后端入口** | Agent 内部 `executeTool()` | `POST /tool/*` 独立 REST 接口 |
| **Controller** | 无独立 Controller，Agent 内部调度 | `ToolController` |
| **前端页面** | 无独立页面，在对话中完成 | `/zh/tool/[toolId]` 独立页面 |
| **当前状态** | ✅ 已上线 | ✅ 已上线 |
| **未来规划** | 计划将工具集接入 Agent，使 Agent 能智能调度 13 个工具 | — |

### 7.3 ToolOutput 统一协议

所有工具通过 `ToolOutput` 统一返回协议与 Agent 通信：

```java
ToolOutput {
    llmResult       // 返回给 LLM 的工具结果文本（必填）
    sseEventType    // 需要推送的 SSE 事件类型
    ssePayload      // SSE payload 数据
    digitalEmployee // 数字员工标识
    failed          // 是否执行失败
    failReason      // 失败原因
}
```

**SSE 派发规则**：由 ReactImplAgent 统一解析 ToolOutput 并派发 SSE 事件，工具自身不直接调用 `printer.send()`。

### 7.4 工具执行模式

- **并发执行**：多个工具调用通过 `CountDownLatch` 并发执行
- **异步轮询**：图像处理工具采用提交任务 → 轮询状态的异步模式
- **失败处理**：优先读取 `ToolOutput.failed` 标志，兜底做字符串匹配
- **数字员工**：工具执行时根据 toolName 查找对应的 digitalEmployee 标识，透传给前端

---

## 8. 流式通信协议

### 8.1 SSE 事件类型

系统通过 SSE 协议向前端推送以下事件类型：

| 事件类型 | 说明 | 触发时机 | isFinal |
|----------|------|----------|---------|
| `tool_thought` | LLM 思考过程 | think() 调用 LLM 后 | false |
| `tool_status` | 工具执行状态 | 工具执行前后 | false |
| `tool_result` | 工具执行结果 | 工具执行完成后 | false |
| `image` | 图片产物 | 图像工具执行完成 | false |
| `file` | 文件产物 | 文件工具执行完成 | false |
| `image_ocr` | 图像 OCR 结果 | OCR 工具执行完成 | false |
| `prompt_opt_tool` | 提示词优化结果 | 优化工具执行完成 | false |
| `skill` | Skill 读取结果 | SkillReadTool 执行完成 | false |
| `task` | 子任务描述 | Plan-Solve 模式任务分发 | false |
| `task_summary` | 子任务总结 | ExecutorAgent 执行完成 | false |
| `task_thought` | 子任务思考 | ExecutorAgent think() 后 | false |
| `plan_thought` | 规划思考 | PlanningAgent think() 后 | false |
| `plan` | 计划内容 | 计划创建/更新后 | false |
| `agent_stream` | Agent 流式文本 | LLM 流式输出 | false |
| `context_usage` | 上下文窗口用量 | 每次 think() 后 | false |
| `result` | 最终结果 | 所有任务完成后 | true |

### 8.2 心跳与超时

- SSE 连接超时：3 分钟
- 心跳间隔：10 秒
- 连接监控：onCompletion / onTimeout / onError 三路监控
- 超时处理：自动关闭连接，释放资源

### 8.3 AgentResponse 结构

每次 SSE 推送的响应结构：

```java
AgentResponse {
    result          // 最终结果文本
    resultMap       // 结构化结果（含工具产物、上下文用量等）
    toolThought     // 工具思考过程
    planThought     // 规划思考过程
    plan            // 计划内容
    toolResult      // 工具结果
    task            // 当前任务描述
    taskSummary     // 任务总结
    messageId       // 消息 ID
    messageType     // 消息类型
    digitalEmployee // 数字员工标识
    isFinal         // 是否为最终消息
    usage           // Token 用量
}
```

---

## 9. 页面路由与中间件

### 9.1 路由架构

系统采用 Next.js 16 App Router，结合自定义路由中间件实现页面访问控制：

```
用户请求
  │
  ▼
┌─────────────────────────────────────────────────────────┐
│  proxy.js (Next.js 16 Proxy - 路由拦截入口)               │
│  └─ 根据 URL 匹配路由规则                                 │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  routes/middleware.js (路由中间件逻辑)                     │
│  ├─ 检查路由是否需要认证 (requiresAuth)                    │
│  ├─ 检查路由是否需要特定角色 (requiredRoles)               │
│  └─ 执行重定向或放行                                      │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  routes/guard.js (路由守卫)                               │
│  └─ 执行具体的认证和鉴权逻辑                               │
└──────────────────────────┬──────────────────────────────┘
                           │
                           ▼
┌─────────────────────────────────────────────────────────┐
│  routes/config.js (路由配置)                              │
│  ├─ 公开路由: /, /zh, /auth/*                            │
│  ├─ 需认证路由: /zh/agent, /zh/tool/*, /project/*         │
│  └─ 管理路由: /admin/* (需管理员角色)                      │
└─────────────────────────────────────────────────────────┘
```

### 9.2 页面路由表

| 路径 | 页面 | 说明 | 认证要求 |
|------|------|------|----------|
| `/` | 默认重定向 | 重定向到 `/zh` | 否 |
| `/zh` | 首页 | Hero3D + ModulesOverview + CoreCapabilities | 否 |
| `/zh/agent` | 智能体对话 | PreMessageInterface 对话界面 | 是 |
| `/zh/agent/:id` | 对话详情 | 历史对话恢复 | 是 |
| `/zh/pricing` | 定价页面 | 套餐价格展示 | 否 |
| `/zh/tool/[toolId]` | 工具页面 | 13 个工具的动态路由 | 是 |
| `/chat` | 聊天（英文） | 英文对话界面 | 否 |
| `/project` | 项目管理 | 项目列表 | 是 |
| `/project/:id` | 项目详情 | 项目详情页 | 是 |

### 9.3 认证机制

- **双 Token 机制**：Access Token（24h）+ Refresh Token（7d）
- **自动刷新**：前端 Axios 拦截器自动检测 Token 过期并刷新
- **认证方式**：手机号 + 短信验证码登录，手机号 + 密码登录（可选）
- **额外保护**：图形验证码、邀请码激活

### 9.4 状态管理

使用 Redux Toolkit 管理全局状态：

| Slice | 管理内容 |
|-------|---------|
| `authSlice` | 用户信息、Token、登录状态 |
| `projectSlice` | 当前项目、对话列表、消息历史 |

---

## 10. 使用场景

> **说明**：以下场景描述 Agent 智能体模块的使用方式（通过 `/zh/agent` 对话页面交互）。如需使用 13 个独立图像处理工具（图像超分、电商产品精修、风格转换等），请前往 `/zh/tool/[toolId]` 工具页面，通过表单提交方式使用。

### 10.1 图像编辑与生成（Agent 对话方式）

**场景描述**：用户需要通过自然语言对话完成图像编辑或生成任务。

**操作流程**：
1. 进入智能体对话页面（`/zh/agent`），上传参考图片
2. 输入需求："帮我把这张图片的背景换成海边日落"
3. Agent 自动进入 ReAct 模式，调用 SeedDreamTool 或 NanoBanana2Tool 完成图像编辑
4. 实时流式输出处理过程和最终结果

**涉及 Agent 内部工具**：SeedDreamTool、NanoBanana2Tool、GptImage2Tool

### 10.2 多步骤复杂任务

**场景描述**：用户有一个需要多步骤完成的复杂需求。

**操作流程**：
1. 进入智能体对话页面，上传相关图片
2. 输入需求："先分析这张图片的内容，然后优化我的提示词，最后生成一张更好的版本"
3. 系统自动进入 Plan-Solve 模式：
   - PlanningAgent 拆解子任务：图像分析 → 提示词优化 → 图像生成
   - ExecutorAgent 逐步执行
4. SummaryAgent 总结所有产出

**涉及 Agent 内部工具**：ImageOcrTool、PromptOptTool、SeedDreamTool

### 10.3 结合 Skill 的专业场景

**场景描述**：用户需要使用特定技能完成专业任务。

**操作流程**：
1. 进入智能体对话页面
2. 输入需求："帮我生成一组适合小红书发布的图片"
3. Agent 自动匹配 `baoyu-xhs-images` Skill，调用 SkillReadTool 读取技能说明
4. 按照 Skill 指导生成符合小红书风格的图片

**涉及 Agent 内部工具**：SkillReadTool、NanoBanana2Tool

### 10.4 文件管理与会话回顾

**场景描述**：用户需要查看当前会话中的文件，或回顾之前的操作。

**操作流程**：
1. 在对话中询问："帮我列出当前会话中所有生成的文件"
2. Agent 调用 ListSessionFilesTool 返回文件清单
3. 跨会话记忆系统自动记住用户偏好，下次对话无需重复说明

**涉及 Agent 内部工具**：ListSessionFilesTool

---

## 11. 技术指标与性能

### 11.1 性能参数

| 指标 | 数值 |
|------|------|
| 单次请求最大步数 | 10 步（ReAct），可配置（Plan-Solve） |
| SSE 连接超时 | 3 分钟 |
| SSE 心跳间隔 | 10 秒 |
| Skill 缓存 TTL | 30 分钟 |
| 上下文窗口压缩阈值 | 75% token 预算 |
| 记忆注入 full 模式阈值 | < 80% runtimeUsage |
| 记忆注入 partial 模式阈值 | 80% - 90% runtimeUsage |
| 记忆注入 forced 模式阈值 | ≥ 90% runtimeUsage |
| 工具输出暂存 TTL | 2 小时 |
| Skill 文件大小限制 | 256KB |
| 上传图片大小限制 | 10MB |

### 11.2 线程池配置

| 参数 | 值 |
|------|-----|
| 核心线程数 | 100 |
| 最大线程数 | 1000 |
| 队列类型 | SynchronousQueue（无缓冲） |
| 拒绝策略 | CallerRunsPolicy |

### 11.3 支持的 LLM 模型

| 模型名称 | 用途 | 提供商 |
|----------|------|--------|
| `qwen3.7-plus` | Planner（规划）、ReAct 推理 | 阿里云百炼 |
| `doubao-seed-2-1-pro-260628` | Executor（执行）、图像处理 | 火山引擎 Ark |
| `doubao-seed-2-0-lite-260428` | 轻量任务 | 火山引擎 Ark |
| `qwen3-vl-flash` | 多模态视觉理解 | 阿里云百炼 |

### 11.4 外部服务依赖

| 服务 | 用途 |
|------|------|
| 阿里云 RDS MySQL | 数据库 |
| 阿里云 Redis | 缓存与会话存储 |
| 腾讯云 COS | 图片对象存储 |
| 腾讯云 SMS | 短信验证码 |
| 阿里云百炼 DashScope | LLM 推理 + 图像处理 |
| 火山引擎 Ark | LLM 推理 |
| Replicate | 图像生成/编辑模型 |
| WaveSpeed | 图像生成中转 |

---

<div align="center">

**文档版本：v1.0 | 最后更新：2026-06-23**

</div>