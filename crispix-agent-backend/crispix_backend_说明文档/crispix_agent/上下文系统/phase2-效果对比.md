# Phase 2 新记忆系统 vs 旧系统 —— 效果对比

## 一、LLM 最终看到的 Prompt 结构对比

### 1.1 旧系统（`ConversationContextMemoryService` / `ConversationContextMemoryServiceImpl`）

```
┌─────────────────────────────────────────────────────────────┐
│                     System Prompt（全量）                     │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  # 角色 / # 核心能力 / # 工作流程 / # 约束              │  │
│  │  {{tools}} 工具列表                                     │  │
│  │  {{files}} 当前文件列表                                 │  │
│  │  {{date}} 当前日期                                      │  │
│  │  Skills 描述（若有）                                     │  │
│  ├───────────────────────────────────────────────────────┤  │
│  │  ← 【记忆块 append 到 system prompt 尾部】               │  │
│  │  <CONVERSATION_MEMORY>                                  │  │
│  │    <USER_PREFERENCES>                                   │  │
│  │      imageStyle: 简洁写实                                │  │
│  │      language: 中文                                      │  │
│  │    </USER_PREFERENCES>                                  │  │
│  │    <SUMMARY>                                            │  │
│  │      用户要求生成电商主图，已确认尺寸 800×800...          │  │
│  │    </SUMMARY>                                           │  │
│  │  </CONVERSATION_MEMORY>                                 │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                              │
┌─────────────────────────────▼───────────────────────────────┐
│                     Message History                          │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  [user]   帮我生成一张电商主图                            │  │
│  │  [assistant] 好的，我来为您生成...                        │  │
│  │  [tool]   工具返回: {image_url: "https://..."}           │  │
│  │  [user]   【历史上传的附件】                              │  │
│  │           1. 文件名: 竞品图.jpg, fileId: file_xxx         │  │
│  │           帮我参考这张图再做一版                           │  │
│  │  [assistant] ...                                         │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
```

**问题：**
- 附件信息在 message history 里，混在用户消息中，格式不统一
- 没有文件版本链，改图时找不到上一版的 fileId
- 没有检索预算限制，LLM 可能无限制翻历史
- 记忆块和 system prompt 混在一起，KV cache 命中率不稳定

---

### 1.2 新系统（Phase 2）

```
┌─────────────────────────────────────────────────────────────┐
│           System Prompt = 基础角色 + 静态记忆规则              │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  # 角色 / # 核心能力 / # 工作流程 / # 约束              │  │
│  │  {{tools}} 工具列表                                     │  │
│  │  {{files}} 当前文件列表                                 │  │
│  │  {{date}} 当前日期                                      │  │
│  │  Skills 描述（若有）                                     │  │
│  ├───────────────────────────────────────────────────────┤  │
│  │  ## 可用场景        ← 固定规则，yml 直接配置             │  │
│  │  ## 文件操作规则    ← 固定规则，yml 直接配置             │  │
│  │  ## 记忆工具        ← 固定规则，含 {{retrieval_budget}}  │  │
│  ├───────────────────────────────────────────────────────┤  │
│  │  ← 【append 稳定块】KV Cache 友好，内容不变时复用         │  │
│  │  <user-profile>                                          │  │
│  │    用户是一名电商设计师，偏好简约暖色系...                 │  │
│  │  </user-profile>                                         │  │
│  │  <file-guide>                                            │  │
│  │    ## 当前轮次文件（可直接引用）                           │  │
│  │    - [R3·生成] file_abc "banner_v1.png" — 红色主图        │  │
│  │    - [R3·修改] file_def "banner_v2.png"                  │  │
│  │      └─ 基于 file_abc                                    │  │
│  │    ## 历史文件（共 5 个，已折叠）                          │  │
│  │    - R1: 2 个文件                                        │  │
│  │    - R2: 3 个文件                                        │  │
│  │  </file-guide>                                           │  │
│  │  <task_canvas>                                           │  │
│  │    ```mermaid                                            │  │
│  │    graph LR                                              │  │
│  │      plan["✓ Plan"] --> n1("image_generation")           │  │
│  │    ```                                                   │  │
│  │  </task_canvas>                                          │  │
│  │  <offload_summary>                                       │  │
│  │    - n_xxx: 生成了红色促销主图 800×800                    │  │
│  │  </offload_summary>                                      │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
                              │
┌─────────────────────────────▼───────────────────────────────┐
│          User Message = prepend 动态块 + 用户原文              │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  ← 【prepend 动态块】每轮重建，本轮结束后剥离             │  │
│  │  <relevant-memories>                                     │  │
│  │    - [事实] 主图尺寸: 800×800 JPG ≤3MB                   │  │
│  │    - [事实] 品牌色: #E60012 正红                          │  │
│  │    - [偏好] 风格偏好：现代简约，暖色系                      │  │
│  │    - [R3·生成] file_abc "banner_v1.png" — 红色主图        │  │
│  │    - [R3·修改] file_def "banner_v2.png" — 蓝色变体        │  │
│  │  </relevant-memories>                                    │  │
│  ├───────────────────────────────────────────────────────┤  │
│  │  帮我参考这张图再做一版                                   │  │
│  └───────────────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────────────────┘
```

