## Progressive Disclosure（渐进式披露）在本项目的上下文与文件管理方案

本文面向 `crispix-agent-backend`（Java/Spring Boot，多 Agent + Tool 调用）说明如何**不采用“传统全量上下文堆叠”**，而是用 Progressive Disclosure（渐进式披露）来管理：

- **上下文（instructions / tools / memory）**
- **用户文件（附件、图片、后续生成的产物文件）**

并给出可直接映射到你们代码结构的落地点与实施步骤。

### 参考来源

- SwirlAI Newsletter：**Agent Skills: Progressive Disclosure as a System Design Pattern**（2026-03-11）  
  - 主要观点：将技能/能力做成分层结构，只在需要时加载，避免上下文膨胀与“lost-in-the-middle”。  
  - 链接：[`https://www.newsletter.swirlai.com/p/agent-skills-progressive-disclosure`](https://www.newsletter.swirlai.com/p/agent-skills-progressive-disclosure)
- X 链接（你提供的推文）：`https://x.com/trq212/status/2027463795355095314`  
  - 由于访问受限（HTTP 403），本文不对其具体内容做逐字复述；但方案与 SwirlAI 文中描述的三层架构一致，并结合本项目代码现状给出工程化落地。

---

## 一、为什么要用 Progressive Disclosure

SwirlAI 文章里指出两类常见问题：

- **上下文窗口不是免费的**：工具多、schema 大、文件多、历史长，会快速“吃满”上下文。
- **lost-in-the-middle**：上下文越长，模型越容易漏掉关键信息（尤其是放在中间的内容）。

你们项目当前的“传统做法”在以下位置已经显现出风险：

- 工具层：`LLM.askTool(...)` 会将 **全部工具描述 + 参数 schema** 放入一次请求中（工具多时极易膨胀）。
- 文件层：`BaseAgent.buildQueryWithAttachments(...)` 会把**附件信息直接拼进 query**；当附件多/描述长时会污染 prompt。
- 记忆层：多轮时如果把 tool 输出原样塞回 messages，会导致无效 token 激增（你们已有 `Memory.clearToolContext()`，说明也在控体积）。

Progressive Disclosure 的核心目标是：

- **让模型“知道有哪些东西”**（目录/索引层）
- 但只在“确实需要用到某一项”时，才把该项的详细内容加载进上下文

---

## 二、三层架构：Discovery → Activation → Execution（映射到本项目）

SwirlAI 将技能（Skill）拆成三层。我们把这个模式扩展到你们项目的**工具（Tool）**与**文件（File）**两条线：

### 2.1 工具（Tools）的渐进式披露

- **Layer 1: Discovery（发现）**
  - 只提供：`toolName` + 一句话 `description` +（可选）高层能力标签（如 “image/editing”、“file/read”、“search”）
  - 目的：让模型能做路由与选择，但不被 JSON schema 淹没

- **Layer 2: Activation（激活）**
  - 当模型决定“要用某个工具”时，才加载该工具的 **完整参数 schema（toParams）** 与更长说明
  - 目的：只为被选中的工具付出 schema token 成本

- **Layer 3: Execution（执行）**
  - 真正调用 `ToolCollection.execute(...)`，并将结果以“摘要 + 引用（id/url/path）”的形式写回短期上下文
  - 目的：tool 结果可用，但不把大块输出永久塞进对话

> 你们当前实现：在一次 `askTool` 里直接把 Layer 1+2 全塞进去（所有工具都带 schema）。Progressive Disclosure 要把它拆成“先给目录，再按需取 schema”。

### 2.2 文件（User Files / Product Files）的渐进式披露

你们已经有 `AgentContext.uploadFiles`（用户上传）与 `AgentContext.productFiles / taskProductFiles`（工具生成的产物）。建议同样做三层：

- **Layer 1: Discovery（文件目录）**
  - 只给模型：文件列表的“轻量元数据（manifest）”
  - 建议字段：
    - `file_id`（或你们已有的 picture/fileId）
    - `file_name`
    - `mime_type`
    - `size`
    - `short_desc`（一行）
    - `source`（upload / product）
  - 注意：**不要在这一层塞文件全文/长 OCR/长 Base64**

- **Layer 2: Activation（选择性展开）**
  - 模型明确提出“我要看哪个文件/哪一段/哪一页/哪一张图”后，再通过工具按需取回：
    - 只取必要片段（例如前 50 行、指定页、指定区域）
    - 或先取摘要/目录结构，再决定是否深入

- **Layer 3: Execution（对文件做操作）**
  - 真正执行：
    - 读取/解析（OCR、抽取表格）
    - 转换（生成报告、生成图片、再上传）
  - 回写上下文时只写：
    - “结果摘要 + 产物引用（url/fileId）”
    - 大内容落到存储（DB/对象存储/文件系统），上下文里放指针

---

## 三、结合你们现有代码：推荐的改造位置（最小侵入）

下面按“你们目前真实调用链”给出落地点（文件与类名来自仓库代码）：

### 3.1 文件入口：附件是怎么进入上下文的

当前路径大致是：

- `MultiAgentServiceImpl.buildUploadFiles(fileIds)`：把前端 `fileId` 查库转为 `FileInformation` 列表
- `GenieController.AutoAgent(...)`：将 `uploadFiles` 放进 `AgentContext`
- `BaseAgent.run(...)`：
  - `buildQueryWithAttachments(query)` 把附件信息拼在 query 后
  - 或多模态时走 `updateMemoryWithImages(...)`

**Progressive Disclosure 的改造建议：**

- 默认只注入**文件 manifest（目录）**，而不是把所有文件描述拼在 query 后面
- 当模型决定需要某个文件细节时，再通过“文件读取工具”取回（Activation）

### 3.2 工具入口：工具 schema 是怎么进入上下文的

当前路径大致是：

- `ExecutorAgent.think()` 调 `LLM.askTool(context, memoryMessages, systemMsg, availableTools, ...)`
- `LLM.askTool(...)` 里把 `tools.getToolMap().values()` 的 `toParams()` 全量格式化到请求

**Progressive Disclosure 的改造建议：**

你要实现两阶段（甚至三阶段）工具选择：

1) **Tool Discovery call（只发工具目录，不带 schema）**
   - 让模型输出：要使用的工具名 + 目的 +（可选）需要的参数字段列表
