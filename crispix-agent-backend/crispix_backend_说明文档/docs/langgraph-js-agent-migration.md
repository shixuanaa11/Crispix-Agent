# Crispix Agent → LangGraph.js 机制对照与迁移方案

> 盘点当前 Java 后端 Agent 实际用到的机制、工具、Skill，并映射到 LangGraph.js / LangChain.js / Deep Agents 生态。  
> **迁移基调**：ReAct 与 Plan 都改用 LangGraph 自带能力，不自研编排；记忆改用「记忆库 + LangGraph checkpointer」，现有自研三层记忆整套退役。  
> 依据：`src/main/java/com/jd/genie/agent/**`、`GenieController.buildToolCollection`、`skills/`，以及 LangGraph JS 官方文档（2026-08）。

---

## 1. 一句话画像

Crispix 是一套 **HTTP 无状态 + SSE 流式** 的电商视觉 Agent：

| 维度 | 现状 | 迁移后 |
|---|---|---|
| 编排 | 自研两条路径：**ReAct** 循环 与 **Plan-Solve**（Planner→Executor→Summary，可并行） | LangGraph 自带：`createAgent` + `todoListMiddleware` + 子智能体 |
| 工具 | OpenAI **function calling**（`type: function`） | `tool()` + zod，编码格式不变 |
| Skill | Agent Skills 规范：catalog 注入 + `skill_read_tool` 按需读 | Deep Agents **Skills**，目录原样复用 |
| 记忆 | 自研三层（短期 hydrate / 会话 Offload+MMD / 长期 Core L0–L3） | **checkpointer（短期）+ 记忆库（长期）**，自研整套退役 |
| 工作区 | `read_file` / `write_file` / `edit_file` / `bash_tool`，local 或 AGS 沙箱 | `createFilesystemMiddleware` + sandbox backend |
| HITL | 无；Skill 用自然语言提问 | 可选 `humanInTheLoopMiddleware` |
| MCP | 代码保留，运行时未注册 | `@langchain/mcp-adapters`（可选） |

前端按 `agentType` 选路径：`REACT=5`、`PLAN_SOLVE=3`。枚举里还有 `COMPREHENSIVE/WORKFLOW/ROUTER`，但 Handler 只实现了前两个。

---

## 2. 现状机制（要被替换的部分）

```mermaid
flowchart TB
  REQ["HTTP / SSE"] --> ROUTE{"agentType"}
  ROUTE -->|5 REACT| REACT["ReactImplAgent<br/>think → act 循环"]
  ROUTE -->|3 PLAN_SOLVE| PS["PlanSolveHandler"]

  PS --> P["PlanningAgent<br/>仅 planning 工具"]
  P --> E["ExecutorAgent<br/>业务工具"]
  E --> RP["PlanningAgent 再规划"]
  RP -->|finish| S["SummaryAgent"]
  RP -->|未完成| E
  E -->|多子任务| PAR["并行 slave Executor"]
  REACT --> S
```

### 2.1 ReAct（`ReactHandlerImpl` + `ReactImplAgent`）

**不是**文本标签式 ReAct（yml 明确禁止输出「思考/行动/观察」）。实现就是标准 **LLM + tools 循环**：

1. `think()`：拼 system prompt（占位符 + skills catalog）→ `llm.askTool(..., ToolChoice.AUTO)` → 拿 `tool_calls`
2. 无 tool_calls → 本步结束（视为回复用户）
3. 有 tool_calls → `act()` 执行，`role=tool` 结果写回 `messages[]`
4. `BaseAgent.run()` 循环 `step()`，直到 `FINISHED` 或 `max_steps=40`
5. `SummaryAgent` 总结整段轨迹，SSE `result` 下发

→ **可 1:1 换成 `createAgent`。**

### 2.2 Plan-Solve（`PlanSolveHandlerImpl`）

| 角色 | 类 | 工具集 | 职责 |
|---|---|---|---|
| Planner | `PlanningAgent` | **仅** `planning` | 拆任务、`mark_step` / `finish` |
| Executor | `ExecutorAgent` | 业务工具全集 | 只做当前子任务，做完即停 |
| Summary | `SummaryAgent` | 无 | 轨迹总结 + 文件列表 |

