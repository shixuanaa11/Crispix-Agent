# Skill 两层改造 — 修改方案

> **文档定位**：面向当前 Crispix-Agent Backend 的**可执行改造方案**。  
> **目标**：将 skill 机制从「文件系统全量扫描 MVP」收敛为 **两层模型**（通用 skill + 用户可选 skill），解决线上 `skill_name or file_path is required` 等部署问题。  
> **关联文档**：[Skill机制改造方案.md](./Skill机制改造方案.md)（架构愿景）、[skill-改进路线图.md](./skill-改进路线图.md)（演进节奏）、[skill-落地实施方案.md](./skill-落地实施方案.md)（MVP 集成细节）

---

## 1. 现状诊断

### 1.1 线上报错：`Error: skill_name or file_path is required`

**触发位置**：`SkillReadTool.execute()` — 当 LLM 调用 `skill_read_tool` 时，`skill_name` 与 `file_path` 均为空。

**根因链**（按出现频率排序）：

| # | 根因 | 说明 |
|---|------|------|
| R1 | **空参数调用** | 工具 schema 中 `required: []`，模型可传 `{}` 而不被 API 拦截 |
| R2 | **参数名不匹配** | 模型传 `name` / `skillName` / `location`，代码只认 `skill_name` / `file_path` |
| R3 | **线上 snapshot 为空** | 容器内无 skill 文件 → prompt 仍引导模型读 skill → 空参调用 |
| R4 | **`<location>` 绝对路径失效** | prompt 注入开发机路径，线上 `file_path` 模式触发 `skill path not allowed` |
| R5 | **标识不一致** | 前端传 `skill_key`，snapshot 索引用 frontmatter `name`，lookup 失败 |

### 1.2 层级混乱：多套体系未打通

当前实际叠了 **4 套互不关联的机制**：

```
┌─────────────────────────────────────────────────────────────┐
│ ① 文件系统多 roots（5 来源，优先级覆盖）                      │
│    ~/.jdagent/skills / ~/.agents/skills /                   │
│    {workspace}/.agents/skills / {workspace}/skills / lock   │
├─────────────────────────────────────────────────────────────┤
│ ② 目录嵌套 vs 扫描深度（SkillLoader 只扫 root 直接子目录）    │
│    context-engineering-collection/skills/* 不会被单独发现     │
├─────────────────────────────────────────────────────────────┤
│ ③ DB 两层设计（skill_definition.selectable）— 已建表未接入   │
│    skillIds 写入 conversation / message_session，运行时未读   │
├─────────────────────────────────────────────────────────────┤
│ ④ Prompt 全量注入（≤150 个 skill × 18000 字符预算）          │
│    无 gating，planning/executor/react 注入相同全集             │
└─────────────────────────────────────────────────────────────┘
```

### 1.3 代码与数据流断层

| 环节 | 现状 | 期望 |
|------|------|------|
| `AgentContext.skillIds` | 已从请求写入 | 参与 snapshot 构建 |
| `SkillSnapshotService.buildSnapshot()` | 只扫文件，不读 skillIds | 按 selectable + skillIds 投影 |
| `skill_read_tool` | 读本地文件路径 | 优先读 DB `full_content` |
| 前端可选列表 | 无接口 | `GET /agent/selectable-skills` |
| `skill_definition` 表 | DDL 已有，无 Entity/Service | 运行时真源 |

---

## 2. 目标模型：两层 Skill

### 2.1 定义

| 层级 | DB 字段 | 用户感知 | 运行时行为 |
|------|---------|----------|------------|
| **通用 skill** | `selectable = 0` | 不可取消，默认生效 | 每次请求自动注入 `core_instructions` |
| **可选 skill** | `selectable = 1` | 前端勾选（图像/电商等） | 仅 `skillIds` 命中时注入 `core_instructions` |

**有效 skill 集公式**：

```
effectiveSkills = { s | s.selectable = 0 AND s.enabled = 1 }
                ∪ { s | s.skill_key ∈ skillIds AND s.selectable = 1 AND s.enabled = 1 }
```

其中 `skillIds` 解析优先级：

1. 本次请求 `AgentRequest.skillIds`（非空）
2. 否则 `message_session.skill`（本条消息快照）
3. 否则 `conversation.initial_skill`（项目/会话默认）

### 2.2 注入策略变更

**改造前（MVP）**：

```
system prompt += 全量 <available_skills>（name + description + location）
→ 模型自行判断 → 调 skill_read_tool 读 SKILL.md 全文
```

