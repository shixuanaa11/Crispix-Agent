# Skill 机制改造方案

> 目标：把 skill 从「借用 tool 调用 + tool 入库通道的 MVP 模式」，演进为
> **与 tool 明确区分、用户可自选、按需注入、引用化入库、可监控** 的机制，
> 同时控制 skill 内容对上下文窗口与存储的占用。

---

## 1. 背景与诉求

### 1.1 产品期望
- 提供**少量、用户自选**的 **图像 / 电商** 类 skill；
- 其余为**基础通用** skill（默认可用）；
- skill 要与 tool **明确区分**。

### 1.2 当前实现的问题（详见诊断结论）

| # | 问题 | 影响 |
|---|------|------|
| 1 | **skill 借用 tool 语义**：`skill_read_tool` 读取的 SKILL.md 全文，作为 tool 产物入 `message_tool` 表 | 说明书与业务产物混存，语义混淆 + 重复存储 + 审计噪声 |
| 2 | **agent 维度不区分**：`buildSnapshot()` 不接收 agentName，planning/executor/react 注入完全相同的全量 skills | 规划阶段被塞执行类技能，distraction + 占 token |
| 3 | **无 gating / 自选**：全量 150 个 skill 描述常驻 system prompt（≤18000 字符） | 命中率低时是纯噪声 |
| 4 | **skill 全文占上下文**：读进来后在 message history 反复重发 | token 累积（已被 ObservationMasking 部分缓解） |
| 5 | **无入库维度**：哪些 skill 被启用 / 命中、各占多少 token，无结构化记录 | 无法做命中率 / 热度 / ROI 分析，无法下线僵尸 skill |

### 1.3 核心判断：skill ≠ tool

| | Tool（工具） | Skill（技能） |
|--|------|------|
| 本质 | 产生新数据的**动作**（生成图 / OCR / 搜索） | 给 LLM 的**指令 / 方法论**（电商主图怎么做） |
| 产物 | **结果**，对用户有价值 | **说明书**，给模型看，不是给用户的结果 |
| 形态 | 运行时动态产出 | 静态、可复用、版本化的资源 |
| 入库 | 入 `message_tool`（业务产物，要回看） | **不入 message_tool**；定义在 `skill_definition`，历史在 `message_skill` |

> 结论：把说明书塞进业务产物表 = 把「菜谱」存进「订单表」。skill 应有独立的消息载荷表，与 `message_tool` / `message_result` 同级。

---

## 2. 设计原则

1. **skill 与 tool 解耦**：skill 是注入式知识资源，不是产物型工具。
2. **自选前移**：用户在前端勾选 → 选中的 skill 由后端直接注入，运行时不必让模型再兜一圈去「发现 + 读全文」。
3. **分层披露**：注入精简**核心指令**（省 token）；**完整细节**按需深读，且深读产物**引用化入库**。
4. **DB 为真源**：`skill_definition` 统一管理 skill 定义；文件系统 SKILL.md 作为初始导入源。
5. **存储分层**：
   - **会话初始态** → `conversation.initial_skill`（与 `initial_tool_ids` 同级，项目/会话级默认）；
   - **消息段用户选择** → `message_session.skill`（与 `user_query` / `attachments` 同级，**每条用户消息**发送时勾选）；
   - **运行期 skill 历史** → `message_skill`（与 `message_tool` / `message_result` 同级，Agent 注入/深读轨迹）；
   - **监控时序** → 已有 `conversation_context_metric`（`skill_tokens` 总量），与明细表互补。

---

## 3. 目标架构

```
前端：创建/进入会话时勾选 图像/电商 skill（可选默认）
        │  创建会话 → conversation.initial_skill = JSON["ecommerce_main_image", ...]
        │  用户发消息 → message_session.skill = 本条消息勾选的 skill（JSON 数组）
        │  每次请求 → AgentRequest.skillIds（与 message_session.skill 对齐，供运行时注入）
        ▼
GenieController：构建 AgentContext 时解析 skillIds
        │  有效自选集 = 基础通用 ∪ message_session.skill（优先）∪ 请求 skillIds
        │
        ▼
SkillCatalogService（替代/包装 SkillSnapshotService）
        │  ① 内容级全局单例缓存（按 skill_definition.version 失效）
        │  ② 按 skillIds + category + agentName 做「投影」
        │      - 基础通用（selectable=0）：默认进
        │      - 图像/电商：仅用户选中的进
        │      - planning：规划相关精简集；executor/react：选中集
        ▼
注入 system prompt（选中 skill 的 core_instructions）
        │
        ├─ 需要完整细节 → skill_read_tool 读 full_content / reference
        │                 （引用化：不存全文进 message_tool）
        ▼
入库（四层）：
   ├─ skill 定义（静态）       → skill_definition
   ├─ 会话初始自选（快照）     → conversation.initial_skill
   ├─ 本条用户消息自选（快照） → message_session.skill
   ├─ skill 运行历史（载荷）   → message_skill（与 message_tool 同级）
   └─ tool 产物（图/文件等）   → message_tool（不变）

监控：
   └─ skill_tokens 总量 → conversation_context_metric
   └─ 用户选了什么 → message_session.skill / conversation.initial_skill
   └─ Agent 做了什么 → message_skill 聚合
```

