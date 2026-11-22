# Prompt 注入机制改造方案 v4.4

> 完全对标 TencentDB Agent Memory 的注入机制：三层模型、双注入点、防污染、后台任务隔离、自动记忆抽取 pipeline、**记忆检索工具**。
> **v4.4 在 v4.3 基础上修改**：去掉 `read_scenario` 工具，场景文档读取复用现有 `read_file`（同 sandbox gateway 端点，无需薄封装）。
> **本文档为设计方案，不含代码修改。**

---

## 修订说明（v4.3 → v4.4）

| # | 新增 / 修改 | 说明 |
|---|------------|------|
| 1 | 去掉 `read_scenario` 工具 | `read_file` 和 `MemoryBackend.read()` 调同一 sandbox gateway 端点，`read_scenario` 仅是前缀补全的薄封装，徒增工具选择负担。`## 可用场景` 列表改用完整路径，LLM 用 `read_file` 直接读取 |
| 2 | `## 记忆工具` 精简为两个 | 只保留 `memory_search` + `conversation_search`，`## 可用场景` 提示改为"以下场景可调用 read_file 读取详情" |

| # | 问题 | v4.0 的问题 | v4.1 的修复 |
|---|------|-------------|-------------|
| 1 | `<file-guide>` 无折叠机制 | append-only，稳定块随对话轮次持续膨胀，冲击 KV cache 稳定性 | 加"近期展开 + 早期折叠"规则，稳定块大小有上界（§3.3） |
| 2 | `[指令]` 重复注入 | 同一条指令（如"每次先确认方案再动手执行"）同时出现在 `<user-profile>` 和 `<relevant-memories>` | 明确分工：长期稳定指令进画像、不再走 recall；仅本轮/近期相关的指令走 recall（§3.6） |
| 3 | 缺主动检索工具的调用预算 | `## 记忆工具`只有召回的被动上限（5条/5秒超时），没有 `memory_search`/`read_scenario` 这类主动调用的次数限制 | 补充调用预算：一轮内合计最多 3 次（§3.5） |

> 未改动项（v4.0 已经做对，v4.1 原样保留）：`InjectionResult{append, prepend}` 双返回值设计、
> `systemPromptOverride` 后台任务隔离、召回超时自动跳过（不阻塞对话）、`## 可用场景` 按
> conversation/项目分组而非依赖未建成的 L2 自动抽取管线。这几处是 v4.0 相比之前几版的真实进步，不动。

> **关于任务画布（canvas）**：v4.0 中没有 `<task-canvas>`，v4.1 尊重这个选择，不强行加回来。
> 但这意味着"文件的状态追踪"完全落在 `<file-guide>` 一个结构上，所以 §3.3 的折叠机制
> 是必须补的，不是可选优化——没有它，v4.0 的稳定块会无上界增长。

---

## 一、TencentDB 官方注入机制（权威参考）

与 v4.0 一致，不再重复。

---

## 二、当前 Crispix 系统的核心问题

与 v4.0 一致，问题 1-6 不再重复。

---

## 三、改造后的完整注入方案

### 3.1 注入结构总览

```
┌──────────────────────────────────────────────────────────────┐
│                     SYSTEM PROMPT                            │
│                                                              │
│  [角色 & 工作流（application.yml 配置，不变）]                  │
│                                                              │
│  ════════════════ STABLE BLOCK（append）════════════════════  │
│                                                              │
│  <user-profile>                    ← L3 用户画像，极少变化     │
│    自由文本，含长期稳定指令（不再重复进 recall）                │
│  </user-profile>                                             │
│                                                              │
│  <file-guide>                     ← L2 文件目录，近期展开+折叠 │  ← v4.1 修改
│    [近期 3 轮展开] + [更早轮次折叠为一行]                       │
│  </file-guide>                                               │
│                                                              │
│  ## 可用场景                       ← L2 场景索引，动态列表（v4.4）  │
│  *以下场景可调用 read_file 读取详情*                              │
│  - _system/memory.md  （对话记忆，叙述型历史摘要）                 │
│  - _system/plan.md    （当前任务计划，plan 模式）                  │
│  - _system/scenes/手机壳618项目.md  （3 个文件，2026-07-09）       │
│  - _system/scenes/竞品分析-品牌A.md  （5 条事实，2026-07-05）     │
│                                                              │
│  ## 文件操作规则 + 记忆工具         ← 唯一规则 + 调用预算       │  ← v4.1 修改
│  - 调用工具时用 fileId，无 fileId 时用 URL                    │
│  - 检索类工具一轮最多 3 次                                    │
│  ═══════════════════════════════════════════════════════════  │
└──────────────────────────────────────────────────────────────┘

┌──────────────────────────────────────────────────────────────┐
│                   USER MESSAGE（第 N 轮）                     │
│                                                              │
│  <relevant-memories>               ← 动态块（prepend）        │
│  - [事实] 天猫主图: 800×800 JPG ≤3MB                          │
│  - [偏好] 风格：现代简约，暖色系                                │
│  - [指令] （仅本轮相关的临时指令，长期指令已在画像中）           │  ← v4.1 修改
│  - [R3·上传] file_upl003 "竞品.jpg" — 本轮参考图              │
│  - [工具] image_analysis → 产品居中，右侧价格标签               │
│  </relevant-memories>                                        │
│                                                              │
│  用户原始输入...                  ← 保存到 DB 前，上方标签被剥离 │
└──────────────────────────────────────────────────────────────┘
```

---