外层 while：规划 → 按 `<sep>` 拆子任务 →（单个串行 / 多个并行 slave）→ 再规划 → 存 `message_plan` checkpoint → `finish` 则 Summary。

→ **不用自研 Graph 重写**。LangGraph 自带的组合已覆盖：`write_todos` 负责计划态、`task` 子智能体负责隔离执行与并行、checkpointer 负责中断恢复。详见 §6.2。

### 2.3 Tool 编码

`LLM.java` 在 `functionCallType != struct_parse` 时把每个 `BaseTool` 编成：

```json
{
  "type": "function",
  "function": {
    "name": "<getName()>",
    "description": "<getDescription()>",
    "parameters": "<toParams()>"
  }
}
```

`toParams()` 即 JSON Schema。模型返回 OpenAI `tool_calls[]`，`act()` 按 `function.name` + `arguments` 执行。另有遗留 `struct_parse`（schema 拼进 prompt 文本解析），当前默认 **function_call**，迁移直接丢弃 struct_parse 分支。

前端 `toolIds` 可过滤生图工具（含 `"auto"` 或空 = 全开）；React 额外排除 `image_ocr_tool`。

### 2.4 Skill

1. `SkillSnapshotService` 扫 `skills/general/`（低优先级）+ `skills/selectable/`（高，同名覆盖）
2. 把规则 + `<available_skills>`（name/description/location）追加到 system prompt；超预算降级 compact 再截断（≤150 个、18000 字符）
3. 模型调 `skill_read_tool` 读 `SKILL.md`，需要时再带 `relative_path` 读 `references/`、`scripts/`
4. 安全：realpath containment、拒 symlink、单文件 256KB

→ 与 Deep Agents Skills 的 progressive disclosure 完全同构，**目录直接复用**。

### 2.5 记忆（本次迁移不搬）

现状为自研三层：短期 `messages[]` + hydrate、会话 Offload jsonl/MMD/L3 压缩、长期 Core L0–L3 + AutoRecall + pgvector，配套 `memory_search` / `conversation_search` 两个下钻工具与五段占位符注入。

**迁移决策：整套不迁移。** 短期对话交给 LangGraph checkpointer，长期偏好交给记忆库，上下文控长交给自带 summarization / context editing 中间件。细节见 §6.3。原实现细节留档在 `docs/memory-system-readme.md`，新架构不再依赖。

### 2.6 其它

| 机制 | 作用 | 迁移去向 |
|---|---|---|
| 工作区 / 沙箱 | `StorageTemplate`：local 或 AGS Sidecar | `createFilesystemMiddleware` + 自定义 backend |
| SSE 流式 | `Printer` + `SseEmitter`：tool_thought / tool_status / result | `graph.stream()` + adapter 映射，前端协议不变 |
| 数字员工 | LLM 给工具起角色名，仅用于 SSE 展示 | 无对应，做成 metadata 或砍掉 |
| 多模态 | think 阶段把上传图塞进 user message | 多模态 model + 图片 content block |
| MCP | 已写未注册 | `@langchain/mcp-adapters`（可选） |
| HITL | 无 | 可选 `humanInTheLoopMiddleware` |

---

## 3. 运行时工具清单

注册入口：`GenieController.buildToolCollection`；Planner 额外只挂 `planning`。

| name | 显示名 | 谁能调 | 迁移去向 |
|---|---|---|---|
| `planning` | — | 仅 PlanningAgent | **删除**，换 `write_todos` |
| `skill_read_tool` | Skill 加载 | React / Executor | **删除**，换 Deep Agents Skills 内置读取 |
| `bash_tool` | Bash执行 | React / Executor | 换 filesystem/sandbox 的 `execute` |
| `read_file` | 文件读取 | React / Executor | 内置 `read_file` |
| `write_file` | 文件写入 | React / Executor | 内置 `write_file` |
| `edit_file` | 文件编辑 | React / Executor | 内置 `edit_file` |
| `memory_search` | — | Core 开启时 | **删除**，交记忆库 |
| `conversation_search` | — | Core 开启时 | **删除**，交 checkpointer / 记忆库 |
| `seedDream_image_editing_tool` | SeedDream 4.5 | React / Executor | **保留**，重写为 `tool()` |
| `gptimage2_image_generation_tool` | Gpt-Image-2 | React / Executor | **保留** |
| `nanobanana2_image_generation_tool` | NanoBanana 2 | React / Executor | **保留** |
| `image_ocr_tool` | 视觉理解 | 仅 Executor | **保留** |
| `prompt_opt_tool` | 提示词优化 | React / Executor | **保留** |