**改进：**
- 文件信息有**独立 `<file-guide>` 块**，版本链清晰可见
- 记忆事实用 `- [类型] 内容` 统一格式，LLM 解析成本更低
- 固定规则放 yml 的 system prompt 里，是最稳定的 KV cache 前缀
- 动态块 prepend 到 user message，本轮结束即剥离，不污染历史
- 检索预算限制，防止 LLM 无限翻找

---

## 二、架构对比

### 2.1 旧系统架构

```
┌──────────────────────────────────────────────────────────────┐
│                     ConversationContextMemoryService           │
│                          (单一巨型类)                          │
│  ┌───────────────┐ ┌──────────────┐ ┌────────────────────┐  │
│  │  MySQL 读写    │ │  LLM 压缩     │ │  偏好提取           │  │
│  │  (JSON blob)  │ │  (同步/异步)   │ │  (关键词+LLM)       │  │
│  └───────────────┘ └──────────────┘ └────────────────────┘  │
│  ┌────────────────────────────────────────────────────────┐  │
│  │  注入逻辑：buildSystemPromptMemoryBlock()               │  │
│  │  → 构建 <CONVERSATION_MEMORY> XML 块                    │  │
│  │  → 追加到 system prompt 尾部                            │  │
│  │  → recentTurns 作为 message 对注入 history              │  │
│  └────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────┘
```

**问题：**
- 单一巨型类 1400 行，职责边界模糊
- 没有接口/实现分离
- 注入逻辑和存储逻辑耦合

---

### 2.2 新系统架构

```
┌──────────────────────────────────────────────────────────────┐
│                    Memory 层（接口+Impl 模式）                  │
│                                                               │
│  ┌──────────────────────────────────────────────────────┐    │
│  │  ContextInjector  ─ 上下文注入编排器                    │    │
│  │  ┌──────────────┐ ┌────────────────┐ ┌────────────┐  │    │
│  │  │UserPersona    │ │FileCatalog      │ │MermaidCanvas│  │    │
│  │  │Service        │ │Renderer         │ │Renderer     │  │    │
│  │  │(L3 画像)      │ │(file-guide 折叠) │ │(任务画布)    │  │    │
│  │  └──────────────┘ └────────────────┘ └────────────┘  │    │
│  │  ┌──────────────┐ ┌────────────────┐                 │    │
│  │  │RetrievalBudget│ │FactCardService │                 │    │
│  │  │Guard (预算)    │ │(事实卡持久化)   │                 │    │
│  │  └──────────────┘ └────────────────┘                 │    │
│  │  build() → InjectionResult { append, prepend }        │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                               │
│  ┌──────────────────────────────────────────────────────┐    │
│  │  MemoryPipeline  ─ 自动抽取流水线（异步）               │    │
│  │  ┌──────────────┐ ┌──────────────┐ ┌──────────────┐  │    │
│  │  │FactExtractor  │ │SceneExtractor │ │PersonaGenerator│  │    │
│  │  │(L1 事实抽取)  │ │(L2 场景摘要)  │ │(L3 画像生成)  │  │    │
│  │  └──────────────┘ └──────────────┘ └──────────────┘  │    │
│  └──────────────────────────────────────────────────────┘    │
│                                                               │
│  ┌──────────────────────────────────────────────────────┐    │
│  │  MemoryService (per-session) ─ 核心服务                │    │
│  │  ┌──────────────┐ ┌────────────────┐                 │    │
│  │  │MemoryBackend  │ │OffloadManager  │                 │    │
│  │  │(sandbox/COS)  │ │(工具输出管理)   │                 │    │
│  │  └──────────────┘ └────────────────┘                 │    │
│  └──────────────────────────────────────────────────────┘    │
└──────────────────────────────────────────────────────────────┘
```

**改进：**
- 13 个接口 + 14 个 Impl，职责清晰分离
- 所有代码在 `com.jd.genie.agent.memory` 包内
- 注入逻辑（ContextInjector）和存储逻辑（MemoryService）解耦
- 自动抽取 pipeline 异步执行，不阻塞对话

---

## 三、注入策略对比