### 3.2 `<user-profile>` — L3 用户画像（stable，append）

与 v4.0 一致。补充一条规则（v4.1 新增）：

> **长期稳定指令直接写入画像正文，不再作为 `customRules` 走语义检索**。判定标准：
> 一条 `customRules` 如果连续 N 次（建议 N=5）语义检索命中率都很高（几乎每轮都被召回），
> 说明它不是"偶尔相关"而是"几乎总相关"，应该由 `UserPersonaService` 定期(如每日批处理)
> 把这类规则从 `customRules` 数组"晋升"进画像正文，同时从检索候选池里移除，避免重复注入。

```xml
<user-profile>
电商设计师，专做天猫 / 京东商品主图和活动 Banner，有 5 年经验。
目前正在做 618 品牌升级项目，涉及手机壳、数据线等多个品类。
工作习惯：每次先确认方案，再动手执行。偏好先给 2-3 个方向让客户选。   ← 已晋升的稳定指令，不再进 recall
沟通风格：直接、结构化，不要废话。
</user-profile>
```

---

### 3.3 `<file-guide>` — L2 文件目录（stable，近期展开 + 早期折叠）★ v4.1 核心修复

**v4.0 的问题**：append-only，没有折叠机制，稳定块随对话轮次持续膨胀。

**v4.1 修复**：

```xml
<file-guide>
[近期文件·最近 3 轮完整展示]
- [R3·上传] file_upl003 "竞品截图.jpg" — 竞品A活动页，要求参考布局
- [R2·生成] file_gen001 "banner_v1.png" — 红色天猫主图，800×800，含价格标签
- [R2·生成] file_gen002 "banner_v2.png" — 蓝色变体 [改自 file_gen001]

[更早文件·已折叠 2 个]
本对话 R1 上传了 2 个文件（产品白底图 + 品牌logo），
如需引用请调用 conversation_search 工具按轮次/关键词检索。
</file-guide>
```

**折叠规则**：

| 参数 | 说明 | 默认值 |
|------|------|--------|
| `recent_turns_window` | 完整展示的最近轮次数 | 3 |
| `max_files_hard_cap` | 展开区文件数硬上限（单轮生成多个变体时兜底，防止 3 轮窗口内文件数量爆炸） | 15 |
| 折叠触发 | 超出轮次窗口 **或** 超出硬上限，取更严格的一个 | — |
| 折叠摘要内容 | 折叠范围 + 文件数量，不含逐条明细 | — |
| 下钻方式 | `conversation_search(turn_range 或 keyword)` | — |

**行格式**（近期展开部分，与 v4.0 一致，不变）：`- [{轮次}·{来源}] {fileId} "{文件名}" — {操作意图，≤25字}`

---

### 3.4 `## 可用场景` — L2 场景索引（stable）

**对标腾讯**：`## 可用场景\n- \`path\``

```markdown
## 可用场景
*以下场景可调用 read_file 读取详情*
- `_system/scenes/手机壳618项目` — 当前项目，R1-R4，含 3 张产图、2 个上传文件
- `_system/scenes/数据线新品项目` — 历史会话，含 2 张产图、1 个竞品分析
```

**规则**：
- 只注入完整路径/名称索引，**不注入正文**（正文通过 `read_file` 工具按需拉取）
- 每行附带简短摘要（文件数量、轮次范围），让 LLM 判断是否需要展开
- 当前 session 的场景自动排在首位
- 按 `conversation_id` 或项目维度分组展示

---

### 3.5 `## 文件操作规则` — 文件使用指引（stable）

**对标腾讯**：无直接对应，腾讯没有文件操作场景。我们根据业务需要保留此块，但风格对齐腾讯的极简原则。

```markdown
## 文件操作规则
- 调用图像工具时：用 fileId（file_xxx），无 fileId 时用 URL。
- 修改某图时：传该图 fileId 作为参考图，系统自动建立版本链。
- 跨轮引用：`<file-guide>` 展开部分直接引用；已折叠文件调用 conversation_search 检索。
```

### 3.6 `## 记忆工具` — 记忆检索工具说明（stable）

**对标腾讯**：`## 记忆工具`（仅此一处，简短精确）

```markdown
## 记忆工具
- memory_search：搜索结构化记忆（事实、偏好、指令）。
- conversation_search：搜索原始对话中的文件引用与附件（包括 `<file-guide>` 已折叠的历史文件）。

一轮对话内 memory_search 与 conversation_search 合计最多调用 3 次。
```

**与腾讯的映射关系**：

| 腾讯工具 | 我们的工具 | 职责 |
|---------|-----------|------|
| `memory_search` | `memory_search` | 检索结构化记忆（`fact_card` 表） |
| `conversation_search` | `conversation_search` | 检索原始对话中的文件/附件（`artifact_produced` events + `message_session.attachments`） |
| （场景读取） | `read_file`（复用现有） | 读取场景文档全文（`## 可用场景` 列表中的完整路径） |

**调用预算的工程落地**（Java 侧计数，对应 `memory_search` 和 `conversation_search`）：

```java
public class RetrievalBudgetGuard {
    private static final int MAX_CALLS_PER_TURN = 3;

    public boolean allowRetrieval(AgentContext ctx, String toolName) {
        // 仅对 memory_search 和 conversation_search 计数
        if (!isRetrievalTool(toolName)) return true;
        if (ctx.getRetrievalCallCount() >= MAX_CALLS_PER_TURN) {
            return false; // 工具执行层直接拒绝，提示模型"预算已用完，基于现有信息回答"
        }
        ctx.incrementRetrievalCallCount();
        return true;
    }

    private boolean isRetrievalTool(String toolName) {
        return "memory_search".equals(toolName) || "conversation_search".equals(toolName);
    }
}
```

