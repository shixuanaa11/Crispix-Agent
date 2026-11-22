# Phase 2 用户体验对比：旧系统 vs 新系统

> 本文档聚焦**用户可直接感知的体验变化**，用具体注入内容和场景对比说明新系统做了什么。

---

## 1. 总览：LLM 看到的 System Prompt 变化

每一轮 think() 调用 LLM 时，system prompt 尾部会注入一段"上下文记忆块"。新旧系统注入的内容截然不同。

### 1.1 旧系统注入内容

```mermaid
flowchart TB
  subgraph OLD["旧系统 system prompt 尾部"]
    A["&lt;USER_PREFERENCES&gt;<br/>  语言偏好、图片风格...<br/>&lt;/USER_PREFERENCES&gt;"]
    B["&lt;CONVERSATION_MEMORY&gt;<br/>  &lt;INITIAL_REQUEST&gt; 首轮请求<br/>  &lt;USER_INTENT&gt; 意图摘要<br/>  &lt;KEY_DECISIONS&gt; 决策摘要<br/>  &lt;ARTIFACTS&gt; 图片索引（只有 URL + name）<br/>  压缩后的历史摘要<br/>&lt;/CONVERSATION_MEMORY&gt;"]
    A --> B
  end
  style OLD fill:#ffe0e0,stroke:#c00
```

**问题**：
- `<ARTIFACTS>` 里没有 `fileId`，LLM 无法引用已有图片做修改
- 没有任务状态图，LLM 不知道当前执行到哪一步
- 压缩后的记忆是真·有损的，尺寸/色值等信息可能丢失
- 用户偏好只在单个 conversation 内有效，换对话就没了

### 1.2 新系统注入内容

```mermaid
flowchart TB
  subgraph NEW["新系统 system prompt 尾部"]
    A2["&lt;USER_PERSONA&gt;<br/>  跨会话长期偏好（user 级）<br/>&lt;/USER_PERSONA&gt;"]
    B2["&lt;CONVERSATION_MEMORY&gt;<br/>  旧系统压缩记忆（兼容）<br/>&lt;/CONVERSATION_MEMORY&gt;"]
    C2["&lt;FACT_CARDS&gt;<br/>  ## spec（平台规格）<br/>  - [PINNED] 天猫主图尺寸: 800x800 JPG ≤3MB<br/>  ## brand（品牌）<br/>  - [PINNED] 品牌主色: #E60012 正红<br/>  ## asset（文件引用）<br/>  - banner_v1.png: fileId=file_abc123<br/>&lt;/FACT_CARDS&gt;"]
    D2["&lt;FILE_REGISTRY&gt;<br/>  ## 图片（共 3 个）<br/>  - file_abc123: banner_v1.png (image)<br/>    生成描述: 红色促销主图 800x800<br/>  - file_def456: banner_v2.png (image)<br/>    生成描述: 蓝色变体<br/>    基于: file_abc123 生成<br/>&lt;/FILE_REGISTRY&gt;"]
    E2["&lt;task_canvas&gt;<br/>  mermaid 流程图<br/>  plan ✓ → image_generation<br/>&lt;/task_canvas&gt;"]
    F2["&lt;offload_summary&gt;<br/>  工具执行摘要...<br/>&lt;/offload_summary&gt;"]
    A2 --> B2 --> C2 --> D2 --> E2 --> F2
  end
  style NEW fill:#e0ffe0,stroke:#0a0
```

**关键差异**（框内即用户能感知到的）：

| 维度 | 旧系统 | 新系统 |
|------|--------|--------|
| 图片引用 | 只有 URL，无 fileId | 有 fileId + 生成描述 + 版本链 |
| 精确事实 | 压缩后可能丢失 | FACT_CARDS 永不压缩，原样注入 |
| 任务状态 | 无 | Mermaid 图可视化当前进度 |
| 用户偏好 | 单 conversation 内有效 | 跨会话持久化，user 级 |
| 工具输出 | 长文本直接塞进上下文 | 卸载到 sandbox，只注入摘要 |

---

## 2. 场景对比：用户能直接感受到的 5 个变化

### 场景 1：修改上一轮生成的图片

**用户操作**：第一轮生成一张 banner，第二轮说"把这张图的背景改成蓝色"