**改造后（两层）**：

```
system prompt += 有效 skill 的 core_instructions（已精简，直接可用）
→ 模型按已注入指令执行
→ 仅当需要完整细节时，才调 skill_read_tool 深读 full_content / reference
```

**收益**：

- 去掉「模型发现 + 读全文」的兜圈，减少 `skill_read_tool` 空参调用
- prompt 从 150 个目录项 → 实际生效的 N 个核心指令（N 通常 ≤ 10）
- 线上不再依赖容器内文件路径

### 2.3 目标架构图

```
┌──────────────┐     skillIds      ┌─────────────────────┐
│   前端勾选    │ ────────────────► │  AgentContext        │
│  (可选 skill) │                   │  .skillIds           │
└──────────────┘                   └──────────┬──────────┘
                                              │
┌──────────────┐   selectable=0   ┌──────────▼──────────┐
│ skill_       │ ◄─────────────── │  SkillCatalogService │
│ definition   │   全量通用 skill  │  (新，替代 Snapshot)  │
│ (DB 真源)    │ ◄─────────────── │                      │
└──────────────┘   selectable=1   │  ① 加载 + 版本缓存    │
              仅 skillIds 命中     │  ② 两层投影           │
                                   │  ③ 构建注入 prompt    │
                                   └──────────┬──────────┘
                                              │
                         core_instructions    │   按需深读
                         注入 system prompt   ▼
                                   ┌─────────────────────┐
                                   │  skill_read_tool      │
                                   │  读 DB full_content   │
                                   │  或 base_dir 附属文件  │
                                   └─────────────────────┘
```

---

## 3. 目录与数据规范

### 3.1 物理目录（扁平化，仅作导入源）

**原则**：运行时以 DB 为真源；文件系统只用于开发编写和 CI 导入，不再参与线上扫描。

推荐结构：

```text
skills/                              # 唯一 skills 根目录（开发 + 导入）
  general/                           # 组织用子目录（可选，导入脚本识别 selectable=0）
    tool-design/
      SKILL.md
    context-fundamentals/
      SKILL.md
  selectable/                        # 组织用子目录（可选，导入脚本识别 selectable=1）
    ecommerce-main-image/
      SKILL.md
      references/                    # 附属文件，导入时写入 base_dir
    baoyu-xhs-images/
      SKILL.md
```

**迁移动作**：

- 将 `.agents/skills/context-engineering-collection/skills/*` 等嵌套 skill **提升为顶层目录**（或按需挑选少量保留）
- 废弃多 roots 扫描；`SkillsRootsResolver` 仅保留一个 `skills/` 路径供本地开发 fallback
- 不再把 `context-engineering-collection` 整包当作一个 skill 注入

### 3.2 SKILL.md 格式要求

```markdown
---
name: ecommerce-main-image
description: 电商主图设计与生成工作流，含构图、配色、平台规范
---

（正文：完整 skill 指令，导入时写入 full_content）
```

| 字段 | 用途 | 要求 |
|------|------|------|
| `name` | 展示名 / LLM 识别 | 单行，与 `skill_key` 可不同 |
| `description` | 目录态描述 | 单行（MVP 解析器限制） |
| 正文 | 完整指令 | 导入 → `full_content`；人工精修 → `core_instructions` |

> **注意**：多行 YAML、`metadata:` 嵌套结构当前解析器不支持。导入脚本应使用 SnakeYAML 或手工保证 `name`/`description` 单行。

### 3.3 skill_definition 初始数据示例

```sql
INSERT INTO skill_definition
  (skill_key, name, category, selectable, enabled, brief, core_instructions, full_content, sort_order)
VALUES
  ('tool-design', '工具设计', 'general', 0, 1,
   '设计 Agent 工具的描述与参数',
   '设计工具时：名称动词化、描述说明何时使用、参数最小化……',
   '（完整 SKILL.md 正文）', 10),

  ('ecommerce-main-image', '电商主图', 'ecommerce', 1, 1,
   '电商主图设计与生成',
   '主图规范：1:1 白底、主体居中、留 10% 安全边距……',
   '（完整 SKILL.md 正文）', 100);
```

---

## 4. 代码改造清单

### 4.1 新增模块