---

### 3.7 `<relevant-memories>` — L1 动态注入（prepend，每轮剥离）★ v4.1 修复指令重复

**行格式统一为 `- [type] content`**（v4.1 修正类型来源表，明确「指令」分流规则）：

| type | 含义 | 数据来源 | 注入策略 |
|------|------|---------|---------|
| `[事实]` | 精确不可变事实 | `fact_card` 表，`type=spec/brand/product/constraint` | `pinned=true` 必注入，其余按 query 语义检索 |
| `[偏好]` | 用户表达的风格/格式偏好 | `fact_card` 表，`type=preference` | 按 query 语义检索 |
| `[指令]` | **仅限未晋升的、本轮/近期相关**的执行规则 | `user_persona.customRules`，**排除已晋升进 `<user-profile>` 正文的规则**（见 §3.2） | 按 query 语义检索匹配 |
| `[R{N}·上传]` | 与本轮相关的历史文件（展开区内） | `artifact_produced` events | 按轮次和时间关联 |
| `[本轮·上传]` | 本轮新上传的文件 | `agentContext.uploadFiles` | 必注入 |
| `[工具]` | 已执行工具的关键结论 | `offload_summary` | 有则注入 |

**v4.1 修复的具体表现**：v4.0 示例里"每次先确认方案再动手执行"同时出现在 `<user-profile>` 和 `<relevant-memories>` 里——这条规则命中率接近 100%（几乎每轮都相关），按 §3.2 的晋升规则应该已经进了画像正文，`customRules` 检索池里不应该还留着它，所以 v4.1 的完整示例（见 §四）里，这条指令**只在 `<user-profile>` 出现一次**。

```xml
<relevant-memories>
- [事实] 天猫主图尺寸: 800×800 JPG ≤3MB，需含限时角标（618期间）
- [事实] 品牌主色: #E60012 正红（RGB 230,0,18）
- [事实] 品牌字体: 思源黑体
- [偏好] 风格偏好：现代简约，暖色系
- [R3·上传] file_upl003 "竞品截图.jpg" — 竞品A活动页，本轮参考图
- [本轮·上传] file_upl004 "新产品图.png" — 新款手机壳，深紫色哑光
- [工具] image_analysis(file_upl003) → 产品居中，右侧价格标签，深色渐变背景
</relevant-memories>
```

> 如果某轮确实有一条"本次任务专属、不适用于其他任务"的临时指令（比如"这次的图不要加价格标签"），
> 这种就正常走 `[指令]` 进 recall——§3.2 的晋升机制只处理"几乎总是适用"的规则，不影响任务专属指令。

---

### 3.8 历史消息中的附件格式

与 v4.0 一致，不再重复。

---

## 四、完整 prompt 示例（第 4 轮调用，v4.1 版）

### System Prompt（第 4 轮）

```
# 角色
你是图像任务执行专家...

<user-profile>
电商设计师，专做天猫 / 京东商品主图和活动 Banner，有 5 年经验。
目前正在做 618 品牌升级项目，涉及手机壳、数据线等多个品类。
工作习惯：每次先确认方案，再动手执行。偏好先给 2-3 个方向让客户选。
沟通风格：直接、结构化，不要废话。
</user-profile>

<file-guide>
[近期文件·最近 3 轮完整展示]
- [R3·上传] file_upl003 "竞品截图.jpg" — 竞品A活动页，要求参考布局
- [R2·生成] file_gen001 "banner_v1.png" — 红色天猫主图，800×800，含价格标签
- [R2·生成] file_gen002 "banner_v2.png" — 蓝色变体 [改自 file_gen001]

[更早文件·已折叠 2 个]
本对话 R1 上传了 2 个文件（产品白底图 + 品牌logo），
如需引用请调用 conversation_search 工具检索。
</file-guide>

## 可用场景
*以下场景可调用 read_file 读取详情*
- `_system/scenes/手机壳618项目` — 当前项目，R1-R4，含 3 张产图、2 个上传文件
- `_system/scenes/数据线新品项目` — 历史会话，含 2 张产图、1 个竞品分析

## 文件操作规则
- 调用图像工具时：用 fileId（file_xxx），无 fileId 时用 URL。
- 修改某图时：传该图 fileId 作为参考图，系统自动建立版本链。
- 跨轮引用：<file-guide> 展开部分直接引用；已折叠文件调用 conversation_search 检索。

## 记忆工具
- memory_search：搜索结构化记忆（事实、偏好、指令）。
- conversation_search：搜索原始对话中的文件引用与附件。

一轮对话内 memory_search 与 conversation_search 合计最多调用 3 次。
```

### Messages（第 4 轮）