```mermaid
sequenceDiagram
  participant U as 用户
  participant OLD as 旧系统
  participant NEW as 新系统

  rect rgb(255, 230, 230)
    Note over U,OLD: 旧系统行为
    U->>OLD: "把这张图的背景改成蓝色"
    OLD->>OLD: 查找 <ARTIFACTS> 块<br/>只有 URL 和文件名<br/>没有 fileId
    OLD->>OLD: ❌ 无法精确定位是哪张图<br/>随机选了上一轮的某张图
    OLD->>U: 生成了一张不相关的图
  end

  rect rgb(230, 255, 230)
    Note over U,NEW: 新系统行为
    U->>NEW: "把这张图的背景改成蓝色"
    NEW->>NEW: 查找 <FILE_REGISTRY> 块<br/>有 fileId + 生成描述 + 版本链
    NEW->>NEW: ✅ 精确找到 file_abc123<br/>知道它是"红色促销主图 800x800"
    NEW->>U: 基于 file_abc123 生成蓝色背景版本<br/>新图片 file_def456 自动关联 parent_file_id
  end
```

**用户感受**：不再出现"我明明说的是上一张图，结果给我生成了一张不知道哪来的图"的情况。

---

### 场景 2：电商设计场景——品牌色和尺寸规格

**用户操作**：先说了"我是 XX 品牌，品牌色是 #E60012，主图尺寸 800x800"，然后做了多轮竞品分析、图片生成，最后说"再生成一张主图"

```mermaid
flowchart TB
  subgraph OLD_FLOW["旧系统：30 轮后"]
    direction TB
    O1["压缩后的记忆"] --> O2["品牌色 #E60012 可能被压缩丢失"]
    O2 --> O3["LLM 用自己的默认色值生成"]
    O3 --> O4["❌ 用户：颜色不对！"]
  end

  subgraph NEW_FLOW["新系统：30 轮后"]
    direction TB
    N1["<FACT_CARDS> 永不压缩"] --> N2["[PINNED] 品牌主色: #E60012 正红"]
    N2 --> N3["[PINNED] 天猫主图尺寸: 800x800 JPG ≤3MB"]
    N3 --> N4["LLM 精确使用 #E60012 + 800x800"]
    N4 --> N5["✅ 用户：一次就对了"]
  end

  style OLD_FLOW fill:#ffe0e0,stroke:#c00
  style NEW_FLOW fill:#e0ffe0,stroke:#0a0
```

**用户感受**：不再需要反复强调"我的品牌色是 #E60012"、"尺寸是 800x800"，说了就不忘。

---

### 场景 3：跨会话记忆——用户偏好不掉

**用户操作**：在会话 A 中说了"我喜欢现代简约风格，不要用花哨的装饰"，关闭会话 A，开启会话 B。

```mermaid
flowchart TB
  subgraph OLD_PREF["旧系统"]
    P1["会话 A：用户偏好存在 JSON blob 里"] --> P2["会话 A 关闭"]
    P2 --> P3["会话 B 开启"]
    P3 --> P4["❌ 偏好丢失<br/>从头开始"]
  end

  subgraph NEW_PREF["新系统"]
    Q1["会话 A：偏好提取到 user_persona 表"] --> Q2["会话 A 关闭"]
    Q2 --> Q3["会话 B 开启 → GenieController 加载 UserPersona"]
    Q3 --> Q4["&lt;USER_PERSONA&gt; 注入到 system prompt"]
    Q4 --> Q5["✅ LLM 立即知道用户偏好"]
  end

  style OLD_PREF fill:#ffe0e0,stroke:#c00
  style NEW_PREF fill:#e0ffe0,stroke:#0a0
```

**用户感受**：换个新对话，不用再重新解释"我是谁，我喜欢什么风格"，系统自己记得。

---

### 场景 4：长任务执行——工具输出太长导致上下文溢出

**用户操作**：让 Agent 做一次竞品分析，需要抓取 5 个竞品页面，每个页面几千字。