| 文件 | 职责 |
|------|------|
| `data/entity/SkillDefinition.java` | 映射 `skill_definition` 表 |
| `data/mapper/SkillDefinitionMapper.java` | MyBatis Mapper |
| `data/Service/SkillDefinitionService.java` | CRUD + 按 selectable/enabled 查询 |
| `agent/skill/SkillCatalogService.java` | **核心**：两层投影、缓存、prompt 构建 |
| `agent/skill/SkillCatalogSnapshot.java` | 替代/扩展 `SkillSnapshot`（含 injected + catalog 两层） |
| `controller/SkillController.java` | `GET /agent/selectable-skills` |
| `common/AgentSelectableSkillVo.java` | 前端可选 skill 列表 VO |
| `script/SkillImportRunner.java`（或 SQL/CLI） | SKILL.md → skill_definition 导入 |

### 4.2 修改模块

| 文件 | 改动要点 |
|------|----------|
| `SkillSnapshotService.java` | **Phase 1**：委托给 `SkillCatalogService`；**Phase 2**：废弃文件扫描 |
| `SkillReadTool.java` | ① 参数别名兼容 ② 优先读 DB ③ `skill_key`  lookup |
| `ReactImplAgent.java` / `ExecutorAgent.java` / `PlanningAgent.java` | 注入改为 `catalogSnapshot.getInjectedPrompt()` |
| `GenieController.java` | 注册 `selectable-skills` 路由 |
| `WebConfig.java` | 白名单放行 `/agent/selectable-skills` |
| `MessagePersistenceServiceImpl.java` | 注入事件写 `message_skill.action=injected` |
| `application.yml` | 新增 `skills.mode: db`（默认）/ `filesystem`（本地 fallback） |

### 4.3 SkillCatalogService 核心逻辑（伪代码）

```java
@Service
public class SkillCatalogService {

    // 全局缓存，按 max(version) 失效
    private volatile List<SkillDefinition> allEnabled;

    public SkillCatalogSnapshot build(AgentContext ctx, String agentName) {
        List<String> selectedKeys = resolveSkillIds(ctx);

        List<SkillDefinition> general = allEnabled.stream()
            .filter(s -> s.getSelectable() == 0).toList();

        List<SkillDefinition> selected = allEnabled.stream()
            .filter(s -> s.getSelectable() == 1 && selectedKeys.contains(s.getSkillKey()))
            .toList();

        List<SkillDefinition> effective = concat(general, selected);

        String injectedPrompt = buildInjectedPrompt(effective);   // core_instructions 直注
        String catalogPrompt  = buildCatalogPrompt(selected);       // 可选 skill 目录（仅 name+brief）

        Map<String, SkillDefinition> byKey = indexBySkillKey(effective);

        return SkillCatalogSnapshot.builder()
            .injectedPrompt(injectedPrompt)
            .catalogPrompt(catalogPrompt)
            .effectiveSkills(effective)
            .byKey(byKey)
            .build();
    }
}
```

### 4.4 SkillReadTool 改造要点

```java
// 1. 参数别名（解决 R2）
String skillName = firstNonBlank(
    params.get("skill_name"), params.get("skillName"), params.get("name")
);
String skillKey  = firstNonBlank(
    params.get("skill_key"), params.get("skillKey"), skillName
);

// 2. required 改为 ["skill_key"] 或 ["skill_name"]（解决 R1）

// 3. 优先 DB 读取（解决 R3/R4）
SkillDefinition def = catalogSnapshot.getByKey().get(skillKey);
if (def != null && relativePath.isEmpty()) {
    return ToolOutput.builder()
        .llmResult(def.getFullContent())
        .sseEventType(ToolEventType.SKILL)
        .ssePayload(Map.of("skillKey", def.getSkillKey()))
        .build();
}
// fallback: 本地 base_dir 读附属文件（仅 dev / 有 base_dir 时）
```

### 4.5 Prompt 注入变更

**改造前**（append 到 system prompt）：

```xml
<available_skills>
  <skill><name>xxx</name><description>...</description><location>/abs/path/SKILL.md</location></skill>
  ...
</available_skills>
```

**改造后**（通用 skill 直注 + 可选 skill 轻量目录）：

```markdown
## 已激活的技能指令

### [tool-design] 工具设计
设计工具时：名称动词化、描述说明何时使用……

### [ecommerce-main-image] 电商主图
主图规范：1:1 白底、主体居中……

## 可选技能目录（用户已选择）
- ecommerce-main-image：电商主图设计与生成

> 如需某技能的完整细节，调用 skill_read_tool(skill_key="xxx")。
> 禁止一次性读取多个 skill。
```

---

## 5. 接口设计

### 5.1 获取可选 skill 列表

```
GET /agent/selectable-skills
```

**响应**（对齐 `selectable-tools` 风格）：