```
USER(R1):
[R1·上传] file_upl001 "产品白底图.png" — 手机壳商品图，白底正面
[R1·上传] file_upl002 "品牌logo.png" — 白色版 LOGO
帮我做天猫618促销主图

ASSISTANT(R1): 收到，我来分析图片并生成主图...
USER(R2): 再来个蓝色版本
ASSISTANT(R2): 好的，生成蓝色变体...
USER(R3):
[R3·上传] file_upl003 "竞品截图.jpg" — 竞品A活动页截图
帮我分析竞品，参考这个布局重新做
ASSISTANT(R3): 竞品布局特点：产品居中，右侧价格标签，深色渐变背景...

USER(R4):
<relevant-memories>
- [事实] 天猫主图尺寸: 800×800 JPG ≤3MB，需含限时角标（618期间）
- [事实] 品牌主色: #E60012 正红（RGB 230,0,18）
- [事实] 品牌字体: 思源黑体
- [偏好] 风格偏好：现代简约，暖色系
- [R3·上传] file_upl003 "竞品截图.jpg" — 竞品A活动页，本轮参考图
- [工具] image_analysis(file_upl003) → 产品居中，右侧价格标签，深色渐变背景，底部CTA
</relevant-memories>

好的现在用竞品布局风格重新生成一版
```

> 与 v4.0 示例的差异：**"每次先确认方案，再动手执行"这条指令不再出现在 `<relevant-memories>` 里**，
> 因为它已经在 `<user-profile>` 里了（§3.2 晋升机制）。

---

## 五、与腾讯方案的精确对比（v4.1 更新）

| 维度 | TencentDB | v4.1 | v4.2 |
|------|-----------|------|------|
| 动态注入位置 | user message 头部 | user message 头部 ✓ | 不变 |
| L1 类型体系 | `[事实]` `[偏好]` `[指令]` | 三分类，指令去重 ✓ | 不变 |
| L2 文件目录 | 无独立概念 | `<file-guide>` 近期展开+折叠 ✓ | 不变 |
| L2 场景索引 | `## 可用场景` | 附文件数量+来源摘要 ✓ | 不变 |
| 记忆工具名 | `memory_search` / `conversation_search`（场景读取复用 `read_file`） | 去掉冗余工具 ✓ | 不变 |
| 主动检索预算 | 一轮 ≤3 次 | 一轮 ≤3 次 ✓ | 不变 |
| 被动召回上限/超时 | 5条/5秒超时自动跳过 | 5条/5秒超时自动跳过 ✓ | 不变 |
| 后台任务隔离 | `systemPromptOverride` | `systemPromptOverride` ✓ | 不变 |
| 双返回值设计 | `{prepend, append}` | `InjectionResult{append, prepend}` ✓ | 不变 |
| **L1 自动事实提取** | **每 5 轮 LLM 提取** | **无** | **每 5 轮 LLM 提取 ✓** |
| **L2 自动场景归纳** | **LLM 自动归纳** | **无** | **每 10 次 L1 LLM 归纳 ✓** |
| **L3 自动画像更新** | **每 50 条记忆 LLM 生成** | **无** | **每 50 条新 fact_card LLM 更新 ✓** |
| **首次预热** | **1→2→4→…→N** | **无** | **1→2→4→…→N ✓** |
| **空闲触发** | **600s idle** | **无** | **600s idle ✓** |

---

## 六、架构改造要点

与 v4.0 §6.1-6.3、§6.5 一致，不再重复。

### 6.4 后台任务隔离：`systemPromptOverride`

与 v4.0 一致，不再重复。

### 6.6 长期指令晋升批处理（v4.1 新增）

```java
// UserPersonaService 新增方法，定期（如每日）扫描
public class InstructionPromotionJob {

    private static final int PROMOTION_HIT_THRESHOLD = 5; // 连续命中次数阈值

    @Scheduled(cron = "0 0 3 * * ?") // 每天凌晨跑一次，非实时路径
    public void promoteStableInstructions() {
        for (UserPersona persona : userPersonaService.listActive()) {
            for (CustomRule rule : persona.getCustomRules()) {
                if (rule.getRecentHitCount() >= PROMOTION_HIT_THRESHOLD) {
                    userPersonaService.promoteToProfile(persona.getUserId(), rule);
                    // 晋升后：写入 domainContext/profile 正文，
                    // 并从 customRules 检索候选池移除，避免 §3.6 重复注入
                }
            }
        }
    }
}
```

---

## 七、需要改动的组件清单（v4.1 更新）

### P0：核心架构改造（在 v4.0 基础上新增/修改）

| 序号 | 组件 | 改动内容 |
|------|------|---------|
| 1-9 | 同 v4.0 | 不再重复 |
| 10 | `FileCatalogRenderer` | **修改**：新增折叠逻辑（近 3 轮展开 + 早期折叠 + 文件数硬上限 15），不再是纯 append-only。`## 可用场景` 附带文件/附件摘要 |
| 11 | `RetrievalBudgetGuard` | **新增**：对 `memory_search` / `conversation_search` 做调用计数与预算拦截（一轮 ≤3 次） |
| 12 | `UserPersonaService` | **修改**：`customRules` 增加 `recentHitCount` 字段，供晋升判定使用 |
| 13 | `InstructionPromotionJob` | **新增**：定时批处理，把高命中率指令从 `customRules` 晋升进 `<user-profile>` 正文 |
| 14 | `ContextInjector.buildRelevantMemories()` | **修改**：`[指令]` 检索候选池排除已晋升规则，避免重复注入 |

### P1：自动抽取 pipeline（v4.2 新增）