```mermaid
flowchart TB
  subgraph OLD_CTX["旧系统：上下文爆炸"]
    direction TB
    O1["web_fetch 竞品A → 5000 字"] --> O2["web_fetch 竞品B → 6000 字"]
    O2 --> O3["web_fetch 竞品C → 4500 字"]
    O3 --> O4["上下文超出窗口 → 压缩/截断"]
    O4 --> O5["❌ 后面的竞品信息丢失"]
    O5 --> O6["❌ 分析不完整，遗漏关键竞品"]
  end

  subgraph NEW_CTX["新系统：智能卸载"]
    direction TB
    N1["web_fetch 竞品A → 5000 字"] --> N2["→ 存入 sandbox refs/xxx.md<br/>上下文只留 200 字摘要"]
    N2 --> N3["web_fetch 竞品B → 6000 字"]
    N3 --> N4["→ 存入 sandbox refs/yyy.md<br/>上下文只留 200 字摘要"]
    N4 --> N5["<offload_summary> 汇总所有竞品关键信息"]
    N5 --> N6["✅ LLM 看到完整摘要<br/>需要原文时可用 list_refs 工具读取"]
  end

  style OLD_CTX fill:#ffe0e0,stroke:#c00
  style NEW_CTX fill:#e0ffe0,stroke:#0a0
```

**用户感受**：长任务不再"烂尾"，Agent 能记住所有竞品信息，分析更完整。

---

### 场景 5：并发任务——PlanSolve 模式下子任务产物可见

**用户操作**：使用 Plan & Execute 模式，规划器拆成 3 个子任务并行执行（生成 banner、分析竞品、写文案）。

```mermaid
flowchart TB
  subgraph OLD_CONC["旧系统"]
    direction TB
    A1["子任务1：生成 banner ✅"] --> A2["子任务2：分析竞品 ✅"]
    A2 --> A3["子任务3：写文案 ✅"]
    A3 --> A4["汇总阶段"]
    A4 --> A5["❌ <session_files> 只显示 productFiles<br/>taskProductFiles 不可见"]
    A5 --> A6["❌ 汇总时看不到子任务产出的 banner"]
  end

  subgraph NEW_CONC["新系统"]
    direction TB
    B1["子任务1：生成 banner ✅"] --> B2["子任务2：分析竞品 ✅"]
    B2 --> B3["子任务3：写文案 ✅"]
    B3 --> B4["汇总阶段"]
    B4 --> B5["✅ <session_files> 同时显示<br/>productFiles + 子任务产出文件"]
    B5 --> B6["✅ <FILE_REGISTRY> 含 fileId + 描述"]
    B6 --> B7["✅ 汇总时能精确引用 banner 的 fileId"]
  end

  style OLD_CONC fill:#ffe0e0,stroke:#c00
  style NEW_CONC fill:#e0ffe0,stroke:#0a0
```

**用户感受**：Plan & Execute 模式下的子任务产物不再"消失"，汇总阶段能看到所有产物。

---

## 3. System Prompt 注入内容对比（具体文本）

### 3.1 旧系统注入的典型文本

```xml
<USER_PREFERENCES>
  - imageStyle: 现代简约
  - language: 中文
</USER_PREFERENCES>

<CONVERSATION_MEMORY>
  <INITIAL_REQUEST>
  帮我做一张天猫主图，品牌色是 #E60012，尺寸 800x800
  </INITIAL_REQUEST>

  <USER_INTENT>
  用户需要一张天猫主图，品牌色为红色调，要求简约风格
  </USER_INTENT>

  <KEY_DECISIONS>
  第1轮：生成banner_v1.png，使用红色主色调
  第2轮：用户要求修改背景为蓝色
  </KEY_DECISIONS>

  <ARTIFACTS>
  • [image] banner_v1.png - https://cos.xxx.com/abc.png (红色促销主图) (Turn 1)
  • [image] banner_v2.png - https://cos.xxx.com/def.png (蓝色背景) (Turn 2)
  </ARTIFACTS>
</CONVERSATION_MEMORY>
```

**问题**：`<ARTIFACTS>` 里没有 `fileId`，LLM 无法传 `fileId` 给图像编辑工具做精准修改。

---

### 3.2 新系统注入的典型文本