代码存在但**未注册**：`web_search`、`web_fetch`、`image_search`、旧 `file_tool`、MCP 动态工具。迁移时决定是否带上。

图像工具描述里提到的 `list_session_files` **没有对应 Java 实现**，fileId 实际来自 system prompt 的 `<files>` manifest —— 迁移时要么补这个工具，要么改描述。

**结论：真正需要手写迁移的只有 5 个业务工具**（3 个生图 + 视觉理解 + 提示词优化），其余全部由自带能力覆盖或退役。

---

## 4. 工具 OpenAI schema

以下与 `LLM.java` 发出的 `tools[]` 一致。标注「保留」的是必须在 JS 侧重写的业务工具。

### 4.1 `planning`（→ 由 `write_todos` 取代）

```json
{
  "type": "function",
  "function": {
    "name": "planning",
    "description": "计划工具：创建和管理用于解决复杂任务的计划。可创建计划、更新步骤、跟踪进度。",
    "parameters": {
      "type": "object",
      "properties": {
        "command": {
          "type": "string",
          "enum": ["create", "update", "mark_step", "finish"],
          "description": "The command to execute. Available commands: create, update, mark_step, finish"
        },
        "title": { "type": "string", "description": "Title for the plan. Required for create." },
        "steps": {
          "type": "array",
          "items": { "type": "string" },
          "description": "List of plan steps. Required for create."
        },
        "step_index": { "type": "integer", "description": "Index of the step to update (0-based). Required for mark_step." },
        "step_status": {
          "type": "string",
          "enum": ["not_started", "in_progress", "completed", "blocked"],
          "description": "Status to set for a step. Used with mark_step."
        },
        "step_notes": { "type": "string", "description": "Additional notes for a step." }
      },
      "required": ["command"]
    }
  }
}
```

对照 `write_todos`：状态枚举收敛为 `pending / in_progress / completed`（少了 `blocked`），没有独立的 `finish` 命令 —— 全部 todo 完成即结束。差异处理见 §6.2。

### 4.2 `skill_read_tool`（→ 由 Deep Agents Skills 取代）

```json
{
  "type": "function",
  "function": {
    "name": "skill_read_tool",
    "description": "读取一个技能的文件内容。可传 skill_name 读取 SKILL.md；也可同时传 skill_name + relative_path 读取技能目录内引用文件；或传 file_path 按绝对路径读取。读取 SKILL.md 后若正文要求 reference，必须再调本工具传 relative_path。",
    "parameters": {
      "type": "object",
      "properties": {
        "skill_name": { "type": "string", "description": "技能名称（必须来自 <available_skills> 的 <name>）" },
        "skillName": { "type": "string", "description": "skill_name 的别名" },
        "name": { "type": "string", "description": "skill_name 的别名" },
        "relative_path": { "type": "string", "description": "相对技能目录的路径，如 references/brand_styles.md" },
        "file_path": { "type": "string", "description": "技能文件绝对路径（须来自 <location> 且在允许的 roots 内）" }
      },
      "required": ["skill_name"]
    }
  }
}
```

### 4.3 工作区四件套（→ 由 filesystem 中间件取代）