---

## 4. 数据库设计

### 4.0 表职责总览

| 表 | 层级 | 职责 |
|----|------|------|
| `skill_definition` | 全局注册 | skill 静态定义（全文只存一份） |
| `conversation` | 会话 | `initial_skill`：创建/进入会话时的**默认**自选 skill |
| `message_session` | 消息段 | `skill`：**本条用户消息**发送时勾选的 skill（与 `user_query`、`attachments` 同级） |
| `message_skill` | 消息载荷 | skill **运行期历史**（注入、深读、引用），与 `message_tool` 同级 |
| `message_tool` | 消息载荷 | tool 业务产物（图/文件等），**不再承载 skill** |
| `conversation_context_metric` | 监控时序 | 窗口分层 `skill_tokens` 总量（已有） |

---

### 4.1 `skill_definition` — skill 注册中心（静态真源）

```sql
CREATE TABLE IF NOT EXISTS skill_definition (
    id                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    skill_key         VARCHAR(64)  NOT NULL                COMMENT '稳定唯一标识（注入/选择/统计均用它）',
    name              VARCHAR(128) NOT NULL                COMMENT '展示名',
    category          VARCHAR(32)  NOT NULL                COMMENT '分类：general 通用 / image 图像 / ecommerce 电商',
    selectable        TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否用户可自选（0=默认启用的基础skill，1=自选）',
    enabled           TINYINT(1)   NOT NULL DEFAULT 1      COMMENT '是否上架（下线僵尸skill用）',
    brief             VARCHAR(512) NULL                    COMMENT '一句话描述（给前端展示 + 目录态用）',
    core_instructions MEDIUMTEXT   NULL                    COMMENT '注入用精简核心指令（控制token）',
    full_content      MEDIUMTEXT   NULL                    COMMENT '完整SKILL.md（按需深读，不默认注入）',
    base_dir          VARCHAR(512) NULL                    COMMENT 'reference 附属文件目录（深读用，可空）',
    version           INT          NOT NULL DEFAULT 1      COMMENT '内容版本，内容变更即自增，用于缓存失效',
    sort_order        INT          NULL DEFAULT 0          COMMENT '前端展示排序',
    created_at        DATETIME(3)  NULL,
    updated_at        DATETIME(3)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_skill_key (skill_key),
    KEY idx_category_enabled (category, enabled)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'Skill 注册中心';
```

要点：
- **`core_instructions` vs `full_content` 分层**：注入只用 core（省 token），完整细节按需读。
- `version` 内容级，用作全局缓存失效。
- 现有 SKILL.md 可通过导入脚本灌入（`full_content` 存全文，`core_instructions` 可人工精修）。

---

### 4.2 `conversation.initial_skill` — 会话初始自选（扩展现有会话表）

与已有 `initial_tool_ids` 对齐，在 `conversation` 表增加：

```sql
ALTER TABLE conversation
    ADD COLUMN initial_skill TEXT NULL
        COMMENT '创建/进入会话时用户勾选的自选skill列表(JSON数组，元素为skill_definition.skill_key)';
```

**存储示例**：
```json
["ecommerce_main_image", "image_bg_removal"]
```

**写入时机**：
- 创建会话（`ConversationServiceImpl` 创建 conversation 时），与 `initialToolIds` 同级写入；
- 若会话已存在、用户在本会话内修改 skill 勾选，可 `UPDATE conversation.initial_skill`（是否允许中途改选由产品定，默认会话级固定）。

**用途**：
- 列表页 / 重进会话：展示「本项目启用了哪些 skill」；
- 注入链路默认 skill 集合 = `selectable=0` 的基础集 **∪** `initial_skill` 解析出的自选集；
- **不记录**运行期每一次注入/深读（那是 `message_skill` 的事）。
- **不替代**单条消息上的 skill 选择（那是 `message_session.skill` 的事）。