| 序号 | 组件 | 改动内容 |
|------|------|---------|
| 15 | `MemoryPipeline` | **新增**：抽取调度器，管理 L1/L2/L3 的触发节奏。`@Async` 异步执行，不阻塞对话 |
| 16 | `SceneExtractor` | **新增**：L2 场景归纳器，`systemPromptOverride` 隔离。输入 conversation 的 fact_card，输出场景名称+摘要 |
| 17 | `PersonaGenerator` | **新增**：L3 画像生成器，`systemPromptOverride` 隔离。输入用户所有 fact_card，输出 `<user-profile>` 自然语言正文 |
| 18 | `FactCardService` | **新增**：封装 `upsertBatch()` 和 `countNewSinceLastPersona()` |
| 19 | `FactCardMapper` | **修改**：新增 `selectByKey()`、`countByUserIdAfter()` 方法 |
| 20 | `ConversationContextMemoryService.appendTurn()` | **修改**：末尾增加 `memoryPipeline.endTurn()` 调用 |
| 21 | `GenieConfig` | **修改**：新增 `memory.pipeline.*` 配置段（8 个新字段） |
| 22 | `UserPersonaService` | **修改**：新增 `updatePersona(userId, personaText)` 方法 |

### P2：语义检索（Phase 4-B，暂不实施）

| 序号 | 组件 | 改动内容 |
|------|------|---------|
| 23 | `SemanticRecallService` | **新增**：向量检索或 BM25 检索，按用户 query 语义匹配最相关的 fact_card |
| 24 | `ContextInjector.buildRelevantMemories()` | **修改**：`[事实]` 从"全量 pinned"改为"pinned + 语义检索 top 5" |

---

## 八、数据流总结（v4.1 更新指令流转部分）

```
user_persona 表
  ├─ domainContext, imageStyle, language, outputFormat, 已晋升指令
  │   → UserPersonaService.buildPersonaBlock()
  │   → <user-profile>（L3，stable，append）
  │
  └─ customRules（JSON 数组，排除已晋升项）
      → 语义检索匹配
      → [指令] 进 <relevant-memories>（L1，dynamic，prepend）
      → recentHitCount 达标 → InstructionPromotionJob 晋升 → 从此数组移除    ← v4.1 新增闭环

fact_card 表 / artifact_produced events / offload_summary
  与 v4.0 一致，不再重复。

<file-guide> 折叠
  近 3 轮 + 文件数硬上限 15 → 展开展示
  更早 → 折叠为一行摘要，conversation_search 按需检索                      ← v4.1 新增

conversation 分组
  └─ 按 conversation_id 归档 → ## 可用场景（L2，stable，append）
     每行附带文件数量 + 来源摘要（"R1-R4，含 3 张产图、2 个上传文件"）
     正文通过 read_file 按需拉取（## 可用场景 列表中的完整路径）

自动抽取 pipeline（v4.2 新增）
  每轮 endTurn() → MemoryPipeline
    ├─ 累积 N 轮 → L1 FactExtractor → upsert fact_card 表
    ├─ 累积 M 次 L1 → L2 SceneExtractor → 更新 ## 可用场景
    └─ 累积 K 条新 fact → L3 PersonaGenerator → 更新 user_persona 表
  全部异步执行，不阻塞对话。systemPromptOverride 隔离。              ← v4.2 新增
```

---

*方案版本：v4.2 | 基于 v4.1 新增自动记忆抽取机制 | 评审状态：待确认*
*v4.2 新增：自动记忆抽取（L1 事实提取 + L2 场景归纳 + L3 画像更新），对标腾讯的 pipeline 触发节奏。*
*v4.1 修订人备注：本版本保留 v4.0 的三处真实进步（双返回值设计、后台任务隔离、召回超时降级），
修复了两处问题（`<file-guide>` 无界增长、`[指令]` 重复注入），并补充了 v4.0 缺失的主动检索调用预算。*

---

## 九、自动记忆抽取机制（v4.2 新增）

> 对标 TencentDB 的 `pipeline.everyNConversations: 5`、`persona.triggerEveryN: 50` 触发节奏。

### 9.1 三层抽取总览

```
每轮对话结束
    │
    ├─ ① L1 事实提取（每 N 轮触发，默认 N=5）
    │   ├─ 输入：最近 N 轮的对话文本
    │   ├─ 执行：FactExtractor（规则 + LLM 双通道）
    │   ├─ 去重：同 fact_key + type 的已有事实 → upsert
    │   └─ 输出：写入 fact_card 表，pinned 由内容语义自动判定
    │
    ├─ ② L2 场景归纳（每 M 次 L1 触发，默认 M=10）
    │   ├─ 输入：当前 conversation 的 fact_card 列表 + 对话摘要
    │   ├─ 执行：LLM 归纳为场景块（scene_name + 摘要 + 关键文件列表）
    │   └─ 输出：更新 ## 可用场景 索引
    │
    └─ ③ L3 画像更新（每 K 条新记忆触发，默认 K=50）
        ├─ 输入：user 的所有 fact_card + 所有 conversation 的场景摘要
        ├─ 执行：LLM 生成/更新 user_persona 表
        └─ 输出：更新 <user-profile> 正文
```

### 9.2 触发节奏

| 层级 | 触发条件 | 默认值 | 对标腾讯 |
|------|---------|--------|---------|
| L1 事实提取 | 累积 `N` 轮未抽取 | 5 轮 | `pipeline.everyNConversations: 5` |
| L1 首次预热 | 新 session 从第 1 轮开始，指数递增（1→2→4→…直到 N） | — | `pipeline.enableWarmup: true` |
| L1 空闲触发 | 用户 idle 超过 `T` 秒 | 600s | `pipeline.l1IdleTimeoutSeconds: 600` |
| L2 场景归纳 | 累积 `M` 次 L1 或新 conversation 创建 | 10 次 L1 | `pipeline.l2MinIntervalSeconds: 900` |
| L3 画像更新 | 累积 `K` 条新 fact_card | 50 条 | `persona.triggerEveryN: 50` |