```json
{
  "type": "function",
  "function": {
    "name": "bash_tool",
    "description": "在沙箱工作区执行 Bash 命令（Python、Shell、npm 等）。命令在工作区根目录下执行。",
    "parameters": {
      "type": "object",
      "properties": { "command": { "type": "string", "description": "要执行的 Bash 命令" } },
      "required": ["command"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "read_file",
    "description": "读取工作区中指定文本文件的相对路径内容。支持 .txt、.md、.py、.json、.csv、.html 等。",
    "parameters": {
      "type": "object",
      "properties": {
        "file_path": { "type": "string", "description": "工作区内相对路径，如 _system/scenes/项目.md" }
      },
      "required": ["file_path"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "write_file",
    "description": "在工作区写入或创建文件（相对路径）。已存在则覆盖。",
    "parameters": {
      "type": "object",
      "properties": {
        "file_path": { "type": "string", "description": "相对路径" },
        "content": { "type": "string", "description": "要写入的文件内容" }
      },
      "required": ["file_path", "content"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "edit_file",
    "description": "在工作区文件中做精确字符串替换（相对路径）。old_string 须唯一匹配。",
    "parameters": {
      "type": "object",
      "properties": {
        "file_path": { "type": "string", "description": "工作区内相对路径" },
        "old_string": { "type": "string", "description": "要被替换的原文（须完全匹配）" },
        "new_string": { "type": "string", "description": "替换后的新文本" }
      },
      "required": ["file_path", "old_string", "new_string"]
    }
  }
}
```

内置工具名基本一致（`read_file` / `write_file` / `edit_file`），额外多出 `ls` / `glob` / `grep`；`bash_tool` 对应 sandbox backend 的 `execute`，需要改名或在 prompt 里对齐。

### 4.4 记忆下钻（→ 删除，交记忆库）

```json
{
  "type": "function",
  "function": {
    "name": "memory_search",
    "description": "搜索结构化长期记忆（L1），回忆用户偏好、历史事件、规则约束。",
    "parameters": {
      "type": "object",
      "properties": {
        "query": { "type": "string", "description": "搜索关键词" },
        "type": { "type": "string", "description": "可选。persona / episodic / instruction" },
        "scene_name": { "type": "string", "description": "可选。场景名精确过滤" },
        "limit": { "type": "integer", "description": "可选。默认 5，范围 1-10" }
      },
      "required": ["query"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "conversation_search",
    "description": "搜索原始对话记录（L0），查找具体消息原文、时间线、上下文细节。",
    "parameters": {
      "type": "object",
      "properties": {
        "query": { "type": "string", "description": "搜索关键词" },
        "limit": { "type": "integer", "description": "可选。默认 5，范围 1-10" }
      },
      "required": ["query"]
    }
  }
}
```

### 4.5 业务工具（保留，需在 JS 侧重写）

```json
{
  "type": "function",
  "function": {
    "name": "seedDream_image_editing_tool",
    "description": "高分辨率多功能图像生成与编辑。参数只接受 fileId（file_xxxxxx），不接受 URL。可文生图或带参考图编辑；支持 1K/2K/4K 与多种长宽比。",
    "parameters": {
      "type": "object",
      "properties": {
        "prompt": { "type": "string", "description": "生成或编辑指令（中英均可）" },
        "image_file_ids": {
          "type": "array",
          "items": { "type": "string" },
          "minItems": 0,
          "description": "参考图 fileId 数组，纯文生图可为空"
        },
        "size": { "type": "string", "description": "1K / 2K / 4K / custom（如 1920x1080）。默认建议 1K" },
        "aspect_ratio": { "type": "string", "description": "match_input_image / 1:1 / 16:9 / 9:16 等枚举" }
      },
      "required": ["prompt", "aspect_ratio", "size"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "gptimage2_image_generation_tool",
    "description": "WaveSpeed gpt-image-2：可纯文本生成，也可提供参考图 edit。参数只接受 fileId。",
    "parameters": {
      "type": "object",
      "properties": {
        "prompt": { "type": "string", "description": "图像生成提示词" },
        "image_file_ids": {
          "type": "array",
          "items": { "type": "string" },
          "minItems": 1,
          "description": "可选。参考图 fileId 数组"
        },
        "aspect_ratio": { "type": "string", "description": "1:1 / 3:2 / 16:9 等" }
      },
      "required": ["prompt"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "nanobanana2_image_generation_tool",
    "description": "Replicate Google nano-banana-2 文生图。参数只接受 fileId。",
    "parameters": {
      "type": "object",
      "properties": {
        "prompt": { "type": "string", "description": "建议英文更稳定" },
        "image_file_ids": {
          "type": "array",
          "items": { "type": "string" },
          "minItems": 1,
          "description": "可选。参考图 fileId 数组"
        },
        "aspect_ratio": { "type": "string", "description": "含 match_input_image 等枚举" }
      },
      "required": ["prompt"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "image_ocr_tool",
    "description": "图像内容解析与理解，输出结构化中文描述。不具备生成/编辑能力。参数只接受 fileId。",
    "parameters": {
      "type": "object",
      "properties": {
        "prompt": { "type": "string", "description": "对图片的提问或分析角度" },
        "image_file_id": { "type": "string", "description": "待分析图片的 fileId" }
      },
      "required": ["prompt", "image_file_id"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "prompt_opt_tool",
    "description": "接收原始提示词，经 AI 应用优化后返回更清晰有效的版本。",
    "parameters": {
      "type": "object",
      "properties": { "prompt": { "type": "string", "description": "需要调优的原始提示词文本" } },
      "required": ["prompt"]
    }
  }
}
```