---

### 4.3 `message_session.skill` — 本条用户消息的自选 skill（扩展现有消息段表）

`message_session` 表示**每次用户发送消息**创建的一条记录（见 `GptProcessServiceImpl` 保存逻辑），已有 `user_query`、`attachments`、`agent_type` 等。与之一致，增加用户**本条消息**勾选的 skill：

```sql
ALTER TABLE message_session
    ADD COLUMN skill TEXT NULL
        COMMENT '本条用户消息发送时勾选的自选skill列表(JSON数组，元素为skill_definition.skill_key)';
```

**存储示例**（与 `conversation.initial_skill` 同结构）：
```json
["ecommerce_main_image"]
```

**写入时机**：
- 用户发起 SSE / 发消息时，在 `GptProcessServiceImpl` 构建 `MessageSession` 时写入（与 `attachments` 同级）：
```java
MessageSession.builder()
    .sessionId(req.getSessionId())
    .conversationId(req.getAppId())
    .userQuery(req.getQuery())
    .attachments(attachments)
    .skill(skillIds != null && !skillIds.isEmpty()
            ? JSON.toJSONString(skillIds) : null)  // 新增
    ...
```

**与 `conversation.initial_skill` 的关系**：

| 字段 | 粒度 | 含义 |
|------|------|------|
| `conversation.initial_skill` | 会话/项目 | 创建项目时的默认 skill，列表页展示、无单条消息时兜底 |
| `message_session.skill` | **单条用户消息** | 用户**发送该条消息时**勾选的 skill，历史回放、按轮分析的主数据源 |

**注入时有效自选集（推荐优先级）**：
```
有效自选 = selectable=0 的基础通用 skill
         ∪ parse(message_session.skill)     // 本条消息优先
         ∪ parse(AgentRequest.skillIds)     // 请求透传（应与 message_session 一致）
         ∪ parse(conversation.initial_skill) // 本条未传时兜底
```

**用途**：
- 聊天历史 UI：每条 user 消息旁展示「本条启用的 skill」；
- `AgentSessionMemoryService` 旧路径回放：可按 `message_session.skill` 还原当时上下文约束；
- 与 `message_skill` 区分：`message_session.skill` = **用户意图**；`message_skill` = **Agent 实际注入/深读**。

---

### 4.4 `message_skill` — skill 消息载荷（与 message_tool 同级）

与 `message_tool`、`message_result`、`message_task` 等同属 **message 子表**，按 `sessionId` + `messageId` 关联一条 SSE/持久化消息。

```sql
CREATE TABLE IF NOT EXISTS message_skill (
    id              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    session_id      VARCHAR(64)  NOT NULL                COMMENT '消息段ID，与message_session.session_id一致',
    message_id      VARCHAR(64)  NOT NULL                COMMENT '消息ID，与主消息流对齐',
    message_type    VARCHAR(32)  NOT NULL                COMMENT 'SSE类型：skill / skill_injected 等',
    skill_key       VARCHAR(64)  NOT NULL                COMMENT 'skill_definition.skill_key',
    skill_version   INT          NULL                    COMMENT '当时使用的skill版本',
    action          VARCHAR(32)  NOT NULL                COMMENT '动作：injected注入 / activated深读 / read_ref读附属文件',
    skill_param     TEXT         NULL                    COMMENT 'skill_read_tool入参等(JSON)',
    skill_ref       VARCHAR(512) NULL                    COMMENT '引用路径：relative_path或file_path，不存全文',
    tokens          INT          NULL                    COMMENT '该次skill相关token估算(可选)',
    result_map      TEXT         NULL                    COMMENT 'SSE resultMap快照(JSON，不含SKILL全文)',
    agent_type      INT          NULL                    COMMENT '冗余Agent类型，便于检索',
    isDelete        TINYINT      NOT NULL DEFAULT 0      COMMENT '逻辑删除：0未删 1已删',
    created_at      DATETIME(3)  NULL,
    PRIMARY KEY (id),
    KEY idx_session_message (session_id, message_id),
    KEY idx_skill_key (skill_key),
    KEY idx_session_created (session_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'Skill消息载荷(运行期历史)';
```

**与 `message_tool` 的字段对齐**：