2) **Tool Activation call（只发“被选中工具”的 schema）**
   - 把该工具的 `toParams()` 发给模型，让其生成最终 `arguments`
3) **Tool Execution**
   - `ToolCollection.execute(name, args)` 执行

这样工具越多，收益越大（尤其当工具 schema 很长时）。

---

## 四、在本项目里落地 Progressive Disclosure 的“核心对象设计”

为便于工程实现，建议显式引入以下概念（可以是类/DTO，也可以先是 JSON 结构）：

### 4.1 Tool Manifest（工具目录）

示例（目录层）：

```json
{
  "tools": [
    {
      "name": "seedDream_image_editing_tool",
      "desc_1l": "高分辨率图像生成与编辑：支持多参考图、局部修补、4K。",
      "tags": ["image", "edit", "generate"]
    },
    {
      "name": "image_ocr_tool",
      "desc_1l": "对输入图片做OCR识别并返回结构化文本。",
      "tags": ["image", "ocr"]
    }
  ]
}
```

特点：只有 1 行描述，不包含 schema。

### 4.2 File Manifest（文件目录）

示例：

```json
{
  "files": [
    {
      "file_id": "pic_123",
      "file_name": "invoice.png",
      "mime_type": "image/png",
      "size": 348112,
      "short_desc": "尺寸: 1240x1754px",
      "source": "upload"
    }
  ]
}
```

### 4.3 Context Budget（上下文预算）

Progressive Disclosure 的关键不只是“分层加载”，还要有**预算与阈值**：