### 4.6 未注册工具（可选带上）

```json
{
  "type": "function",
  "function": {
    "name": "web_search",
    "description": "联网文本搜索。根据关键词返回标题、URL 和摘要。",
    "parameters": {
      "type": "object",
      "properties": {
        "query": { "type": "string", "description": "搜索关键词" },
        "max_results": { "type": "integer", "description": "默认 5，范围 1-10" }
      },
      "required": ["query"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "web_fetch",
    "description": "抓取指定 URL。mode=markdown 正文 / branding 品牌参数 / brief 摘要。",
    "parameters": {
      "type": "object",
      "properties": {
        "url": { "type": "string", "description": "目标网页 URL" },
        "mode": { "type": "string", "enum": ["markdown", "branding", "brief"], "description": "抓取模式" }
      },
      "required": ["url"]
    }
  }
}
```

```json
{
  "type": "function",
  "function": {
    "name": "image_search",
    "description": "互联网搜图。以图搜图（image_url）或文搜图（query），二者互斥。",
    "parameters": {
      "type": "object",
      "properties": {
        "image_url": { "type": "string", "description": "以图搜图：公网 URL" },
        "query": { "type": "string", "description": "文搜图：描述文本" },
        "description": { "type": "string", "description": "以图搜图时可选文字辅助" },
        "max_results": { "type": "integer", "description": "默认 5，范围 1-10" }
      }
    }
  }
}
```

---

## 5. 实际加载的 Skill

扫描根：`skills/general/`、`skills/selectable/`。`skills-lock.json` 里的 baoyu-* / harness-engineering 等**运行时不扫描**。

| name | tier | 用途 |
|---|---|---|
| `planning-with-files` | general | Manus 式文件规划：`task_plan.md` / `progress.md` / `findings.md`。**注意**：这是 Skill 层规划，迁移后与 `write_todos` 职责重叠，需二选一（见 §6.2） |
| `baoyu-xhs-images` | selectable | 小红书/图文卡片。依赖 `prompt_opt_tool` + 生图工具。明确要求用纯文本选项提问，不要 AskUserQuestion。附属 `references/` 较多 |
| `brand-visual-keeper` | selectable | 品牌视觉管家：跨会话记品牌色/Logo/风格，生图前查档案。附属 `brand_schema.md`、`brand_styles.md` |
| `competitor-snapshot` | selectable | 竞品主图拆解（构图/色彩/促销）+ 反打建议，上传图即触发 |

frontmatter 已符合 Agent Skills 规范，**目录原样交给 Deep Agents `skills` 参数即可**。

`brand-visual-keeper` 是「跨会话记偏好」，迁移后它的持久化应该落到记忆库，而不是自己写文件。

---

## 6. 迁移方案：全部用自带能力

### 6.1 依赖与整体形态

```
deepagents                              # Skills / Filesystem / Subagents / 摘要 一站式
langchain                               # createAgent、tool()、prebuilt middleware
@langchain/langgraph                    # 运行时、checkpointer 接口
@langchain/langgraph-checkpoint-postgres # 短期记忆持久化
<记忆库>                                 # 长期偏好（Deep Agents memory / Store backend / mem0 等）
@langchain/mcp-adapters                 # 可选
```

目标形态是**一个 agent 实例**，而不是两个自研 Handler：