### 9.3 配置项

```yaml
# GenieConfig 新增配置
agent:
  memory:
    # ... 现有配置不变 ...
    
    # ── 自动抽取 pipeline ──
    pipeline:
      enabled: true                          # 总开关
      l1_every_n_turns: 5                    # L1 事实提取：每 N 轮触发
      l1_warmup: true                        # 首次预热：1→2→4→…→N
      l1_idle_timeout_seconds: 600           # 用户 idle 超时触发 L1
      l2_every_n_l1: 10                      # L2 场景归纳：每 M 次 L1 触发
      l3_every_n_facts: 50                   # L3 画像更新：每 K 条新 fact_card 触发
      l3_min_interval_seconds: 3600          # L3 最小间隔（避免频繁更新）
      async: true                            # 是否异步执行（不阻塞对话）
      timeout_seconds: 30                    # 单次抽取超时
```

### 9.4 工程实现

#### 9.4.1 `MemoryPipeline` — 抽取调度器

```java
/**
 * 自动记忆抽取 Pipeline。
 *
 * <p>对标 TencentDB 的 pipeline 调度器，在每轮对话结束后异步触发
 * L1 事实提取、L2 场景归纳、L3 画像更新。
 *
 * <h3>触发逻辑</h3>
 * <pre>
 *  每轮 endTurn() → 累积 turnCount++
 *    if turnCount % l1EveryN == 0 → triggerL1()  // 异步
 *    if l1Count % l2EveryN == 0  → triggerL2()  // 异步
 *    if totalNewFacts % l3EveryN == 0 → triggerL3() // 异步
 * </pre>
 */
@Component
@Slf4j
public class MemoryPipeline {

    private final GenieConfig config;
    private final FactExtractor factExtractor;
    private final SceneExtractor sceneExtractor;       // 新增
    private final PersonaGenerator personaGenerator;   // 新增
    private final FactCardMapper factCardMapper;
    private final FactCardService factCardService;     // 新增，封装 upsert 逻辑

    // 每 conversation 的计数器（内存，不持久化，重启后丢失可接受——下一轮重新计数）
    private final Map<String, PipelineState> stateMap = new ConcurrentHashMap<>();

    /**
     * 每轮对话结束后调用。
     *
     * @param conversationId 会话 ID
     * @param userId         用户 ID
     * @param turnText       本轮对话文本（user + assistant + tool results）
     * @param sourceRef      来源引用（turn_index）
     * @param llm            LLM 实例（传 Agent 的 LLM，使用 systemPromptOverride 隔离）
     */
    @Async
    public void endTurn(String conversationId, String userId,
                        String turnText, String sourceRef, LLM llm) {
        if (!config.isMemoryPipelineEnabled()) return;

        PipelineState state = stateMap.computeIfAbsent(conversationId,
                k -> new PipelineState());

        // 首次预热：1→2→4→…→N
        int targetN = config.getMemoryPipelineL1EveryNTurns();
        if (config.isMemoryPipelineL1Warmup() && state.l1Interval < targetN) {
            state.l1Interval = Math.min(state.l1Interval == 0 ? 1 : state.l1Interval * 2, targetN);
        }

        synchronized (state) {
            state.turnCount++;
            state.pendingText.append(turnText).append("\n---\n");

            // L1：每 N 轮提取
            if (state.turnCount % state.l1Interval == 0) {
                triggerL1(conversationId, state, llm);
                state.l1Count++;

                // L2：每 M 次 L1 触发场景归纳
                if (state.l1Count % config.getMemoryPipelineL2EveryNL1() == 0) {
                    triggerL2(conversationId, userId, llm);
                }
            }
        }

        // L3：全局计数，不绑 conversation
        if (factCardService.countNewSinceLastPersona(userId) >= config.getMemoryPipelineL3EveryNFacts()) {
            triggerL3(userId, llm);
        }
    }

    private void triggerL1(String conversationId, PipelineState state, LLM llm) {
        String text = state.pendingText.toString();
        state.pendingText.setLength(0); // 清空待处理文本

        try {
            List<FactCard> newCards = factExtractor.extract(text, conversationId,
                    "turn:" + state.turnCount, llm);
            // upsert：同 fact_key + type 的已有事实覆盖更新
            factCardService.upsertBatch(conversationId, newCards);
            log.info("[MemoryPipeline] L1 extracted {} facts for conversationId={}",
                    newCards.size(), conversationId);
        } catch (Exception e) {
            log.warn("[MemoryPipeline] L1 extraction failed: {}", e.getMessage());
        }
    }

    private void triggerL2(String conversationId, String userId, LLM llm) {
        try {
            sceneExtractor.extract(conversationId, userId, llm);
            log.info("[MemoryPipeline] L2 scene extraction done for conversationId={}", conversationId);
        } catch (Exception e) {
            log.warn("[MemoryPipeline] L2 extraction failed: {}", e.getMessage());
        }
    }

    private void triggerL3(String userId, LLM llm) {
        try {
            personaGenerator.generate(userId, llm);
            log.info("[MemoryPipeline] L3 persona update done for userId={}", userId);
        } catch (Exception e) {
            log.warn("[MemoryPipeline] L3 persona generation failed: {}", e.getMessage());
        }
    }

    /** 每 conversation 的运行时状态 */
    private static class PipelineState {
        int turnCount = 0;
        int l1Count = 0;
        int l1Interval = 0; // 当前 L1 间隔（预热期动态增长）
        StringBuilder pendingText = new StringBuilder();
    }
}
```