```xml
<USER_PERSONA>
  - imageStyle: 现代简约
  - language: 中文
  - domainContext: 电商设计师
  - customRules:
    • 每次先确认方案再动手
    • 图片尺寸默认 800x800
</USER_PERSONA>

<CONVERSATION_MEMORY>
  <!-- 旧系统兼容，内容同上 -->
</CONVERSATION_MEMORY>

<FACT_CARDS>
## spec（平台规格）
- [PINNED] 天猫主图尺寸: 800x800 JPG ≤3MB (来源: n_abc123)
## brand（品牌）
- [PINNED] 品牌主色: #E60012 正红 (来源: n_abc123)
## constraint（约束）
- 禁止出现竞品 logo (来源: Turn 3)
## asset（文件引用）
- 主图初版: file_abc123 - banner_v1.png (来源: Turn 1)
- 主图蓝色版: file_def456 - banner_v2.png (来源: Turn 2)
</FACT_CARDS>

<FILE_REGISTRY>
## 图片（共 2 个）
- file_abc123: "banner_v1.png" (image)
  生成描述: "红色促销主图，800x800，天猫风格，现代简约"
- file_def456: "banner_v2.png" (image)
  生成描述: "蓝色背景变体，保持其他元素不变"
  基于: file_abc123 生成
## 使用指引
- 调用图像工具时，使用 fileId（file_xxx）引用已有文件
- 如需修改某张图片，指定其 fileId 作为参考图
</FILE_REGISTRY>

<task_canvas>
```mermaid
flowchart LR
  plan["✓ Plan Updated"] --> n_1("✓ image_generation")
  n_1 --> n_2("✓ image_editing")
```
</task_canvas>
```

**关键改进**：
1. `<FILE_REGISTRY>` 有 `fileId` + 生成描述 + 版本链，LLM 能精确引用
2. `<FACT_CARDS>` 有 `[PINNED]` 标记，永不压缩，品牌色和尺寸永不丢失
3. `<USER_PERSONA>` 跨会话生效，`domainContext` 和 `customRules` 让 LLM 更懂用户
4. `<task_canvas>` 用 Mermaid 图展示当前进度，LLM 知道自己在哪一步

---

## 4. 架构层面的变化：HTTP 调用链路

### 4.1 旧系统：每轮 think() 前

```mermaid
sequenceDiagram
  participant A as Agent
  participant M as MySQL
  participant R as Redis
  participant L as LLM

  Note over A,L: 旧系统 think() 记忆注入
  A->>R: GET conversationContextMemory:{conversationId}
  alt Redis 命中
    R-->>A: 返回 ContextMemory JSON
  else Redis 未命中
    A->>M: SELECT * FROM conversation_context_memory WHERE conversation_id = ?
    M-->>A: 返回 JSON blob
    A->>R: SET 缓存
  end
  A->>A: buildSystemPromptMemoryBlock(JSON)<br/>→ <USER_PREFERENCES> + <CONVERSATION_MEMORY>
  A->>A: 拼接到 system prompt 尾部
  A->>L: askTool(messages + systemPrompt)
```

### 4.2 新系统：每轮 think() 前

```mermaid
sequenceDiagram
  participant A as Agent
  participant CI as ContextInjector
  participant MS as MemoryService
  participant SB as Sandbox
  participant M as MySQL
  participant L as LLM

  Note over A,L: 新系统 think() 记忆注入
  CI->>MS: getRestoredFactCards()
  MS-->>CI: List<FactCard>（内存缓存）
  CI->>MS: getEvents()
  MS-->>CI: events 列表（内存缓存）
  CI->>CI: buildFactCardsBlock() → <FACT_CARDS>
  CI->>FR: render(events) → <FILE_REGISTRY>
  CI->>SB: readFile(_system/canvas.mmd)
  SB-->>CI: Mermaid 图
  CI->>A: setContextMemoryBlock(完整注入块)
  A->>A: appendContextMemoryBlock()
  A->>L: askTool(messages + systemPrompt)
```

**核心差异**：
- 旧系统：1 次 Redis/MySQL 查询获取 JSON blob，JVM 内解析注入
- 新系统：多来源聚合（内存缓存 + sandbox 文件 + 规则计算），注入块更丰富

---

## 5. 总结：用户能感受到的 5 个"Aha Moment"

| # | 场景 | 旧系统体验 | 新系统体验 |
|---|------|-----------|-----------|
| 1 | **修改已生成的图片** | 找不到是哪张图，随机选一张乱改 | 精确引用 fileId，知道"这是第几轮生成的什么图" |
| 2 | **品牌色/尺寸说了不忘** | 30 轮后压缩丢失，LLM 瞎猜 | FACT_CARDS 永不压缩，`[PINNED]` 强制常驻 |
| 3 | **换对话后偏好还在** | 每次新对话都要重新解释 | 跨会话 UserPersona 自动加载 |
| 4 | **长任务不烂尾** | 上下文溢出，后面的信息丢失 | 工具输出卸载到 sandbox，只注入摘要 |
| 5 | **Plan & Execute 子任务产物可见** | 汇总阶段看不到子任务产物 | taskProductFiles 被正确渲染，产物不丢失 |