```json
{
  "code": 0,
  "data": [
    {
      "id": "ecommerce-main-image",
      "name": "电商主图",
      "description": "电商主图设计与生成",
      "category": "ecommerce"
    },
    {
      "id": "baoyu-xhs-images",
      "name": "小红书图片",
      "description": "小红书种草图系列生成",
      "category": "image"
    }
  ]
}
```

**实现**：查 `skill_definition WHERE selectable=1 AND enabled=1 ORDER BY sort_order`。

### 5.2 现有请求字段（不变）

| 接口 | 字段 | 说明 |
|------|------|------|
| `POST /app/create` | `skillIds: string[]` | 项目默认自选 skill |
| `POST /gpt/query` | `skillIds: string[]` | 本条消息自选 skill |
| `POST /AutoAgent` | `skillIds: string[]` | Agent 运行时注入 |

---

## 6. 分阶段实施计划

### Phase 0：止血（1～2 天，可独立上线）

> 目标：减少线上 `skill_name or file_path is required`，不依赖 DB 改造。

| 任务 | 文件 | 验收 |
|------|------|------|
| P0-1 参数别名 + 必填 | `SkillReadTool.java` | 传 `name`/`skillName` 也能读；空参被 schema 拦截 |
| P0-2 部署 skill 文件 | Dockerfile / CI | 镜像内 `{app}/skills/` 存在且 snapshot `merged > 0` |
| P0-3 日志增强 | `SkillSnapshotService` | 每次 build 打印 roots/merged/promptChars |
| P0-4 目录扁平化 | `skills/` | 每个 skill 一个顶层目录，frontmatter 合规 |

### Phase 1：DB 真源 + 两层投影（3～5 天）

> 目标：运行时以 DB 为准，通用/可选两层生效。

| 任务 | 文件 | 验收 |
|------|------|------|
| P1-1 执行 DDL | `sql/20260530_add_skill_tables_and_columns.sql` | 表与列存在 |
| P1-2 Entity + Service | `SkillDefinition*` | CRUD + 按 selectable 查询 |
| P1-3 导入脚本 | `SkillImportRunner` | 本地 skills/ → DB，含 core_instructions 初稿 |
| P1-4 SkillCatalogService | 新服务 | `selectable=0` 全进；`selectable=1` 按 skillIds |
| P1-5 Agent 注入切换 | `*Agent.java` | system prompt 含 core_instructions，不再全量 location |
| P1-6 skill_read_tool 读 DB | `SkillReadTool.java` | 线上无文件也能深读 full_content |
| P1-7 selectable-skills API | `SkillController` | 前端可渲染勾选列表 |

### Phase 2：清理与治理（2～3 天）

> 目标：移除冗余，完善可观测性。

| 任务 | 说明 | 验收 |
|------|------|------|
| P2-1 废弃文件扫描 | `skills.mode=db` 默认，filesystem 仅 dev | 线上不依赖 user.dir |
| P2-2 注入事件入库 | `message_skill.action=injected` | 可统计哪些 skill 被注入 |
| P2-3 agent 维度过滤 | planning 只注入规划相关 general skill | planning prompt 更短 |
| P2-4 移除多 roots | 删除 `SkillsRootsResolver` 4 路径逻辑 | 只剩单一导入目录 |
| P2-5 core_instructions 精修 | 运营/研发人工审核 | 每个 skill core ≤ 500 token |

### Phase 3：体验增强（可选）

| 任务 | 说明 |
|------|------|
| P3-1 Admin 后台 | skill 上下架、版本管理 |
| P3-2 命中率监控 | message_skill 聚合 → 下线僵尸 skill |
| P3-3 ObservationMasking | 深读 full_content 后 mask 历史 observation |
| P3-4 前端 skill 选择 UI | 对标 tool 选择器 |

---

## 7. 配置项

```yaml
skills:
  mode: db                          # db | filesystem（本地开发 fallback）
  import-dir: ${user.dir}/skills    # 导入脚本扫描目录
  limits:
    max-core-chars: 8000            # 注入 core_instructions 总字符上限
    max-full-bytes: 256000          # 深读 full_content 大小上限
  cache:
    ttl-minutes: 30                 # SkillCatalog 缓存 TTL
    invalidate-on-version: true     # skill_definition.version 变更即失效
```

---

## 8. 迁移与回滚

### 8.1 迁移步骤