```ts
import { createDeepAgent } from "deepagents";
import { todoListMiddleware, summarizationMiddleware } from "langchain";
import { PostgresSaver } from "@langchain/langgraph-checkpoint-postgres";

const checkpointer = PostgresSaver.fromConnString(DB_URI);

const agent = await createDeepAgent({
  model: "doubao-seed-evolving",
  systemPrompt: CRISPIX_SYSTEM_PROMPT,
  tools: [seedDream, gptImage2, nanoBanana2, imageOcr, promptOpt],
  skills: "./skills",                 // general + selectable 原样
  subagents: [executorSubagent],      // 见 6.2
  middleware: [
    todoListMiddleware(),             // Plan 能力
    summarizationMiddleware({ ... }), // 替代 offload-L3
  ],
  checkpointer,                       // 替代 hydrate
});
```

React 与 Plan **不再是两条代码路径**：简单任务模型不写 todo 直接干（等价原 ReAct），复杂任务模型先 `write_todos` 再逐条执行（等价原 PlanSolve）。前端 `agentType` 可退化为 prompt 提示或 middleware 开关。

### 6.2 ReAct 与 Plan 的自带替代

| 现状 | 自带能力 | 说明 |
|---|---|---|
| `ReactImplAgent` think/act 循环 | `createAgent` / `createDeepAgent` | 同一个 model↔tools 循环，1:1 替代 |
| `max_steps=40` | `recursionLimit`，或 `modelCallLimitMiddleware` / `toolCallLimitMiddleware` | 后者能精确对齐「最多 N 次工具调用」 |
| `PlanningAgent` + `planning` 工具 | `todoListMiddleware()` → `write_todos` | 计划态存在 agent state，随 checkpointer 持久化 |
| 外层 while「规划→执行→再规划」 | 模型自身循环 + todo 状态驱动 | 不需要自研 while，模型每完成一条就更新 todo |
| `command=finish` | 全部 todo 置 `completed` | 没有独立 finish 命令，改判定条件 |
| `step_status=blocked` | 无对应枚举 | 用 `pending` + notes，或自定义 middleware 扩展 |
| `ExecutorAgent`（工具隔离 + 做完即停） | **子智能体**（`task` 工具 / `createSubAgentMiddleware`） | 子智能体天然「独立上下文 + 跑完返回一份结果」，正好对应「一子任务一次性执行」 |
| 并行 slave Executor | 主 agent 连发多个 `task` 调用 | 子智能体并行执行，只回传结论，比原来合并 messages 更干净 |
| Planner 只能调 `planning` | 子智能体 `tools` 白名单 | 主 agent 负责规划与调度，业务工具下放给子智能体 |
| `SummaryAgent` | 主 agent 最后一条回复 | 原来的 summary prompt 并进 system prompt；若要独立总结可再挂一个子智能体 |
| `message_plan` 断点恢复 | **checkpointer**（同 `thread_id` 续跑） | todo 状态就在 state 里，天然恢复，不需要 L1.5 判定 + 手工 load |

子智能体示例（对应原 ExecutorAgent）：

```ts
const executorSubagent = {
  name: "visual-executor",
  description: "执行单个电商视觉子任务：生图、改图、看图或提示词优化。一次只做一件事。",
  systemPrompt: EXECUTOR_PROMPT,          // 复用 yml 里的 executor system_prompt
  tools: [seedDream, gptImage2, nanoBanana2, imageOcr, promptOpt],
};
```

**Skill 层规划要去重**：`planning-with-files` 会让模型另写 `task_plan.md`，与 `write_todos` 打架。二选一 —— 建议保留 `write_todos`（状态能被前端直接渲染），把该 skill 从 `skills/general/` 移走。

### 6.3 记忆：checkpointer + 记忆库

自研三层整套退役，替换关系：

| 原能力 | 替代 |
|---|---|
| `messages[]` + hydrate + `conversation_checkpoint` + `LegacySessionHydrator` | **checkpointer**，`thread_id = conversationId`，多轮自动续 |
| Core L0–L3 + AutoRecall + pgvector + `memory_search` / `conversation_search` | **记忆库**：Deep Agents memory（`AGENTS.md` + Store backend）或外部记忆库（mem0 等），按 `userId` 命名空间 |
| Offload jsonl / refs / MMD 画布 / L1.5 / L2 | 不做。任务态由 `write_todos` 承担，大结果由子智能体隔离 + 文件系统承载 |
| observation mask + offload-L3 三级压缩 | `summarizationMiddleware`（历史摘要）+ `contextEditingMiddleware`（裁剪大工具输出） |
| 五段占位符注入（persona/scene/task_state/recall/session） | 记忆库自动注入 + todo 在 state 里，占位符体系整体去掉 |
| `RetrievalBudgetGuard`（每轮 ≤3 次检索） | `toolCallLimitMiddleware({ toolName, runLimit })` |