| message_tool | message_skill | 说明 |
|--------------|---------------|------|
| `sessionId` | `session_id` | 一致 |
| `messageId` | `message_id` | 一致 |
| `messageType` | `message_type` | tool 侧为 image/file/…；skill 侧为 skill / skill_injected |
| `toolName` | — | skill 用 `skill_key` 标识 |
| `toolParam` | `skill_param` | 入参 JSON |
| `toolResultText` | **无** | **不存 SKILL 全文**；全文在 `skill_definition.full_content` |
| `resultMap` | `result_map` | 轻量元数据（如 skillName、version） |
| `agentType` | `agent_type` | 一致 |
| `isDelete` | `isDelete` | 逻辑删除一致 |

**`action` 取值**：

| action | 含义 | 典型触发 |
|--------|------|----------|
| `injected` | 本步将某 skill 的 core 注入 system prompt | `think()` 注入后写一条（可按 skill 展开多行，或合并一条带 skillKeys 列表） |
| `activated` | LLM 调用 `skill_read_tool` 深读 SKILL.md | 工具返回后持久化，只记 skill_key + version + ref |
| `read_ref` | 深读 skill 目录内附属文件（reference.md 等） | `skill_read_tool` + relative_path |

**持久化规则**：
- `MessagePersistenceServiceImpl` 增加 `case "skill"` / `case "skill_injected"` → 写 `message_skill`，**不再**走 `message_tool`。
- `toolResultText` 类字段**不出现**；需要展示给用户时，前端通过 `skill_key` 查 `skill_definition` 的 `name` / `brief`。

---

## 5. 接口与请求改造

### 5.1 用户自选入参（类比已有 `toolIds`）

`AgentRequest` 新增：
```java
/**
 * 本次请求启用的自选 skill（skill_definition.skill_key）。
 * 基础通用 skill（selectable=0）默认启用，无需传。
 * 创建会话时写入 conversation.initial_skill；
 * 发消息时写入 message_session.skill（本条消息勾选）。
 */
private List<String> skillIds;
```

`MessageSession` 实体新增：
```java
/**
 * 本条用户消息发送时勾选的自选 skill（JSON 数组，元素为 skill_key）。
 * 与 userQuery、attachments 同级；在 GptProcessServiceImpl 创建 message_session 时写入。
 */
private String skill;
```

`Conversation` 实体新增：
```java
/**
 * 创建/进入会话时用户勾选的自选 skill（JSON 数组，元素为 skill_key）。
 * 与 initialToolIds 同级，仅存初始态快照。
 */
private String initialSkill;
```

### 5.2 skill 目录查询接口（给前端渲染勾选项）

```
GET /skills?category=image,ecommerce
→ [ { skillKey, name, category, brief, selectable } ]
```

由 `SkillCatalogService.listSelectable()` 查询 `skill_definition`（`enabled=1 AND selectable=1`）。

### 5.3 创建会话写 `initial_skill`

创建 conversation 时（与 `initialToolIds` 同级）：
```java
.initialSkill(skillIds != null && !skillIds.isEmpty()
        ? JSON.toJSONString(skillIds) : null)
```

### 5.4 发消息写 `message_session.skill`

`GptProcessServiceImpl` 保存 `MessageSession` 时（与 `attachments` 同级），从请求体读取 `skillIds`：
```java
.skill(req.getSkillIds() != null && !req.getSkillIds().isEmpty()
        ? JSON.toJSONString(req.getSkillIds()) : null)
```

入口请求（如 `GptProcessRequest` / 转 `AgentRequest`）需透传 `skillIds`，与 `toolIds`、`uploadFiles` 一致。

---

## 6. 注入链路改造

### 6.1 `SkillCatalogService`（演进 `SkillSnapshotService`）

| 改动 | 说明 |
|------|------|
| 数据源 | 运行期以 `skill_definition` 为主；文件扫描仅用于导入 |
| 内容级全局单例缓存 | 按 `max(version)` 失效，不按 session 复制 |
| 投影过滤 | `resolve(agentName, effectiveSkillIds)`：基础集 + `message_session.skill`（优先）+ 请求 `skillIds` + `initial_skill` 兜底 |
| 注入 | 只拼 `core_instructions` |
| 历史落库 | 注入后写 `message_skill`（`action=injected`），**不写** `conversation_skill_usage` |

### 6.2 三个 agent `think()`
保持「重建 systemPrompt 后注入 skill」；注入位置建议靠近记忆块（U 型注意力）。

### 6.3 `GenieController`
- 透传 `skillIds`、`conversationId`；
- `skill_read_tool` 保留，定位为按需深读；产物持久化走 `message_skill`。

---

## 7. 入库改造（关键）

### 7.1 skill **不再进 message_tool**