- 每轮最多加载几个工具 schema
- 每轮最多加载几个文件的全文/片段
- 触发“卸载/摘要/转引用”的阈值（例如：tool 输出超过 N 字符就只保留摘要）

---

## 五、执行层策略：加载、卸载与缓存（避免反复加载）

SwirlAI 文章强调：如果每次都丢弃激活层内容，下次还要用就会重复加载；更聪明的做法是做“热缓存”。

在你们项目可以用三个简单缓存：

- **Hot Tools Cache**：最近激活过的工具 schema（只缓存少量、短 TTL）
- **Hot Files Cache**：最近展开过的文件片段/摘要（短 TTL）
- **Session State**：结构化的长期状态（不必长，但要稳定）

注意：缓存不是把内容塞进 LLM 上下文；缓存是服务端持有，**按需注入**。

---

## 六、对比“传统上下文” vs “渐进式披露”的交互形态

### 传统方式（你们现在更接近）

- 每轮：system + 历史 messages + 全量工具 schema + 附件描述（可能很多） → askTool
- 问题：token 变大、延迟高、lost-in-the-middle 风险高、工具多时准确率下降

### Progressive Disclosure（推荐）

每轮拆成更小的、目的明确的调用：

1) **目录调用**：system +（少量）近期对话 + tool manifest + file manifest → 让模型选“要展开什么”
2) **激活调用**：只注入被选中的 tool schema / 文件片段 → 让模型生成调用参数或总结信息
3) **执行**：真实调用工具/读取文件 → 把“摘要+引用”写回

这会让：

- 平均 token 明显下降
- 工具多时仍能保持选择正确率
- 文件多时不会污染 prompt

---

## 七、与“Agent Skills”文件格式的关系（是否要引入 SKILL.md）

SwirlAI 文章中 Skill 的目录结构（`SKILL.md` + refs + scripts）本质是把“知识/工具/脚本”拆成三层可加载资产。

在你们项目不一定要立刻引入同款目录结构，但可以借鉴两点：

- **“发现层”只读 YAML frontmatter（name/desc）**：极低 token 成本，适合让模型做选择
- **“执行层”材料按需拉取**：例如更长的说明、示例、脚本模板

如果你们未来要把“业务能力”做成可插拔模块（像 tool 一样），引入 `SKILL.md` 结构会更自然。

---

## 八、建议的最小落地路线（不追求一次到位）

### Phase 0：只做文件的 Progressive Disclosure（最快见效）

- 把 `buildQueryWithAttachments` 改为只注入 manifest（目录）
- 增加一个“按 file_id 拉取文件详细信息/片段”的工具（或复用现有 FileTool）

### Phase 1：工具两阶段（Discovery → Activation）

- 第一次调用只给工具目录（name + 1 行 desc）
- 当模型选定 tool 后，再发该 tool 的 `toParams()` 做参数生成

### Phase 2：缓存与卸载策略

- tool 输出与文件内容默认只写摘要 + 引用
- 做 hot cache，避免反复加载

---

## 九、你们代码里已经具备的“良好基建”（可以直接复用）

- `AgentContext.uploadFiles/productFiles/taskProductFiles`：文件资产天然分层（上传 vs 产物）
- `ToolCollection`：工具执行统一入口，天然适合做“执行层”hook
- `Memory.clearToolContext()`：已经有“卸载 tool 历史”的思路，可升级为“摘要+引用”策略

---

## 十、下一步：我建议你先做的 3 个具体决定

为了把“渐进式披露”变成可实现的工程方案，你需要先定 3 件事：

1) **文件读取的最小单位是什么？**
   - 图片：按“整图/裁剪区域/ocr结果摘要”
   - 文档：按“页/段落/前 N 行”
2) **工具 schema 的激活粒度是什么？**
   - 只激活单个工具的 `toParams()`，还是激活“一组工具”（例如 image 相关工具包）
3) **回写上下文的格式是什么？**
   - 建议统一成：`Summary + Pointers`（指针包括 fileId/url/toolCallId）