要点：`thread_id` 管**会话**，记忆库命名空间管**用户**。`brand-visual-keeper` 这类跨会话偏好写进记忆库，不再自己落文件。

老数据处理：不做迁移脚本。存量会话在新系统里从空 thread 开始；如需保留用户偏好，跑一次性脚本把 Core-L3 persona 导入记忆库即可。

### 6.4 Skill / 工具 / 工作区

| 现状 | 自带能力 |
|---|---|
| `SkillSnapshotService` catalog 注入 + 预算降级 | Deep Agents Skills（启动只读 frontmatter，用到才读全文） |
| `skill_read_tool` | 内置 skill 文件读取，工具可删 |
| `SkillsRootsResolver` 两 tier 同名覆盖 | 自带无 tier 概念，改为一个 skills 根目录；`selectable` 的开关用 profile 或按请求装配 |
| `BaseTool.toParams()` | `tool(fn, { name, description, schema: z.object(...) })`，编出的 function schema 与 §4 一致 |
| `toolIds` 动态开关生图工具 | 按 run context 装配 tools，或 `llmToolSelectorMiddleware` |
| `StorageTemplate` local / AGS Sidecar | `createFilesystemMiddleware` + backend；AGS 写成自定义 backend 复用现有 Sidecar |
| `bash_tool` | sandbox backend 的 `execute` |
| MCP（注释） | `@langchain/mcp-adapters` |

工具写法：

```ts
import { tool } from "langchain";
import { z } from "zod";

export const promptOpt = tool(
  async ({ prompt }) => callDashscopeApp(prompt),
  {
    name: "prompt_opt_tool",
    description: "接收原始提示词，经 AI 应用优化后返回更清晰有效的版本。",
    schema: z.object({
      prompt: z.string().describe("需要调优的原始提示词文本"),
    }),
  }
);
```

豆包等 OpenAI 兼容网关用 `ChatOpenAI({ configuration: { baseURL } })`，调用范式不变。

### 6.5 流式与可观测

| 现状 | 自带能力 |
|---|---|
| SSE `tool_thought` / `tool_status` / `result` | `agent.stream({ streamMode: ["messages", "updates"] })` + adapter 映射，**前端协议保持不变** |
| 前端 todo 进度展示 | todo 状态在 state 里，`updates` 流可直接渲染 |
| `ContextWindowMeter` | LangSmith token 统计 |
| 无轨迹回放 | LangSmith / Studio |

### 6.6 只有这些需要自己写

1. **5 个业务工具**：3 个生图 + `image_ocr_tool` + `prompt_opt_tool`
2. **AGS 沙箱 backend**：把现有 Sidecar 包成 filesystem backend
3. **SSE adapter**：LangGraph 流 → 现有 messageType
4. **fileId 机制**：`<files>` manifest 注入 + 可选补一个 `list_session_files` 工具
5. **prompt 迁移**：yml 里的 react / executor system prompt 搬过来，删掉记忆占位符

其余（ReAct 循环、Plan、Skill 加载、文件工具、上下文压缩、断点恢复、并行子任务）全部由自带能力提供。

---

## 7. 目标运行形态

```mermaid
flowchart TB
  REQ["HTTP / SSE<br/>thread_id = conversationId"] --> CP["checkpointer 恢复 state"]
  CP --> MEM["记忆库注入用户偏好"]
  MEM --> AG["createDeepAgent 主循环"]

  AG -->|简单任务| TOOLS["业务工具"]
  AG -->|复杂任务| TODO["write_todos 计划"]
  TODO --> TASK["task 子智能体<br/>visual-executor（可并行）"]
  TASK --> TOOLS
  TOOLS --> AG

  AG -.按需.-> SK["Skills 渐进读取"]
  AG -.超长.-> SUM["summarization / context editing"]

  AG --> OUT["最终回复 + 文件列表"]
  OUT --> CP2["checkpointer 落盘"]
```