1. **执行 DDL**（若未执行）：`sql/20260530_add_skill_tables_and_columns.sql`
2. **扁平化目录**：整理 `skills/`，移除嵌套 collection
3. **运行导入脚本**：`SkillImportRunner --dir=skills/ --default-selectable=general`
4. **人工精修** `core_instructions`（可从 full_content 前 500 字自动截取作为初稿）
5. **配置切换**：`skills.mode=db`
6. **灰度验证**：对比改造前后 prompt 长度、skill_read_tool 调用次数、任务成功率
7. **全量上线**

### 8.2 回滚策略

| 开关 | 回滚方式 |
|------|----------|
| `skills.mode=filesystem` | 切回文件扫描 MVP（Phase 0 已保证文件部署） |
| `SkillCatalogService` | 保留 `SkillSnapshotService` 委托层，一行配置切回 |
| DB 数据 | 只增不改，回滚不影响已有 conversation 数据 |

---

## 9. 验收标准

### 9.1 功能验收

- [ ] 通用 skill（selectable=0）在不传 skillIds 时仍注入 core_instructions
- [ ] 可选 skill（selectable=1）仅在 skillIds 包含时注入
- [ ] `GET /agent/selectable-skills` 返回 enabled 的可选 skill 列表
- [ ] `skill_read_tool(skill_key="xxx")` 线上无本地文件时返回 DB full_content
- [ ] 传 `name` / `skillName` 参数别名不再报 `skill_name or file_path is required`
- [ ] 空参数调用被 schema `required` 拦截或返回明确错误

### 9.2 线上验收

- [ ] 日志 `skills catalog built effective=N general=M selected=K` 中 N > 0
- [ ] 不再出现 `<location>/abs/dev/path/SKILL.md</location>` 类开发机路径
- [ ] 单次请求 system prompt 中 skill 相关字符 ≤ `max-core-chars`
- [ ] `skill_read_tool` 调用次数较改造前下降 ≥ 50%（因 core 已直注）

### 9.3 数据验收

- [ ] `message_session.skill` / `conversation.initial_skill` 与运行时注入一致
- [ ] `message_skill` 记录 injected / activated 两种 action
- [ ] `message_tool` 不再写入 skill 全文

---

## 10. 风险与对策

| 风险 | 对策 |
|------|------|
| core_instructions 质量不足 | 导入时用 full_content 前段作初稿 + 人工精修；保留 skill_read_tool 深读 |
| DB 与文件不同步 | 导入脚本 CI 化；version 字段变更触发缓存失效 |
| 前端 skillIds 与 skill_key 不一致 | 统一用 skill_key；selectable-skills 接口的 id 即 skill_key |
| 改造期间双轨运行 | Phase 1 保留 filesystem fallback；feature flag 控制 |
| token 仍超限 | core_instructions 预算 + agent 维度过滤（planning 精简集） |

---

## 11. 与现有文档关系

| 文档 | 关系 |
|------|------|
| [Skill机制改造方案.md](./Skill机制改造方案.md) | 本文是其**落地执行版**，聚焦两层模型 + 线上问题 |
| [skill-改进路线图.md](./skill-改进路线图.md) | P0 安全项已部分完成；本文 Phase 0 是子集 |
| [skill-落地实施方案.md](./skill-落地实施方案.md) | MVP 集成参考；改造后 Catalog 模式替代 Catalog→Read→Execute 的第一步 |
| [JD-Agent-Skills-设计方案.md](./JD-Agent-Skills-设计方案.md) | OpenClaw 范式参考；多 roots 方案本文建议废弃 |

---

## 12. 附录：关键代码位置索引

| 组件 | 路径 |
|------|------|
| Skill 读取工具 | `src/main/java/com/jd/genie/agent/tool/common/SkillReadTool.java` |
| 快照服务（待改造） | `src/main/java/com/jd/genie/agent/skill/SkillSnapshotService.java` |
| 文件扫描器 | `src/main/java/com/jd/genie/agent/skill/SkillLoader.java` |
| 多 roots 解析 | `src/main/java/com/jd/genie/agent/skill/SkillsRootsResolver.java` |
| Agent 上下文 | `src/main/java/com/jd/genie/agent/agent/AgentContext.java` |
| skillIds 请求字段 | `src/main/java/com/jd/genie/model/req/AgentRequest.java` |
| 可选工具参考 | `src/main/java/com/jd/genie/common/AgentSelectableToolEnum.java` |
| DDL | `sql/20260530_add_skill_tables_and_columns.sql` |
| Skill 消息入库 | `src/main/java/com/jd/genie/data/entity/MessageSkill.java` |

---

*文档版本：v1.0 | 日期：2026-06-23*