| 维度 | 旧系统 | 新系统 |
|------|--------|--------|
| **注入点** | 单一：system prompt 尾部 | 双注入：`append`（stable）+ `prepend`（dynamic） |
| **文件管理** | 混在 message history 中 | 独立 `<file-guide>` 块，含版本链 + 折叠 |
| **记忆格式** | XML 嵌套（`<CONVERSATION_MEMORY><SUMMARY>...`） | 统一 `- [类型] 内容` 行格式 |
| **用户画像** | 结构化字段（imageStyle/language/outputFormat） | 自由文本 `<user-profile>`，更像自然语言 |
| **检索预算** | 无 | 每轮最多 3 次，防止 LLM 过度检索 |
| **防污染** | 无 | prepend 块每轮剥离，`before_save` hook 清理 |
| **KV Cache** | 记忆块追加到尾部，压缩时全量变化 | 固定规则在 yml 前缀，append 块变化时更新 |
| **任务画布** | 无 | `<task_canvas>` Mermaid 图，可视化任务进度 |
| **工具摘要** | 混在记忆压缩中 | 独立 `<offload_summary>` 块 |
| **自动抽取** | 无（仅偏好提取） | L1→L2→L3 三层 pipeline，异步执行 |

---

## 四、用户体验改进

### 4.1 图片引用：从混乱到清晰

**旧系统：**

```
[user] 【历史上传的附件】
1. 文件名: 竞品图.jpg, fileId: file_aaa
2. 文件名: 产品图.png, fileId: file_bbb
帮我参考第一张图再做一版
```

→ LLM 需要从自然语言中解析 "第一张图" = file_aaa，容易出错，尤其是在多轮对话后附件越来越多。

**新系统：**

```
<file-guide>
## 当前轮次文件（可直接引用）
- [R3·生成] file_aaa "竞品图.jpg" — 红色促销主图
- [R3·生成] file_bbb "产品图.png" — 白色背景产品图
</file-guide>
```

→ LLM 直接从 `<file-guide>` 中找到 fileId + 描述，无需猜测。

### 4.2 版本链：改图不再丢失父图

**旧系统：** 改图后不知道基于哪张图改的，再次改图时容易选错。

**新系统：**

```
<file-guide>
- [R3·生成] file_abc "banner_v1.png" — 红色主图
- [R3·修改] file_def "banner_v2.png" — 蓝色变体
  └─ 基于 file_abc
</file-guide>
```

→ 版本链清晰可见，LLM 知道 file_def 是基于 file_abc 改的。

### 4.3 检索预算：不再无限翻历史

**旧系统：** LLM 可以无限制地翻找历史消息，消耗大量 token 且容易找错。

**新系统：**

```
## 记忆工具
一轮对话内 memory_search 与 conversation_search 合计最多调用 3 次。
```

→ LLM 必须精打细算，只检索真正需要的信息。

---

## 五、架构图

```mermaid
flowchart TB
    subgraph AGENT["Agent 层（think() 每轮）"]
        direction TB
        A1["从 yml 读取 system prompt 快照"]
        A2["替换 {{files}} {{date}} {{task}}"]
        A3["Skills 注入"]
        A4["contextInjector.build()"]
        A5["append 块 → system prompt 尾部"]
        A6["prepend 块 → user message 头部"]
        A7["替换 {{retrieval_budget}}"]
        A1 --> A2 --> A3 --> A4 --> A5
        A4 --> A6
        A2 --> A7
    end

    subgraph INJECTOR["ContextInjectorImpl.build()"]
        direction TB
        B1["buildUserProfile()\nL3 自由文本画像"]
        B2["fileCatalogRenderer.render()\nfile-guide 折叠"]
        B3["canvasRenderer.render()\nMermaid 任务画布"]
        B4["offloadSummary\n工具输出摘要"]
        B5["buildRelevantMemories()\n事实卡 + 文件引用"]
        B6["budgetGuard.newTurn()\n重置检索预算"]
        B1 --> B1a["append"]
        B2 --> B1a
        B3 --> B1a
        B4 --> B1a
        B5 --> B5a["prepend"]
        B6 --> B5a
    end

    subgraph STORAGE["存储层"]
        direction LR
        C1["MySQL\nuser_persona\nfact_card"]
        C2["Sandbox\nmemory.md\nplan.md\nevents.jsonl"]
        C3["COS\n冷层备份"]
    end

    subgraph PIPELINE["MemoryPipeline（异步）"]
        direction TB
        D1["L1 FactExtractor\n每 3 轮"]
        D2["L2 SceneExtractor\n每 5 次 L1"]
        D3["L3 PersonaGenerator\n每 20 条新 fact"]
        D1 --> D2 --> D3
    end

    AGENT --> INJECTOR
    INJECTOR --> STORAGE
    AGENT -.->|"endTurn()"| PIPELINE
    PIPELINE --> STORAGE
```

---

## 六、总结

Phase 2 的核心改进可以概括为四个字：**分层清晰**。

| 层次 | 旧系统 | 新系统 |
|------|--------|--------|
| 固定规则 | 无，全部动态拼 | yml 直接配置，KV cache 最优 |
| 稳定信息 | 混在记忆块中 | `append` 块，变化时更新 |
| 动态信息 | 混在记忆块中 | `prepend` 块，每轮剥离 |
| 文件管理 | 混在 message 中 | 独立 `<file-guide>` + 版本链 |
| 记忆抽取 | 仅偏好关键词 | L1→L2→L3 三层流水线 |
| 代码组织 | 单一巨型类 | 13 接口 + 14 Impl |