| 之前 | 之后 |
|------|------|
| `case "skill"` → `MessageTool`，`toolResultText` = SKILL 全文 | `case "skill"` → `MessageSkill`，只记 skill_key / version / action / ref |
| 与 image/file 混在同一张表 | skill 历史独立在 `message_skill` |

### 7.2 四层数据各存什么

```
conversation.initial_skill     → 会话/项目级默认选了哪些 skill
message_session.skill          → 本条用户消息发送时选了哪些 skill（用户意图）
message_skill                  → 本条消息段内 Agent 注入/深读了什么（运行轨迹）
skill_definition.full_content  → 说明书全文（全局一份，按需读）
```

### 7.3 LLM 上下文侧
- 深读结果当轮仍进 memory（执行必需）；后续轮由 `ObservationMaskingService` 折叠；
- 默认注入 `core_instructions`，多数任务无需深读，上下文压力更小。

---

## 8. 监控与可观测

| 数据源 | 能回答的问题 |
|--------|----------------|
| `conversation.initial_skill` | 本会话/项目**默认**启用了哪些自选 skill |
| `message_session.skill` | **每条用户消息**发送时用户勾选了哪些 skill（意图侧） |
| `message_skill`（按 session 聚合） | 哪些 skill 被注入过、哪些被深读过、命中率、时间线（执行侧） |
| `conversation_context_metric.skill_tokens` | 当前窗口 skill 层**总 token** 占比 |
| `skill_definition` | skill 元数据、版本、是否上架 |

可选：SSE `context_usage` 附带本次 `injectedSkillKeys`，前端展示「当前生效技能」。

**聚合示例**（分析用，不必落库）：
- 命中率 = `COUNT(action=activated) / COUNT(DISTINCT skill_key WHERE action=injected)`；
- 僵尸 skill = `initial_skill` 中有、但全库 `activated=0` 的 skill_key。

---

## 9. 渐进式实施步骤

| 阶段 | 内容 | 风险 |
|------|------|------|
| **S1 建表 + 导入** | `skill_definition`；`conversation.initial_skill`；`message_session.skill`；`message_skill`；SKILL.md 导入脚本 | 低 |
| **S2 入库纠偏** | `MessagePersistenceServiceImpl`：skill 走 `message_skill`，不再写 `message_tool` 全文 | 低 |
| **S3 自选注入** | `AgentRequest.skillIds` + 写 `initial_skill` / `message_session.skill` + 目录接口 + 投影注入 core | 中 |
| **S4 agent 区分** | planning / executor·react 投影；内容级单例缓存 | 中 |
| **S5 可观测** | 基于 `message_skill` 做命中率/热度；配合 `conversation_context_metric` 看 token ROI | 低 |

> S1+S2 解决「skill 混入 message_tool / 重复存全文」；S3+S4 解决自选与区分；S5 用 `message_skill` 做分析闭环。

### 9.1 DDL 脚本（上线前执行）

统一迁移文件：`sql/20260530_add_skill_tables_and_columns.sql`

| 序号 | 语句 | 说明 |
|------|------|------|
| 1 | `CREATE TABLE skill_definition` | Skill 注册中心 |
| 2 | `ALTER TABLE conversation ADD initial_skill` | 会话级默认自选 |
| 3 | `ALTER TABLE message_session ADD skill` | 本条用户消息自选 |
| 4 | `CREATE TABLE message_skill` | Skill 运行期历史载荷 |

**JSON 字段示例**（`initial_skill` / `message_session.skill` 同结构）：
```json
["ecommerce_main_image", "image_bg_removal"]
```

> 若库中尚无 `conversation.initial_tool_ids`，请去掉 `ADD COLUMN initial_skill` 的 `AFTER initial_tool_ids` 子句，或先执行 `sql/20260424_add_conversation_initial_tool_ids.sql`。

---

## 10. 待确认问题

1. **skill 定义来源**：后端/运营预置，还是允许用户上传？后者需在 `skill_definition` 增加 owner / 审核字段。
2. **自选粒度**：已采用**双层**——`conversation.initial_skill`（会话默认）+ `message_session.skill`（每条消息）；若本条 `skill` 为空则回退 `initial_skill`。
3. **基础通用 skill**：全部注入 core，还是目录态 + 按需读？数量少建议直接注入 core。
4. **injected 落库粒度**：每个 skill 一行 `message_skill`，还是每步 think 一行带 `skillKeys[]` JSON？建议**每个 skill 一行**，便于按 skill_key 聚合。
5. **文件系统与 DB**：完全迁移到 `skill_definition`，还是 DB（业务自选）+ 文件（开发内置）双源？推荐先 DB 真源 + 导入脚本。