---

## 8. 验收清单（按现系统行为对齐）

**基础循环（原 ReAct）**

- [ ] 同 conversation 多轮能引用第 1 轮（checkpointer 生效）
- [ ] 看图分析不调 `image_ocr_tool`（主 agent 多模态直接看）
- [ ] 生图走 function call，文本里不出现「行动：」伪格式
- [ ] 工具调用上限行为等价原 `max_steps=40`
- [ ] Skill 匹配时先读 SKILL.md，需要 reference 时继续读

**计划与执行（原 PlanSolve）**

- [ ] 复杂任务会写 todo，且状态随执行推进
- [ ] 子智能体只做单个子任务，不把后续步骤一起做完
- [ ] 多子任务能并行，结果汇总不丢
- [ ] 全部 todo 完成后给总结 + 文件列表
- [ ] 中断后同 `thread_id` 续跑，从未完成的 todo 继续
- [ ] 用户中途改做别的，不会硬套旧 todo

**记忆**

- [ ] 新 session 同用户，品牌偏好仍能命中（记忆库）
- [ ] 长对话超阈值触发摘要，尾部消息完整
- [ ] 大工具输出被裁剪，不撑爆窗口

**Skill**

- [ ] 只加载现有 4 个 skill（去重 `planning-with-files` 后为 3 个）
- [ ] `baoyu-xhs-images` 用文本选项提问，不幻想结构化选择工具
- [ ] `brand-visual-keeper` 生图前读 reference，偏好写入记忆库

---

## 9. 代码地图（迁移时对照打开）

| 主题 | 路径 |
|---|---|
| 路由 | `service/impl/AgentHandlerFactory.java`、`ReactHandlerImpl.java`、`PlanSolveHandlerImpl.java` |
| ReAct 循环 | `agent/agent/BaseAgent.java`、`ReactImplAgent.java`、`ReActAgent.java` |
| PlanSolve 角色 | `PlanningAgent.java`、`ExecutorAgent.java`、`SummaryAgent.java` |
| 工具注册 | `controller/GenieController.java` `buildToolCollection` |
| OpenAI 编码 | `agent/llm/LLM.java`（`formattedTools`） |
| 工具接口 | `agent/tool/BaseTool.java`、`ToolCollection.java` |
| 业务工具（需重写） | `agent/tool/image/*`、`imageOCR/ImageOcrTool.java`、`promptOptimization/PromptOptTool.java` |
| Skill | `agent/skill/*`、`tool/common/SkillReadTool.java` |
| 工作区 | `agent/storage/StorageTemplate.java`、`SandboxStorageTemplate.java`、`manager/AgsManager.java` |
| Prompt | `src/main/resources/application.yml` `autobots.autoagent.react/planner/executor` |
| 记忆（不迁移，仅留档） | `agent/memory/**`、`docs/memory-system-readme.md` |

---

## 10. 落地顺序

1. **搭最小 agent**：`createDeepAgent` + 5 个业务工具 + `skills/` + Postgres checkpointer，跑通单轮生图。
2. **接 SSE adapter**：映射到现有 messageType，前端不改。
3. **开 todo + 子智能体**：验证复杂任务的规划-执行-并行行为，对齐原 PlanSolve 用例。
4. **接记忆库**：品牌偏好跨会话生效，`brand-visual-keeper` 改为写记忆库。
5. **接 AGS 沙箱 backend**：文件工具从本地切到沙箱。
6. **压测控长**：调 summarization / context editing 阈值，对齐原 L3 的窗口占用曲线。
7. **老系统下线**：Java Handler、`agent/memory/**`、`planning`、`skill_read_tool`、记忆检索工具一并移除。

核心判断：现系统里真正的业务资产是 **5 个生图/视觉工具 + 4 个 Skill + 一套调教好的 prompt**，编排与记忆都是可以被自带能力替换的基础设施。迁移的重点是别把自研机制原样搬过去。

---

*文档版本：2026-08 · 对应仓库 Java Agent 实现与 LangGraph JS 文档。*