#### 9.4.2 `SceneExtractor` — L2 场景归纳

```java
/**
 * 场景归纳器：从当前会话的 fact_card 和对话摘要中提取场景块。
 *
 * <p>输入：当前 conversation 的 fact_card 列表 + 最近几轮对话摘要
 * <p>输出：场景名称 + 摘要 + 关键文件列表，更新 ## 可用场景 索引
 *
 * <p>使用 systemPromptOverride 隔离，不继承 Agent 角色定义。
 */
@Component
@Slf4j
public class SceneExtractor {

    private static final String SCENE_SYSTEM_PROMPT = """
        你是场景归纳助手。根据以下会话的事实记忆和对话摘要，归纳出一个简洁的场景名称和摘要。
        输出格式：JSON
        {
          "scene_name": "项目名或场景名（≤20字）",
          "summary": "场景摘要（≤100字，含文件数量、核心任务、关键结论）",
          "key_files": ["file_id": "xxx", "name": "xxx", "description": "xxx"]
        }
        只输出 JSON，不要加任何前缀或解释。
        """;

    @Autowired
    private FactCardMapper factCardMapper;
    @Autowired
    private GenieConfig config;

    public void extract(String conversationId, String userId, LLM llm) {
        List<FactCard> cards = factCardMapper.selectByConversationId(conversationId);
        if (cards.isEmpty()) return;

        // 构建 user prompt
        StringBuilder factsText = new StringBuilder();
        for (FactCard fc : cards) {
            factsText.append("- [").append(fc.getType()).append("] ")
                     .append(fc.getFactKey()).append(": ").append(fc.getFactValue()).append("\n");
        }

        String userPrompt = "会话 " + conversationId + " 的事实记忆：\n" + factsText;

        try {
            LLM.OpenAIResponse response = llm.ask(SCENE_SYSTEM_PROMPT,
                    List.of(Message.userMessage(userPrompt)), null, false, 0.1);
            // 解析 JSON → 更新 ## 可用场景 索引
            // ...
        } catch (Exception e) {
            log.warn("[SceneExtractor] failed: {}", e.getMessage());
        }
    }
}
```

#### 9.4.3 `PersonaGenerator` — L3 画像更新

```java
/**
 * 用户画像生成器：从用户的所有 fact_card 和场景摘要中归纳用户画像。
 *
 * <p>对标 TencentDB 的 persona-generator，每 K 条新 fact_card 触发一次。
 * <p>使用 systemPromptOverride 隔离。
 */
@Component
@Slf4j
public class PersonaGenerator {

    private static final String PERSONA_SYSTEM_PROMPT = """
        你是用户画像分析助手。根据以下用户的所有事实记忆和场景摘要，
        归纳出用户的长期画像，以自然语言描述。
        包含：身份背景、风格偏好、工作习惯、沟通风格、长期目标。
        输出格式：纯文本，不超过 300 字，不要用 Markdown 层级。
        """;

    @Autowired
    private FactCardMapper factCardMapper;
    @Autowired
    private UserPersonaService userPersonaService;
    @Autowired
    private GenieConfig config;

    public void generate(String userId, LLM llm) {
        // 查该用户的所有 fact_card（跨所有 conversation）
        List<FactCard> allCards = factCardMapper.selectByUserId(userId);
        if (allCards.isEmpty()) return;

        StringBuilder factsText = new StringBuilder();
        for (FactCard fc : allCards) {
            factsText.append("- [").append(fc.getType()).append("] ")
                     .append(fc.getFactKey()).append(": ").append(fc.getFactValue()).append("\n");
        }

        try {
            LLM.OpenAIResponse response = llm.ask(PERSONA_SYSTEM_PROMPT,
                    List.of(Message.userMessage(factsText.toString())), null, false, 0.1);

            String personaText = response.getContent();
            if (personaText != null && !personaText.isEmpty()) {
                userPersonaService.updatePersona(userId, personaText);
                log.info("[PersonaGenerator] updated persona for userId={}", userId);
            }
        } catch (Exception e) {
            log.warn("[PersonaGenerator] failed: {}", e.getMessage());
        }
    }
}
```

#### 9.4.4 `FactCardService` — 新增 upsert 逻辑

```java
/**
 * 事实卡服务层，封装 upsert 逻辑。
 */
@Service
public class FactCardService {

    @Autowired
    private FactCardMapper factCardMapper;

    /**
     * Upsert 一批事实卡：同 conversationId + fact_key + type 的已有事实覆盖更新。
     */
    public void upsertBatch(String conversationId, List<FactCard> newCards) {
        for (FactCard card : newCards) {
            FactCard existing = factCardMapper.selectByKey(conversationId, card.getType(), card.getFactKey());
            if (existing != null) {
                // 更新已有事实（保留 pinned 状态，更新值和来源）
                existing.setFactValue(card.getFactValue());
                existing.setSourceRef(card.getSourceRef());
                existing.setUpdatedAt(new Date().toString());
                factCardMapper.update(existing);
            } else {
                // 插入新事实
                factCardMapper.insert(card);
            }
        }
    }

    /**
     * 统计自上次 L3 更新以来新增的 fact_card 数量。
     */
    public int countNewSinceLastPersona(String userId) {
        // 查该用户上次 persona 更新时间，统计此后的新 fact_card
        UserPersona persona = userPersonaMapper.selectByUserId(userId);
        if (persona == null) return 0;
        return factCardMapper.countByUserIdAfter(userId, persona.getUpdatedAt());
    }
}
```

#### 9.4.5 调用入口：`ConversationContextMemoryService.appendTurn()` 末尾

```java
// 在 doAppendTurn() 末尾，持久化完成后
saveMemory(conversationId, memory);

// ★ 新增：触发自动记忆抽取
if (genieConfig.isMemoryPipelineEnabled() && llm != null) {
    String turnText = buildTurnText(userQuery, assistantText);
    memoryPipeline.endTurn(conversationId, userId, turnText,
            "turn:" + nextTurnIndex, llm);
}
```

### 9.5 与现有系统的融合

| 现有组件 | 改动 |
|---------|------|
| `FactExtractor` | **不改**：已有规则+LLM双通道，直接复用 |
| `FactCardMapper` | **新增方法**：`selectByKey(conversationId, type, factKey)`、`countByUserIdAfter(userId, after)` |
| `FactCardService` | **新增**：封装 upsert 和计数逻辑 |
| `SceneExtractor` | **新增**：L2 场景归纳 |
| `PersonaGenerator` | **新增**：L3 画像更新 |
| `MemoryPipeline` | **新增**：调度器，对接触发节奏 |
| `ConversationContextMemoryService.appendTurn()` | **修改**：末尾增加 `memoryPipeline.endTurn()` 调用 |
| `GenieConfig` | **新增**：`memory.pipeline.*` 配置段 |
| `UserPersonaService` | **修改**：新增 `updatePersona(userId, text)` 方法 |

### 9.6 语义检索的过渡方案

在引入向量数据库之前，`<relevant-memories>` 中的 `[事实]` 注入策略：

```
Phase 4-A（当前可行，无需向量检索）：
  pinned=true 的 fact_card → 全部注入
  + 按 conversation_id 过滤（仅当前会话的 spec/brand → 全部注入）
  
Phase 4-B（未来，引入向量检索）：
  pinned=true 的 fact_card → 全部注入
  + 按用户 query 语义检索 → 注入最相关的 top 5
```

Phase 4-A 的 token 开销在电商设计场景下可控：一个会话通常 10-20 条 fact_card，其中 pinned 2-3 条，当前会话的 spec/brand 3-5 条，总计不超过 10 条/轮。

---

## 十、记忆检索工具（Phase 3 新增，v4.4）

> **背景**：Phase 2 完成后，提示词中已写入 `memory_search`、`conversation_search` 两个工具的描述，
> 但两个工具均未实现。Phase 3 补齐这两个工具 + 动态场景索引，让 v4.2 的完整注入方案真正闭环。
>
> **v4.4 落地（2026-07-12）**：`memory_search`、`conversation_search` 已实现；场景读取用 `read_file`；
> Service 接口/Impl 拆分见 `memory-refactor-change-plan.md` §11。
> `read_file` 和 `SandboxMemoryBackend.read()` 调的是同一个 sandbox gateway 端点，
> 完全能读取 `_system/scenes/` 下的场景文档。`## 可用场景` 列表使用完整路径，LLM 直接用 `read_file` 读取。

### 10.1 两个新增工具 + 一个复用

| 工具 | 输入 | 输出 | 实现 |
|------|------|------|------|
| `memory_search` | `query`（关键词，如"尺寸规范"） | 匹配的 fact_card 列表，`- [type] key: value` 格式 | MySQL 关键词匹配（Phase 4-A），Phase 4-B 升级为向量语义检索 |
| `conversation_search` | `query`（关键词，如"banner_v1"） | 匹配的 events.jsonl 文本片段（top 5），含 file_id、cos_url、prompt_short | 读 events.jsonl 全文 + 关键词匹配 |
| 场景文档读取 | `file_path`（完整路径，如 `_system/scenes/手机壳618项目.md`） | 场景文档全文（Markdown） | **复用现有 `read_file`**，同 sandbox gateway 端点，无需新增 |

### 10.2 调用预算

`memory_search` 与 `conversation_search` 合计最多 3 次/轮（由 `RetrievalBudgetGuard` 控制）。
`read_file` 不计入 3 次限制（它是通用文件读取，token 消耗由 LLM 自己承担）。

### 10.3 动态场景索引

v4.4 将 `## 可用场景` 从静态 yml 升级为 `{{available_scenarios}}` 占位符，由 `ContextInjector` 每轮动态填充：

```
## 可用场景
*以下场景可调用 read_file 读取详情*
- _system/memory.md  （对话记忆，叙述型历史摘要）
- _system/plan.md    （当前任务计划，plan 模式）
- _system/scenes/手机壳618项目.md  （3 个文件，最近更新 2026-07-09）
- _system/scenes/竞品分析-品牌A.md  （5 条事实，最近更新 2026-07-05）
```

`SceneExtractor` 生成场景文档后写入 `scene_index` 表，`ContextInjector` 从该表读取代为 `## 可用场景` 列表。
始终保留 `_system/memory.md` 和 `_system/plan.md` 两条固定条目作为兜底。

### 10.4 折叠文件取回路径

`FileCatalogRendererImpl` 在折叠行写"调用 conversation_search 检索"，Phase 3 实现 `conversation_search` 后：
LLM 调用 `conversation_search(query="banner_v1")` → 从 `events.jsonl` 中搜索到历史 `artifact_produced` 事件的完整信息 → 折叠不再是信息丢失。

---

*方案版本：v4.3 | 基于 v4.2 新增记忆检索工具 + 动态场景索引 | 评审状态：待确认*
