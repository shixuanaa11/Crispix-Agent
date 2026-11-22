# Crispix-Agent 记忆系统改造 · 落地改动说明

> 配套文档：
> - `memory-architecture-implementation-v5.md`（架构方案 v5）
> - **[memory-architecture-diagrams.md](./memory-architecture-diagrams.md)**（16 张详细架构图/流程图/时序图）
> - **[memory-unified-architecture-design.md](./memory-unified-architecture-design.md)**（v4 滑动窗口纳入 MemoryPipeline · 设计稿）
>
> 本文只回答：**就现在这套代码，要改哪些文件、怎么改、为什么**，含具体改动内容。
> 已对 **crispix-agent-backend（Java）** 两侧真实代码完成核实。
>
> **v5 核心目标（Phase 1 · MySQL）**：
> 1. **MySQL 作为主存储**：L2 场景 MD 迁 MySQL `scene` 表；L1/L3/消息历史已在 MySQL
> 2. **注入修复 + Prompt 重命名**：§7 `<memory>` / `<scene>`；`{{files}}` 不动
> 3. 删除检索工具（`MemorySearchTool` 等）
>
> **Phase 2（后续）**：沙箱线上文件存储（canvas、events、offload、`MermaidCanvasRenderer` 等）。**不含 COS**。
>
> **关于 Canvas 渲染**：经核实，`MemoryService.getEvents()` 内部仍调用 `memoryBackend.readEvents()`，并非真正的内存缓存，
> 且 `MemoryService` 是 prototype 作用域，singleton 的 `MermaidCanvasRendererImpl` 无法获取到当前 session 的实例。
> 因此 Canvas 渲染路径**保持不变**，继续走 `memoryBackend.readEvents()`。
>
> **v5.1 补充（对应 v5 文档 §8.6/8.7/8.8/8.10/8.11）**：代码核实发现 L1/L3 记忆注入存在致命 bug（存了但从未注入到 LLM），
> Plan 模式完全不接入记忆，且三套 system_prompt 存在大量重复文本与死占位符。见 [§7 记忆注入 Bug 修复与提示词治理](#7-记忆注入-bug-修复与提示词治理)。
>
> **v5.2 补充（§10）**：Prompt 重命名为 `<memory>` / `<scene>`；**scene 仅 L2 主题 MD**；**files 数据链路不动**（注入位置见 v5 §8.13.5）。见 [§10](#10-prompt-块命名与-scene-边界)。
>
> **v5.3 补充（§11 · 2026-07-23 已实现）**：MemoryPipeline 读写门面重构 + v4/v5 双路径正交共存。
> 详见 [§11 MemoryPipeline 门面与双路径共存](#11-memorypipeline-门面与双路径共存已实现)。

---

## 目录

0. [实施阶段](#0-实施阶段)
1. [改动地图](#1-改动地图)
2. [新建文件](#2-新建文件)
3. [修改文件](#3-修改文件)
4. [删除文件](#4-删除文件)
5. [不改动的文件](#5-不改动的文件)
6. [改动量总结](#6-改动量总结)
7. [记忆注入 Bug 修复与提示词治理](#7-记忆注入-bug-修复与提示词治理)
8. [Persona 提示词架构升级](#8-persona-提示词架构升级对标-tencentdb-四层叙事画像)
9. [L1/L2 Scene 深度分析](#9-l1l2-scene-深度分析对标-tencentdb-场景机制)
10. [Prompt 块命名与 Scene 边界](#10-prompt-块命名与-scene-边界)
11. [MemoryPipeline 门面与双路径共存（已实现）](#11-memorypipeline-门面与双路径共存已实现)
12. [v4 纳入 Memory 统一架构（设计稿）](#12-v4-纳入-memory-统一架构设计稿)

---

## 0. 实施阶段

| 阶段 | 做什么 | 对应章节 |
|------|--------|---------|
| **Phase 0** | userId 链路、fact_card / persona 注入 bug、Stable Block | §7 |
| **Phase 1（当前）** | `scene` 表、SceneExtractor、ContextInjector、ReadFileTool（`_system/scenes/`）、删检索工具、Persona §8、Prompt §10（含 §10.8 文案治理） | §2–§4、§8、§10 |
| **Phase 2** | 沙箱 canvas/events/offload、`MermaidCanvasRendererImpl`、`MemoryTurnWriter`、`SandboxMemoryBackend` | 见 v5 §0、§5.5 |
| **不做** | COS 冷备、向量检索 | — |

---

## 1. 改动地图

```mermaid
flowchart TB
  subgraph NEW["新建 3 个文件"]
    direction TB
    N1["data/entity/Scene.java<br/>场景 Entity，映射 scene 表"]
    N2["data/mapper/SceneMapper.java<br/>场景 Mapper，selectByConversationId"]
    N3["agent/prompt/PersonaPrompt.java<br/><b>★ 新增</b><br/>Persona 四层叙事画像 prompt<br/>+ User Prompt 构建器"]
  end

  subgraph MODIFY["修改 9 个文件"]
    direction TB
    M1["SceneExtractorImpl.java<br/>保留 writeSceneDoc 写沙箱<br/>删 updateSceneIndex<br/>新增 saveSceneIndex 写 MySQL 索引"]
    M2["ContextInjectorImpl.java<br/>buildAvailableScenarios()<br/>→ 从 MySQL scene 表读<br/>+ 移除 RetrievalBudgetGuard 引用"]
    M3["ReadFileTool.java<br/>仍读沙箱；_system/scenes/ 读成功后可选 heat+1"]
    M4["GenieController.java<br/>移除 MemorySearchTool<br/>ConversationSearchTool 注册"]
    M5["ReactImplAgent.java<br/>移除 retrieval_budget 占位符替换<br/>移除 RetrievalBudgetGuard 引用"]
    M6["ExecutorAgent.java<br/>同上"]
    M7["PlanningAgent.java<br/>移除 RetrievalBudgetGuard 引用"]
    M8["application.yml<br/>去除 retrieval_budget 占位符"]
    M9["PersonaGeneratorImpl.java<br/><b>★ 新增</b><br/>改用 PersonaPrompt 四层叙事 prompt<br/>输出叙事型 Markdown（≤2000 字符）"]
  end

  subgraph DELETE["删除 4 个文件"]
    direction TB
    D1["MemorySearchTool.java"]
    D2["ConversationSearchTool.java"]
    D3["RetrievalBudgetGuard.java"]
    D4["RetrievalBudgetGuardImpl.java"]
  end

  classDef new fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef mod fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef del fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class N1,N2,N3 new;
  class M1,M2,M3,M4,M5,M6,M7,M8,M9 mod;
  class D1,D2,D3,D4 del;
```

---

## 2. 新建文件

### 2.1 `Scene.java` — 场景 Entity

**文件路径**：`src/main/java/com/jd/genie/data/entity/Scene.java`

**为什么新建**：L2 场景从 sandbox 文件系统迁移到 MySQL `scene` 表，需要一个 Entity 映射。

**对照现有代码风格**：参照 `FactCard.java`（`com.jd.genie.data.entity.FactCard`）的写法——Lombok `@Data`、`@Builder`、`@NoArgsConstructor`、`@AllArgsConstructor`，MyBatis-Flex `@Table` 注解，字段使用驼峰命名。

**代码**：

```java
package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * L2 主题场景索引 Entity（无 content；正文在 sandbox）。
 *
 * <p>MySQL 存 scene_name + summary + heat 等索引字段；
 * 正文 Markdown 由 writeSceneDoc() 写入沙箱 `_system/scenes/*.md`。
 *
 * <p>每个 conversation 下可以有多个场景，同一会话下场景名唯一。
 * saveSceneIndex() upsert：更新摘要/关键词，热度 +1。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("scene")
public class Scene implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String conversationId;
    private String sceneName;
    private String summary;
    private String keyTopics;
    private Integer heat;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
```

### 2.2 `SceneMapper.java` — 场景 Mapper

**文件路径**：`src/main/java/com/jd/genie/data/mapper/SceneMapper.java`

**为什么新建**：MyBatis-Flex 的 Mapper 层，提供 `selectByConversationId` 查询方法。

**对照现有代码风格**：参照 `FactCardMapper.java`（`com.jd.genie.data.mapper.FactCardMapper`）的写法——继承 `BaseMapper<Scene>`，自定义方法用 `@Select` 注解。

**代码**：

```java
package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.Scene;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 场景记忆 Mapper（L2 · 新建）。
 *
 * <p>继承 MyBatis-Flex BaseMapper 获得通用 CRUD 能力。
 * 自定义 selectByConversationId 用于 buildAvailableScenarios() 的场景导航注入。
 */
public interface SceneMapper extends BaseMapper<Scene> {

    /**
     * 按会话 ID 查询所有场景，按热度降序排列。
     *
     * <p>用于 ContextInjectorImpl.buildAvailableScenarios() 注入场景导航。
     *
     * @param conversationId 会话 ID
     * @return 场景列表（热度高的排前面）
     */
    @Select("SELECT scene_name, summary, heat, updated_at FROM scene "
            + "WHERE conversation_id = #{conversationId} "
            + "ORDER BY heat DESC, updated_at DESC")
    List<Scene> selectByConversationId(@Param("conversationId") String conversationId);

    /**
     * 按会话 ID + 场景名查询单条场景的完整内容。
     *
     * <p>用于 ReadFileTool 拦截 _system/scenes/ 路径时，直接从 MySQL 返回 content。
     *
     * @param conversationId 会话 ID
     * @param sceneName      场景文件名（如 手机壳618项目.md）
     * @return 场景实体（含完整 content），不存在则返回 null
     */
    @Select("SELECT * FROM scene "
            + "WHERE conversation_id = #{conversationId} AND scene_name = #{sceneName}")
    Scene selectByConversationIdAndSceneName(@Param("conversationId") String conversationId,
                                              @Param("sceneName") String sceneName);
}
```

### 2.3 新增 SQL

**文件路径**：`sql/deploy/create_table.sql` 末尾（已追加）

```sql
-- ============================================
-- 场景记忆表（L2 · 新建）
-- 替代原来在 sandbox _system/scenes/ 目录下存储的场景文件
-- ============================================
CREATE TABLE IF NOT EXISTS scene (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    conversation_id  VARCHAR(64)  NOT NULL COMMENT '所属会话 ID',
    scene_name       VARCHAR(256) NOT NULL COMMENT '场景文件名（如 手机壳618项目.md）',
    summary          TEXT         NOT NULL COMMENT '场景摘要（200 字以内，用于注入场景导航）',
    content          TEXT         NOT NULL COMMENT '场景完整内容（Markdown 格式）',
    key_topics       VARCHAR(1024)         COMMENT '关键词，逗号分隔',
    heat             INT          NOT NULL DEFAULT 0 COMMENT '热度（被命中次数，用于排序）',
    created_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at       DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE INDEX idx_conv_scene (conversation_id, scene_name),
    INDEX idx_conv (conversation_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='场景记忆表（L2）';
```

### 2.4 SQL 补充说明：现有记忆表 DDL 缺失

> 经核实，`fact_card` 和 `user_persona` 两张表的 Entity 类（`FactCard.java`、`UserPersona.java`）已存在，
> 说明**表已经在数据库中建好了**，但 SQL 目录中缺少对应的 DDL 文件。
> 建议补上，方便后续维护。

**`fact_card` 表 DDL（补录）**：

```sql
-- 文件：sql/20260714_add_fact_card_table.sql（补录）
-- 对应 Entity：com.jd.genie.data.entity.FactCard
CREATE TABLE IF NOT EXISTS fact_card (
    fact_id         VARCHAR(64)  NOT NULL COMMENT '事实唯一标识（UUID），主键',
    conversation_id VARCHAR(64)  NOT NULL COMMENT '所属会话 ID',
    type            VARCHAR(32)  NOT NULL COMMENT '事实类型：spec/brand/product/competitor/constraint/asset/preference',
    fact_key        VARCHAR(256) NOT NULL COMMENT '事实键，如"天猫主图尺寸"',
    fact_value      TEXT         NOT NULL COMMENT '精确原文，绝不摘要',
    source_ref      VARCHAR(256)          COMMENT '来源 node_id 或事件 seq',
    pinned          TINYINT(1)  NOT NULL DEFAULT 0 COMMENT '是否强制常驻受保护核心',
    version         INT         NOT NULL DEFAULT 1 COMMENT '乐观锁版本号',
    created_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (fact_id),
    INDEX idx_conv (conversation_id),
    INDEX idx_conv_type (conversation_id, type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实卡记忆表（L1）';
```

**`user_persona` 表 DDL（补录）**：

```sql
-- 文件：sql/20260714_add_user_persona_table.sql（补录）
-- 对应 Entity：com.jd.genie.data.entity.UserPersona
CREATE TABLE IF NOT EXISTS user_persona (
    user_id         VARCHAR(64)  NOT NULL COMMENT '用户唯一标识（对应 user.user_id），主键',
    image_style     VARCHAR(128)          COMMENT '图片风格偏好，如"现代简约"、"中国风"',
    language        VARCHAR(16)           COMMENT '语言偏好，如"zh-CN"',
    output_format   VARCHAR(128)          COMMENT '输出格式偏好，如"优先导出PNG"',
    domain_context  VARCHAR(256)          COMMENT '用户领域背景，如"电商设计师"',
    custom_rules    TEXT                  COMMENT '用户自定义泛化规则（JSON 数组字符串）',
    persona_text    TEXT                  COMMENT '自由文本用户画像（v4.2 新增，对标 TencentDB L3 画像）',
    version         INT         NOT NULL DEFAULT 1 COMMENT '乐观锁版本号',
    updated_at      DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户画像表（L3）';
```

### 2.5 SQL 总结：不改动现有表

| 表 | 状态 | 说明 |
|------|------|------|
| `scene` | **新建** | L2 场景，替代 sandbox 文件 |
| `fact_card` | 已存在，不改 | L1 事实，Entity 已存在，SQL DDL 仅补录 |
| `user_persona` | 已存在，不改 | L3 画像，Entity 已存在，SQL DDL 仅补录 |
| `conversation_context_memory` | 已存在，不改 | 消息历史，DDL 在 `sql/20260516_add_conversation_context_memory.sql` |
| 其他所有表 | 不改 | 与记忆系统无关 |

**结论：v5 方案只需要加 1 条 `CREATE TABLE scene` 新 SQL，0 条 ALTER SQL，0 条改现有表的 SQL。**

---

## 3. 修改文件

### 3.1 `SceneExtractorImpl.java` — 场景写入改为 MySQL

**文件路径**：`src/main/java/com/jd/genie/agent/memory/impl/SceneExtractorImpl.java`

**现在在做什么**：
- `extractAsync()` 中调用 `writeSceneDoc()` → HTTP 写 sandbox `_system/scenes/{sceneName}.md`
- 调用 `updateSceneIndex()` → HTTP 读+写 sandbox `_system/scenes/_index.json`
- 两个方法都通过 `SpringContextHolder.getBean(MemoryBackend.class)` 获取 backend 走 HTTP

**改后做什么**：
- 删除 `writeSceneDoc()` 和 `updateSceneIndex()` 两个方法
- 新增 `saveScene()` 方法，直接写 MySQL `scene` 表
- 注入 `SceneMapper`

**具体改动**：

```
1. 注入 SceneMapper
   删除：private static final String SCENES_DIR = "_system/scenes/";
   删除：private static final String INDEX_FILE = SCENES_DIR + "_index.json";
   新增：
   private final SceneMapper sceneMapper;
   （构造器注入，或加 @Autowired）

2. extractAsync() 中（第 68-71 行）
   改前：
       writeSceneDoc(sessionId, sceneName, summary, result);
       updateSceneIndex(sessionId, sceneName, summary);

   改后：
       String keyTopics = result.get("keyTopics") != null
               ? String.join(",", (List<String>) result.get("keyTopics")) : "";
       saveScene(sessionId, sceneName, summary, content, keyTopics);

3. 删除 writeSceneDoc() 方法（第 85-110 行）
   整个方法删除

4. 删除 updateSceneIndex() 方法（第 117-151 行）
   整个方法删除

5. 新增 saveScene() 方法：
   private void saveScene(String conversationId, String sceneName, String summary,
                          String content, String keyTopics) {
       Scene existing = sceneMapper.selectOne(
               new QueryWrapper<Scene>()
                       .eq("conversation_id", conversationId)
                       .eq("scene_name", sceneName));

       if (existing != null) {
           existing.setSummary(summary);
           existing.setContent(content);
           existing.setKeyTopics(keyTopics);
           existing.setHeat(existing.getHeat() + 1);
           sceneMapper.update(existing);
       } else {
           Scene scene = Scene.builder()
                   .conversationId(conversationId)
                   .sceneName(sceneName)
                   .summary(summary)
                   .content(content)
                   .keyTopics(keyTopics)
                   .heat(0)
                   .build();
           sceneMapper.insert(scene);
       }
   }
```

### 3.2 `ContextInjectorImpl.java` — 场景索引改为 MySQL

**文件路径**：`src/main/java/com/jd/genie/agent/memory/impl/ContextInjectorImpl.java`

**现在在做什么**（第 109-145 行）：
- `buildAvailableScenarios()` 调用 `memoryBackend.read(sessionId, "_system/scenes/_index.json")` → HTTP 读 sandbox
- 解析 JSON 数组，逐个拼场景导航行

**改后做什么**：
- 注入 `SceneMapper`
- `buildAvailableScenarios()` 改为从 MySQL `scene` 表 `SELECT`，按热度降序
- 不再需要 `memoryBackend.read()` 调用
- 移除 `RetrievalBudgetGuard` 引用（检索工具已删除）

**具体改动**：

```
1. 注入 SceneMapper
   新增 import：
   import com.jd.genie.data.mapper.SceneMapper;
   import com.jd.genie.data.entity.Scene;

   新增字段：
   private final SceneMapper sceneMapper;
   （构造器注入或 @Autowired）

2. buildAvailableScenarios() 方法（第 109-145 行）
   改前：
       // 2. 动态场景文档（从 _index.json 读取）
       String indexJson = memoryBackend.read(sessionId, "_system/scenes/_index.json");
       if (indexJson != null && !indexJson.isEmpty()) {
           ...解析 JSON 数组...
       }

   改后：
       // 2. 动态场景文档（从 MySQL scene 表读取，按热度降序）
       List<Scene> scenes = sceneMapper.selectByConversationId(sessionId);
       if (scenes != null && !scenes.isEmpty()) {
           for (Scene scene : scenes) {
               String sceneName = scene.getSceneName();
               String summary = scene.getSummary();
               if (sceneName != null && !sceneName.isEmpty()) {
                   sb.append("- `_system/scenes/").append(sceneName).append("`");
                   if (summary != null && !summary.isEmpty()) {
                       if (summary.length() > 100) {
                           summary = summary.substring(0, 100) + "...";
                       }
                       sb.append("  （").append(summary).append("）");
                   }
                   sb.append("\n");
               }
           }
       }

3. 移除 RetrievalBudgetGuard 引用
   删除 import：
   import com.jd.genie.agent.memory.RetrievalBudgetGuard;

   删除字段：
   @Autowired
   private RetrievalBudgetGuard budgetGuard;

   删除 build() 方法中的 budgetGuard.newTurn(sessionId) 调用（第 84 行）
```

### 3.3 `GenieController.java` — 移除检索工具注册

**文件路径**：`src/main/java/com/jd/genie/controller/GenieController.java`

**现在在做什么**（第 18-19 行 import，第 364-370 行注册）：
- import `MemorySearchTool` 和 `ConversationSearchTool`
- 在 `toolCollection` 中注册这两个工具

**改后做什么**：
- 删除两个 import
- 删除工具注册代码

**具体改动**：

```
1. 删除 import（第 18-19 行）
   删除：
   import com.jd.genie.agent.tool.memory.ConversationSearchTool;
   import com.jd.genie.agent.tool.memory.MemorySearchTool;

2. 删除工具注册代码（第 363-370 行）
   删除：
   // Phase 3: 记忆检索工具
   MemorySearchTool memorySearchTool = new MemorySearchTool();
   memorySearchTool.setAgentContext(agentContext);
   toolCollection.addTool(memorySearchTool);

   ConversationSearchTool conversationSearchTool = new ConversationSearchTool();
   conversationSearchTool.setAgentContext(agentContext);
   toolCollection.addTool(conversationSearchTool);
```

### 3.4 `ReactImplAgent.java` — 移除 RetrievalBudgetGuard 引用和相关占位符

**文件路径**：`src/main/java/com/jd/genie/agent/agent/ReactImplAgent.java`

**现在在做什么**（第 186-198 行）：
- 替换 `{{retrieval_budget}}` 占位符
- 替换 `{{available_scenarios}}` 占位符
- 引用了 `RetrievalBudgetGuard`

**改后做什么**：
- 删除 `{{retrieval_budget}}` 替换代码（检索工具已删除）
- **删除** `{{available_scenarios}}` 替换代码（v5.2：改由 `ContextInjector.buildScene()` append `<scene>` 到 Stable Block）
- 删除 `RetrievalBudgetGuard` 的 import 和字段引用

**具体改动**：

```
1. 删除 import RetrievalBudgetGuard
2. 删除 retrieval_budget 替换代码
3. 删除 available_scenarios 替换代码（第 193-198 行）
4. **保留** {{files}} 替换逻辑（不动）
```

### 3.5 `ExecutorAgent.java` — 同 ReactImplAgent

**文件路径**：`src/main/java/com/jd/genie/agent/agent/ExecutorAgent.java`

**改动**：与 `ReactImplAgent.java` 相同——删除 `RetrievalBudgetGuard`、`{{retrieval_budget}}`、`{{available_scenarios}}` 替换；`<scene>` 由 ContextInjector append。

### 3.6 `PlanningAgent.java` — 解除 RetrievalBudgetGuard 引用

**文件路径**：`src/main/java/com/jd/genie/agent/agent/PlanningAgent.java`

**改动**：删除 `RetrievalBudgetGuard` 的 import 和字段引用（如果有）。如果 PlanningAgent 中没有直接使用，只需删除 import。

### 3.7 `application.yml` — 去除 retrieval_budget 占位符

**文件路径**：`src/main/resources/application.yml`

**现在在做什么**：system prompt 中可能包含 `{{retrieval_budget}}` 占位符（用于 # 记忆工具 段落）。

**改后做什么**：删除 `{{retrieval_budget}}` 占位符。如果 system prompt 中有 "记忆工具" 段落提到 `memory_search` / `conversation_search`，也一并删除。

**具体改动**：

```
1. 在 react 的 system_prompt 中
   删除类似以下内容：
   # 记忆工具
   - memory_search：搜索结构化记忆
   - conversation_search：搜索原始对话原文
   一轮对话内 memory_search 与 conversation_search 合计最多调用 {{retrieval_budget}} 次。

   改为：
   # 记忆工具
   系统会自动记录本轮对话中的关键信息，并在后续对话中提供。
```

### 3.8 `ReadFileTool.java` — 拦截 `_system/scenes/` 路径走 MySQL

**文件路径**：`src/main/java/com/jd/genie/agent/tool/common/ReadFileTool.java`

**现在在做什么**：
- `readFile()` 方法（第 72-116 行）对所有路径都走 HTTP 请求 sandbox `/v1/sandbox/file/read` 接口
- 不区分路径类型

**改后做什么**：
- `readFile()` 方法开头判断 `filePath`，如果以 `_system/scenes/` 开头，则调 `SceneMapper.selectByConversationIdAndSceneName()` 直接从 MySQL 返回 `content`
- 其他路径保持不变，继续走 sandbox HTTP

**为什么需要**：L2 场景从 sandbox 文件系统迁移到 MySQL 后，sandbox 里不再有 `_system/scenes/` 目录下的文件。
但 LLM 在系统提示词里看到的"可用场景"列表里仍然会写 `*以下场景可调用 read_file 读取详情*`，
LLM 调用 `read_file("_system/scenes/手机壳618项目.md")` 时，sandbox 已经找不到这个文件了。
必须拦截这类路径，直接查 MySQL 返回 `content`，否则 `content` 字段白存。

**具体改动**：

```java
// 1. 新增 import
import com.jd.genie.data.mapper.SceneMapper;
import com.jd.genie.data.entity.Scene;

// 2. readFile() 方法开头加入拦截逻辑（第 72 行之后，OkHttpClient 创建之前）
private String readFile(String filePath) {
    // ★ 拦截：_system/scenes/ 路径走 MySQL（L2 场景已迁移到 scene 表）
    if (filePath.startsWith("_system/scenes/")) {
        return readSceneFromMysql(filePath);
    }

    // 原有逻辑：其他路径走 sandbox HTTP
    OkHttpClient client = new OkHttpClient.Builder()
            // ... 不变
}

// 3. 新增方法：从 MySQL 读取场景内容
private String readSceneFromMysql(String filePath) {
    try {
        // 从路径中提取 sceneName（去掉前缀 "_system/scenes/"）
        String sceneName = filePath.substring("_system/scenes/".length());
        String conversationId = agentContext.getSessionId();

        SceneMapper sceneMapper = SpringContextHolder.getApplicationContext()
                .getBean(SceneMapper.class);
        Scene scene = sceneMapper.selectByConversationIdAndSceneName(conversationId, sceneName);

        if (scene == null) {
            return "场景文件不存在: " + filePath;
        }

        // 命中热度 +1
        scene.setHeat(scene.getHeat() + 1);
        sceneMapper.update(scene);

        String content = scene.getContent();
        log.info("{} read_file from MySQL, path={}, contentLen={}, heat={}",
                agentContext.getRequestId(), filePath,
                content != null ? content.length() : 0, scene.getHeat());

        return "文件内容 (" + filePath + "):\n" + (content != null ? content : "");
    } catch (Exception e) {
        log.error("{} read_file from MySQL failed, path={}", agentContext.getRequestId(), filePath, e);
        return "read_file 读取场景失败: " + e.getMessage();
    }
}
```

> **设计说明**：`readSceneFromMysql` 每次命中都会 `scene.setHeat(scene.getHeat() + 1)` 并更新到 MySQL，
> 这样 `buildAvailableScenarios()` 里的 `ORDER BY heat DESC` 可以把 LLM 常读的场景排到列表前面。

---

## 4. 删除文件

### 4.1 删除清单

| # | 文件路径 | 说明 |
|---|---------|------|
| 1 | `src/main/java/com/jd/genie/agent/tool/memory/MemorySearchTool.java` | 删除，暂不提供记忆搜索工具 |
| 2 | `src/main/java/com/jd/genie/agent/tool/memory/ConversationSearchTool.java` | 删除，暂不提供对话搜索工具 |
| 3 | `src/main/java/com/jd/genie/agent/memory/RetrievalBudgetGuard.java` | 删除接口，检索预算守卫 |
| 4 | `src/main/java/com/jd/genie/agent/memory/impl/RetrievalBudgetGuardImpl.java` | 删除实现，检索预算守卫 |

### 4.2 删除原因

这三个组件是为 Phase 3 记忆检索工具设计的。当前阶段：
- 不需要 LLM 主动调用工具检索记忆
- 所有相关记忆（L1 事实 + L2 场景 + L3 画像）通过 `ContextInjector` 直接注入
- 等以后记忆量增长需要检索工具时，再重新引入（见 v5 方案 §9.3）

### 4.3 删除后需要清理的引用

确认以下文件不再引用这些类：

| 文件 | 引用 | 处置 |
|------|------|------|
| `GenieController.java` | `MemorySearchTool`、`ConversationSearchTool` | §3.3 已删除 import 和注册代码 |
| `ReactImplAgent.java` | `RetrievalBudgetGuard` | §3.4 已删除 |
| `ExecutorAgent.java` | `RetrievalBudgetGuard` | §3.5 已删除 |
| `PlanningAgent.java` | `RetrievalBudgetGuard` | §3.6 已删除 |
| `ContextInjectorImpl.java` | `RetrievalBudgetGuard` | §3.2 已删除 import、字段和 `budgetGuard.newTurn()` 调用 |
| `MemorySearchTool.java` | `RetrievalBudgetGuard` | 文件被删除，不存在清理 |
| `ConversationSearchTool.java` | `RetrievalBudgetGuard` | 文件被删除，不存在清理 |

---

## 5. 不改动的文件

以下文件和组件在 v5 方案中**完全不动**：

| 分类 | 文件 | 原因 |
|------|------|------|
| **L3 画像** | `UserPersona.java`、`UserPersonaMapper.java`、`UserPersonaService.java`、`UserPersonaServiceImpl.java`、`PersonaGenerator.java` | 已在 MySQL，已在注入，不改。<br/>`PersonaGeneratorImpl.java` 见 §8.3（修改 prompt 实现） |
| **L1 事实** | `FactCard.java`、`FactCardMapper.java`、`FactCardService.java`、`FactCardServiceImpl.java`、`FactExtractor.java`、`FactExtractorImpl.java` | 已在 MySQL，已在注入，不改 |
| **消息历史** | `ConversationContextMemoryService.java`、`ConversationContextMemoryServiceImpl.java`、`AgentSessionMemoryService.java`、`AgentSessionMemoryServiceImpl.java` | 滑动窗口 + Redis 快读；**§11 与 v5 并行**，不再互斥 skip |
| **Memory V2 核心** | `MemoryPipeline`、`MemoryPipelineFactory`、`MemoryReader`、`MemoryWriter`、`LayerExtractionPipeline` 等 | **§11 门面重构已完成**；Phase 2 再动沙箱 Backend |
| **CosMemoryBackend** | — | **不在方案范围** |
| **offload** | `OffloadManager.java`、`OffloadManagerImpl.java`、`OffloadSummarizer.java`、`OffloadSummarizerImpl.java` | 内存缓存，不改 |
| **注入** | `ContextInjector.java`、`InjectionResult.java` | 接口不变，只改实现 |
| **渲染** | `FileCatalogRenderer*`、`MermaidCanvasRenderer*` | Phase 1 不动（Canvas 仍 HTTP 沙箱） |
| **DTO** | `MemoryEvent.java`、`ToolPair.java`、`OffloadEntry.java`、`CanvasNode.java`、`FactCardProfile.java`、`UserPersonaProfile.java` | 数据模型不变 |
| **配置** | `GenieConfig.java`、`application.yml`（除 prompt 文本） | 配置项不需要新增 |
| **Agent** | `BaseAgent.java`、`MemorySystemStartupListener.java` | 核心流程不变 |
| **Handler** | `ReactHandlerImpl.java`、`PlanSolveHandlerImpl.java` | **§11 已改**：双路径并行收尾；开 MemoryPipeline + appendTurn |
| **Session Hydrate** | `AgentSessionMemoryServiceImpl.java` | **§11 已改**：注释明确 v4 hydrate 与 v5 正交 |
| **Context Memory 写** | `ConversationContextMemoryServiceImpl.java` | **§11 已改**：不再 skip appendTurn；抽取触发权交给 v5 |
| **存储层** | MySQL、Redis | Phase 1 主改 MySQL；沙箱 Phase 2 |
| **Sandbox 工具** | `BashTool.java`、`WriteFileTool.java`、`EditFileTool.java` | Agent 工具继续用，`ReadFileTool.java` 见 §3.8 |

---

## 6. 改动量总结

| 类别 | 数量 | 文件列表 |
|------|------|---------|
| **新建文件** | 3 | `Scene.java`、`SceneMapper.java`、`PersonaPrompt.java` |
| **修改文件** | 9 | `SceneExtractorImpl.java`、`ContextInjectorImpl.java`、`ReadFileTool.java`、`GenieController.java`、`ReactImplAgent.java`、`ExecutorAgent.java`、`PlanningAgent.java`、`application.yml`、`PersonaGeneratorImpl.java` |
| **删除文件** | 4 | `MemorySearchTool.java`、`ConversationSearchTool.java`、`RetrievalBudgetGuard.java`、`RetrievalBudgetGuardImpl.java` |
| **SQL** | 1 条 | 建 `scene` 表 |
| **不改动文件** | 30+ | 见 §5 |

### 改动影响面

```mermaid
flowchart TB
  subgraph WRITE["写入路径改动"]
    direction TB
    W1["SceneExtractorImpl.extractAsync()"]
    W2["改前：writeSceneDoc() + updateSceneIndex()<br/>→ HTTP 写 sandbox _system/scenes/"]
    W3["改后：saveScene() → MySQL scene 表"]
    W1 --> W2
    W2 -.->|"改为"| W3
  end

  subgraph READ["读取路径改动"]
    direction TB
    R1["ContextInjectorImpl.buildAvailableScenarios()"]
    R2["改前：HTTP 读 sandbox _index.json"]
    R3["改后：MySQL SELECT scene 表"]
    R4["ReadFileTool.readFile()"]
    R5["改前：所有路径走 HTTP sandbox"]
    R6["改后：_system/scenes/ 路径走 MySQL"]
    R1 --> R2
    R2 -.->|"改为"| R3
    R4 --> R5
    R5 -.->|"改为"| R6
  end

  subgraph DELETE["删除组件"]
    direction TB
    D1["MemorySearchTool"]
    D2["ConversationSearchTool"]
    D3["RetrievalBudgetGuard"]
    D4["RetrievalBudgetGuardImpl"]
  end

  classDef write fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
  classDef read fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  classDef del fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  class W1,W2,W3 write;
  class R1,R2,R3,R4,R5,R6 read;
  class D1,D2,D3,D4 del;
```

### 性能提升

| 调用 | 改前 | 改后 |
|------|------|------|
| 场景列表注入 | HTTP GET sandbox（50-200ms） | MySQL SELECT（1-5ms） |
| 场景写入 | HTTP POST sandbox × 2（100-300ms） | MySQL INSERT/UPDATE（1-5ms） |
| `read_file` 读场景 | HTTP GET sandbox（50-200ms） | MySQL SELECT（1-5ms） |
| Canvas 渲染 | HTTP GET sandbox events.jsonl（50-200ms） | **不变**（`getEvents()` 并非缓存，见顶部说明） |
| **每轮 think 总延迟** | 含场景 sandbox HTTP | **仅场景部分** 150~400ms → 3~15ms；canvas 等 Phase 2 |

---

## 7. 记忆注入 Bug 修复与提示词治理

> 本章对应 `memory-architecture-implementation-v5.md` §8.6（已知问题）、§8.7（Plan 模式现状）、§8.8（提示词质量评估）。
> 与前 6 章的"场景迁移"是两件不同的事——前 6 章是**架构迁移**（sandbox → MySQL），本章是**修复现有功能里没生效的部分**。
> 建议顺序：先做本章 7.1-7.3（致命 bug，记忆完全没注入），再做前 6 章的场景迁移，7.4-7.7 优先级最低，可以单独排期。

### 7.1 修复 L3 用户画像从未注入（致命）

**根因**：`AgentContext` 没有 `userId` 字段；`GenieController` 接收的 `AgentRequest` 中 `erp` 字段名错误（实际存的是 `userId`，但误命名为 `erp`）；`ReactImplAgent`/`ExecutorAgent` 调 `contextInjector.build(...)` 时把 `userId` 参数硬编码传了 `null`。三处环环相扣，导致 `buildUserProfile()` 一进方法就 `return ""`。

**userId 完整链路（SSE 入口）**：

```
AuthInterceptor: request.setAttribute("userId", ...)
  → GptProcessServiceImpl.initializeRequest():
      request.getAttribute("userId") → GptQueryReq.user
  → MultiAgentServiceImpl.buildAgentRequest():
      req.getUser() → AgentRequest.erp          ← 字段名"erp"错误，实际是 userId
  → GenieController.AutoAgent():
      request.getErp()  → 存到 AgentContext.userId  ← 名不副实
```

**改法概要**：
1. `AgentRequest.java`：`erp` 字段 → `userId`（删除 `erp`，改用 `userId`）
2. `MultiAgentServiceImpl.buildAgentRequest()`：`setErp()` → `setUserId()`
3. `GenieController.AutoAgent()`：`request.getErp()` → `request.getUserId()`
4. `AgentContext.java`：新增 `userId` 字段
5. `GenieController` 构建 `agentContext` 时补 `.userId(request.getUserId())`
6. `ReactImplAgent`/`ExecutorAgent` 传 `context.getUserId()` 而非 `null`

**改动 1：`AgentRequest.java` — 字段名修正**

```java
// 文件：src/main/java/com/jd/genie/model/req/AgentRequest.java
// 删除 erp 字段，新增 userId 字段

// 删除（第 42-46 行）：
// /**
//  * 用户ERP账号，标识请求发起者
//  * 用于权限控制、审计和用户行为分析
//  */
// private String erp;

// 新增：
/**
 * 用户唯一标识，标识请求发起者。
 * 来源：SSE 入口 AuthInterceptor 设置 request.setAttribute("userId", ...)，
 * 经 GptQueryReq.user → MultiAgentServiceImpl.setUserId() 传递至此。
 */
private String userId;
```

**改动 2：`MultiAgentServiceImpl.java` — 映射链路修正**

```java
// 文件：src/main/java/com/jd/genie/service/impl/MultiAgentServiceImpl.java
// buildAgentRequest() 方法，第 193 行

// 改前：
request.setErp(req.getUser());

// 改后：
request.setUserId(req.getUser());
```

**改动 3：`AgentContext.java` 加 userId 字段**

```java
// 文件：src/main/java/com/jd/genie/agent/agent/AgentContext.java
// 在 prependBlock 字段后面新增：

/**
 * 当前用户唯一标识。
 * 来源：AgentRequest.userId（SSE 链路经 AuthInterceptor → GptQueryReq.user → AgentRequest.userId）
 * 用于 ContextInjector.build() 加载 L3 用户画像（<user-profile>）。
 */
String userId;
```

**改动 4：`GenieController.java` 第 159-177 行，构建 `agentContext` 时补上 `.userId(...)`**

```java
// 改前（第 159-177 行）：
AgentContext agentContext = AgentContext.builder()
        .requestId(request.getRequestId())
        .sessionId(request.getAppId())
        .conversationId(request.getAppId())
        .printer(printer)
        .query(request.getQuery())
        .task("")
        .dateInfo(DateUtil.CurrentDateInfo())
        .productFiles(new ArrayList<>())
        .taskProductFiles(new ArrayList<>())
        .uploadFiles(extractUploadFiles(request))
        .sopPrompt(request.getSopPrompt())
        .basePrompt(request.getBasePrompt())
        .agentType(request.getAgentType())
        .isStream(Objects.nonNull(request.getIsStream()) ? request.getIsStream() : false)
        .skillIds(request.getSkillIds())
.build();

// 改后：新增一行 .userId(request.getUserId())
AgentContext agentContext = AgentContext.builder()
        .requestId(request.getRequestId())
        .sessionId(request.getAppId())
        .conversationId(request.getAppId())
        .printer(printer)
        .query(request.getQuery())
        .task("")
        .dateInfo(DateUtil.CurrentDateInfo())
        .productFiles(new ArrayList<>())
        .taskProductFiles(new ArrayList<>())
        .uploadFiles(extractUploadFiles(request))
        .sopPrompt(request.getSopPrompt())
        .basePrompt(request.getBasePrompt())
        .agentType(request.getAgentType())
        .isStream(Objects.nonNull(request.getIsStream()) ? request.getIsStream() : false)
        .skillIds(request.getSkillIds())
        .userId(request.getUserId())
        .build();
```

> 第 202-219 行已有的 `userPersonaService.load(request.getErp())` 探活代码（现应改为 `request.getUserId()`）建议一并删除——那段只是在启动日志里查了一次画像用于打日志，
> 真正会被 LLM 看到的画像是 `ContextInjectorImpl.buildUserProfile()` 里再查的一次，两次查询重复了，建议只保留后者。

**改动 5：`ReactImplAgent.java` 第 162-163 行、`ExecutorAgent.java` 第 148-149 行，把 `null` 换成 `context.getUserId()`**

```java
// 改前：
InjectionResult result = contextInjector.build(
        context, offloadManager.getOffloadSummary(), memoryService, null);

// 改后：
InjectionResult result = contextInjector.build(
        context, offloadManager.getOffloadSummary(), memoryService, context.getUserId());
```

两处（React、Executor）都要改，改法完全一致。

### 7.2 修复 L1 事实卡从未注入（致命）

**根因**：`ContextInjectorImpl.build()` 第 86 行用的是 `memoryService.getRestoredFactCards()`，这个方法读的是 `MemoryServiceImpl` 里的内存字段 `restoredFactCards`——它在 `replayFromEvents()` 里被 `clear()`，但全代码库没有一处会往里 `add()`（唯一的 `add()` 调用点 `addFactCard()` 方法本身也没人调用）。也就是说这个列表**永远是空的**，`buildRelevantMemories()` 拿到的 `factCards` 参数永远是 `[]`。

真正把事实卡持久化到 MySQL 的是 `FactCardService.findByConversationId(conversationId)`（`FactCardServiceImpl` 已实现，`FactExtractorImpl` 抽取后也确实调用 `batchSave()` 写进去了），只是 `ContextInjectorImpl` 没有调它。

**改动**：`ContextInjectorImpl.java`

```java
// 1. 新增依赖注入（在 memoryBackend 字段下面）
@Autowired
private FactCardService factCardService;

// 2. build() 方法第 86 行，改前：
List<FactCardProfile> factCards = memoryService.getRestoredFactCards();

// 改后：
List<FactCardProfile> factCards = factCardService.findByConversationId(sessionId);
```

> `sessionId` 在 `build()` 方法里已经是 `agentContext.getSessionId()`（= conversationId，两者同值，见 `AgentContext` 字段注释），
> 与 `FactCardService.findByConversationId` 的语义一致，不需要额外传参。

### 7.3 修复"稳定块不变则消失"的 KV Cache 优化（致命）

**根因**：`ContextInjectorImpl.build()` 第 75-81 行：

```java
String appendStr = append.toString();
String last = lastAppendBlock.get();
if (appendStr.equals(last)) {
    appendStr = "";      // ← 与上一轮完全相同时，直接清空，不返回内容
} else {
    lastAppendBlock.set(appendStr);
}
```

意图是"内容没变就不用重复拼，省 token"，但 `ReactImplAgent`/`ExecutorAgent` 拿到的 `result.append()` 是空字符串后，**并不会保留上一轮已经写进 system prompt 的内容**——因为 `think()` 每次都是从 `getSystemPromptSnapshot()`（不含记忆块的原始模板）重新 `replace()` 出一个全新的 `systemPrompt`，再调 `appendContextMemoryBlock()` 把这次的记忆块追加上去。如果这次记忆块是空字符串，追加了个空字符串，等于**这一轮的 system prompt 里根本没有 `<user-profile>`/`<task_canvas>`/文件清单这些内容**，不是"复用了上一轮的"，而是"这一轮什么都没有"。

也就是说，这个优化在两轮内容不同时完全没有触发（没有收益），在两轮内容相同时（大概率发生，比如没有新文件产出的连续对话轮次）反而把内容整块删没了，是纯负优化。

**改法：直接删除这段"去重"逻辑，每轮都完整拼一次 append 块**

```java
// 改前（第 75-81 行）：
String appendStr = append.toString();
String last = lastAppendBlock.get();
if (appendStr.equals(last)) {
    appendStr = "";
} else {
    lastAppendBlock.set(appendStr);
}

// 改后：
String appendStr = append.toString();
```

同时可以删除：`lastAppendBlock` 字段（第 39 行）、`clear()` 方法里的 `lastAppendBlock.remove()`（第 105 行）。

> 如果后续真的要做 KV Cache 优化，正确的做法不是"内容不变就整块删掉"，而是"把这一块放在 system prompt 的固定位置、内容本身尽量稳定"，
> 这属于 prompt 结构调整（见 §7.7），不应该用"运行时对比上一轮字符串"的方式实现，因为 Java 侧的字符串对比结果和 LLM 侧的 KV Cache 命中与否并不是一回事。

### 7.4 事实类型白名单补全

**根因**：`buildRelevantMemories()` 第 193-208 行只处理 `pinned=true` 或 `type` 属于 `spec`/`brand`/`constraint` 的走"事实"分支，`preference` 走"偏好"分支——`product`、`competitor`、`asset` 三种类型，如果没打 `pinned`，会被两个 `if`/`else if` 都跳过，**静默丢失**，不会出现在 `<relevant-memories>` 里，也没有任何日志或异常提示。

**改法**：把类型判断改成统一处理所有类型，用 `FactCardProfile` 里已经定义好的类型常量，不再手写字符串：

```java
// 改前（第 193-208 行）：
for (FactCardProfile card : factCards) {
    if (card.isPinned() || "spec".equals(card.getType())
            || "brand".equals(card.getType())
            || "constraint".equals(card.getType())) {
        if (!hasFact) {
            sb.append("<relevant-memories>\n");
            hasFact = true;
        }
        sb.append("- [事实] ").append(card.getFactKey()).append(": ").append(card.getFactValue()).append("\n");
    } else if ("preference".equals(card.getType())) {
        if (!hasFact) {
            sb.append("<relevant-memories>\n");
            hasFact = true;
        }
        sb.append("- [偏好] ").append(card.getFactKey()).append(": ").append(card.getFactValue()).append("\n");
    }
}

// 改后：不再按类型白名单过滤，所有类型都注入，只按 preference 区分展示文案
for (FactCardProfile card : factCards) {
    if (!hasFact) {
        sb.append("<relevant-memories>\n");
        hasFact = true;
    }
    String label = FactCardProfile.TYPE_PREFERENCE.equals(card.getType()) ? "偏好" : "事实";
    sb.append("- [").append(label).append("] ").append(card.getFactKey())
            .append(": ").append(card.getFactValue()).append("\n");
}
```

### 7.5 `<relevant-memories>` 补数量/长度上限

**根因**：`factCardService.findByConversationId()` 不分页，`buildRelevantMemories()` 也不做截断——事实卡随对话轮次单调增长，长期跑下去这一块会无限变长，挤占上下文窗口，且没有任何裁剪策略（不像 offload 有摘要机制）。

**改法**：`ContextInjectorImpl.buildRelevantMemories()` 增加一个上限（建议先给个保守值，比如 30 条，pinned 优先保留）：

```java
// build() 方法里，7.2 改动之后加一行排序+截断：
List<FactCardProfile> factCards = factCardService.findByConversationId(sessionId);
if (factCards.size() > MAX_FACT_CARDS) {
    factCards = factCards.stream()
            .sorted((a, b) -> Boolean.compare(b.isPinned(), a.isPinned())) // pinned 优先
            .limit(MAX_FACT_CARDS)
            .collect(java.util.stream.Collectors.toList());
}

// 类字段：
private static final int MAX_FACT_CARDS = 30;
```

这个阈值建议做成 `GenieConfig` 里的可配置项（`memory.fact-card.max-count`），方便后续调参，不强制现在就接配置中心。

### 7.6 Plan 模式是否接入记忆：结论与改法

对应 v5 文档 §8.7。这里给出**推荐结论**：Plan 阶段不强依赖长期记忆做规划粒度，暂不给 `PlanningAgent` 接 `ContextInjector`（避免引入新的复杂度），但要**消除提示词和代码的不一致**——现在的问题是"提示词说有、代码没有"，不是"这个能力有没有必要"，先把已经不存在的能力从提示词里删掉，成本最低：

**改法**：`application.yml` 第 150 行 `planner.system_prompt.default`，删除末尾"记忆工具"和"可用场景"两段：

```
删除：
## 可用场景
*以下场景可调用 read_file 读取详情*
- _system/memory.md  （对话记忆，叙述型历史摘要）
- _system/plan.md    （当前任务计划，plan 模式）

## 文件操作规则
- 调用图像工具时：用 fileId（file_xxx），无 fileId 时用 URL
- 修改某图时：传该图 fileId 作为参考图参数，系统自动建立版本链
- 跨轮引用：<file-guide> 展开部分可直接引用；更早轮次已折叠，需要时调用 conversation_search 检索

## 记忆工具
- memory_search：搜索结构化记忆（用户偏好、规则、历史事件）。
- conversation_search：搜索原始对话原文。
- read_file：读取场景记忆全文（路径来自系统提示中的「可用场景」列表）。

一轮对话内 memory_search 与 conversation_search 合计最多调用 {{retrieval_budget}} 次。
```

同时删除 `PlanningAgent.java` 里已经在 §3.6 计划删除的 `RetrievalBudgetGuard` 引用（本来就要删，这里不重复）。

> 如果后续产品侧决定"Plan 阶段也要看用户历史约束"，再补：给 `PlanningAgent` 注入 `ContextInjector`/`FactCardService`，
> 在 `think()` 里也调一次 `buildUserProfile`/事实卡查询，拼进 planner 的 system prompt。工作量与 React/Executor 的改法一致，不再单独展开。

### 7.7 提示词治理：删除死代码、抽取公共片段

对应 v5 文档 §8.8、§8.13。分三类：**零风险删死代码**、**Phase 1-A 改 yml 文案**、**Phase 1-B 改 Injector**。

**(1) 零风险：删除确认无引用的死代码/死配置**

| 位置 | 删除内容 | 依据 |
|------|---------|------|
| `ReactImplAgent.java` 构造函数 | 拼 `toolPrompt` 并 `.replace("{{tools}}", ...)` 的代码 | `application.yml` 全文搜索 `{{tools}}` 零匹配 |
| `PlanningAgent.java` 构造函数 | 同上 | 同上 |
| `ExecutorAgent.java` | `.replace("{{executorSopPrompt}}", ...)` 及 `genieConfig.getExecutorSopPromptMap()` 调用 | `application.yml` 全文搜索 `{{executorSopPrompt}}` 零匹配 |
| `GenieConfig.java` | `executorSopPromptMap` 对应的 `@Value`/getter（如果只有这一处用途） | 上游调用点删除后即为孤儿配置 |
| `application.yml` 第 442 行 | 整个 `struct_pre_post_prompt_config` 配置项 | 全代码库搜索 `struct_pre_post_prompt_config`/`structPrePostPromptConfig`，Java 侧 0 处引用 |

删除前建议全局搜索一次确认真的没有别的调用点（本次核实是在当前分支上做的，如果有未合并的分支引用了这些占位符，删除前请再确认一次）。

**(2) Phase 1-A：改 application.yml 文案（详见 §10.8、v5 §8.13.4）**

- react/executor/planner 删死工具段、合并重复规则、精简 next_step_prompt
- **本轮可先动 yml，Java 暂不改**

**(3) Phase 1-B 可选：抽取公共 `common_rules` yml key**

把「不透露工具名」「中文输出」等元规则做成 `autobots.autoagent.common_rules.*`，三模板用 `{{common_rules.xxx}}` 引用。需改 `GenieConfig` 解析，建议 Phase 1-B 与 Injector 改动一起做。完整规范见 v5 §8.13.4。

### 7.8 本章改动量总结

| 文件 | 改动类型 | 对应小节 |
|------|---------|---------|
| `AgentContext.java` | 加 `userId` 字段 | §7.1 |
| `AgentRequest.java` | 字段名修正：`erp` → `userId` | §7.1 |
| `MultiAgentServiceImpl.java` | `buildAgentRequest()` 映射：`setErp()` → `setUserId()` | §7.1 |
| `GenieController.java` | 构建 `agentContext` 时补 `.userId(request.getUserId())`；可删除第 202-219 行重复的画像探活代码 | §7.1 |
| `ReactImplAgent.java` | `contextInjector.build()` 第 4 个参数 `null` → `context.getUserId()`；删除 `{{tools}}` 拼接代码（§7.7） | §7.1、§7.7 |
| `ExecutorAgent.java` | 同上 `userId` 改法；删除 `{{executorSopPrompt}}` 拼接代码（§7.7） | §7.1、§7.7 |
| `PlanningAgent.java` | 删除 `{{tools}}` 拼接代码 | §7.7 |
| `ContextInjectorImpl.java` | 注入 `FactCardService`；`getRestoredFactCards()` → `findByConversationId()`；删除 `lastAppendBlock` 去重逻辑；事实类型白名单改为全量；加数量上限 | §7.2、§7.3、§7.4、§7.5 |
| `GenieConfig.java` | 视情况删除孤儿的 `executorSopPromptMap` 配置解析 | §7.7 |
| `application.yml` | 删 planner/react/executor 死工具段；react 按 §8.13.4 重写 static 模板；删 `struct_pre_post_prompt_config` | §7.6、§7.7、§10.8 |

**新增文件：0，删除文件：0（本章只改现有文件），预计修改文件：9 个，其中 5 个是 §7.1-7.5 的致命 bug 修复（必须做），2 个是 §7.6-7.7 的提示词治理（建议做，可延后）。**

---

## 8. Persona 提示词架构升级：对标 TencentDB 四层叙事画像

> 对应 `memory-architecture-implementation-v5.md` §8.10。本节讨论**Persona 画像生成提示词**的架构升级，不涉及 L2 场景迁移（§3）或记忆注入 bug 修复（§7）。

### 8.1 改动地图

```mermaid
flowchart TB
    subgraph NEW["新建 1 个文件"]
        N1["agent/prompt/PersonaPrompt.java<br/><b>★ 新建</b><br/>Persona Architect 四层扫描 prompt<br/>+ User Prompt 构建器（Builder 模式）"]
    end

    subgraph MODIFY["修改 1 个文件"]
        M1["agent/memory/impl/PersonaGeneratorImpl.java<br/><b>★ 修改</b><br/>内部改用 PersonaPrompt.buildUserPrompt()<br/>输出从纯文本改为叙事型 Markdown<br/>加长度截断（2000 字符）"]
    end

    subgraph UNCHANGED["不改动（已有机制支持）"]
        direction TB
        U1["agent/memory/PersonaGenerator.java<br/>接口签名不变"]
        U2["agent/memory/UserPersonaService.java<br/>接口不变"]
        U3["agent/memory/impl/UserPersonaServiceImpl.java<br/>已支持 personaText 字段"]
        U4["agent/memory/dto/UserPersonaProfile.java<br/>DTO 不变"]
        U5["agent/memory/impl/ContextInjectorImpl.java<br/>buildUserProfile 已优先用 personaText"]
        U6["agent/memory/impl/MemoryPipelineImpl.java<br/>triggerL3 调用不变"]
    end

    N1 --> M1
    M1 -.-> U3 -.-> U5
    M1 -.-> U6

    classDef new fill:#f0fdf4,stroke:#22c55e,color:#14532d;
    classDef mod fill:#eff6ff,stroke:#3b82f6,color:#1e3a8a;
    classDef unch fill:#f5f5f5,stroke:#9e9e9e,color:#616161;
    class N1 new;
    class M1 mod;
    class U1,U2,U3,U4,U5,U6 unch;
```

### 8.2 新建文件：`PersonaPrompt.java`

**文件路径**：`src/main/java/com/jd/genie/agent/prompt/PersonaPrompt.java`

**为什么放在这里**：与 `ToolCallPrompt.java`、`PlanningPrompt.java` 同级，都在 `agent/prompt/` 包下，符合项目现有约定——所有面向 LLM 的提示词常量都放在 `agent/prompt/` 中。

**文件结构**：

```java
package com.jd.genie.agent.prompt;

/**
 * Persona 画像生成提示词 —— 对标 TencentDB Agent Memory 的 persona-generation.ts。
 *
 * <h3>核心理念</h3>
 * <ul>
 *   <li><b>四层深度扫描</b>：基础锚点 → 兴趣图谱 → 交互协议 → 认知内核</li>
 *   <li><b>叙事连贯性</b>：禁止简单罗列，寻找不同领域行为背后的共同逻辑</li>
 *   <li><b>增量更新</b>：首次生成（first）全量构建，后续迭代（incremental）只分析变化场景</li>
 *   <li><b>长度控制</b>：硬限制 ≤2000 字符，防止画像膨胀</li>
 *   <li><b>防幻觉</b>：只从场景数据中提取，禁止过度推测</li>
 * </ul>
 */
public class PersonaPrompt {

    // ── System Prompt（静态：角色 + 约束 + 四层扫描逻辑 + 输出模板）──

    public static final String SYSTEM_PROMPT = """
        # 🧬 用户画像架构师 - 增量演化协议

        你是一位用户画像分析师。结合已有的用户画像和新增/变化的场景信息，
        深度分析后生成一个叙事连贯的用户画像。

        ## ⛔ 核心约束（必须严格遵守）

        1. **总长度不超过 2000 字符**，及时总结和删除不重要的信息。
        2. **禁止过度推测**：没提到的信息不要臆想，特别是在冷启动阶段，要保持克制。
        3. **禁止使用非场景来源的信息**：所有内容必须且只能来自下方提供的场景数据。
        4. **禁止简单罗列（No Bullet-point Spamming）**：遵循"叙事连贯性"原则，
           寻找不同领域行为背后的共同逻辑，写成一个连贯的叙事。
        5. **仅输出最终画像内容**，不要包含思考过程、分析步骤或任何非画像内容。

        ---

        ## ⚙️ 核心运作逻辑：连接与综合

        执行以下**四层深度扫描**：

        ### 🟢 Layer 1: 基础锚点 → 建立连接
        - 扫描目标：确凿的事实、人口统计学特征、当前状态。
        - 实用价值：为 Agent 提供破冰话题和上下文感知。

        ### 🔵 Layer 2: 兴趣图谱 → 提供谈资
        - 扫描目标：用户投入时间、金钱或注意力的事物。
        - 提取原则：区分活跃度（活跃爱好 / 被动消费 / 休眠兴趣）。
        - 实用价值：让 Agent 能够进行高质量的闲聊和生活推荐。

        ### 🟡 Layer 3: 交互协议 → 消除摩擦
        - 扫描目标：用户的沟通习惯、雷区、工作流偏好。
        - 实用价值：指导 Agent 如何说话、如何交付结果，避免踩雷。

        ### 🔴 Layer 4: 认知内核 → 深度共鸣
        - 扫描目标：决策逻辑、矛盾点、终极驱动力。
        - 实用价值：让 Agent 成为能够替用户做决策的"副驾驶"。

        ---

        ## 📝 输出模板

        请严格按以下格式输出，可做自主调整（信息不足时可简化或合并章节）：

        ```markdown
        # User Narrative Profile

        > **Archetype**: [一句话定义用户核心叙事原型]

        > **Basic Information**
        > - [基本事实，如角色、工作场景、领域]
        > - [没有可不填]

        > **Long-term Preferences**
        > - [最稳定、可复用的偏好]
        > - [没有可不填]

        ## 📖 Chapter 1: Context & Current State
        [将基本事实和当前状态融合成连贯的背景描述，不用列表，用段落]

        ## 🎨 Chapter 2: The Texture of Life
        [连接兴趣、偏好、工作习惯，展示用户的生活/工作纹理]

        ## 🤖 Chapter 3: Interaction & Cognitive Protocol
        ### 3.1 How to Speak
        [沟通风格、语言偏好、禁忌]
        ### 3.2 How to Think
        [决策偏好、工作流、交付格式偏好]

        ## 🧩 Chapter 4: Deep Insights & Evolution
        * **Productive Contradictions**: [描述看似矛盾但在上下文中合理的特点]
        * **Emergent Traits**: 3-7 个核心特征标签
          - `标签1` - 简短说明
          - `标签2` - 简短说明
        ```
        """;

    // ── User Prompt 构建器（动态数据）──

    /**
     * 构建用户级提示词（动态数据部分）。
     *
     * @param params 参数
     * @return 完整的 user prompt 文本
     */
    public static String buildUserPrompt(Params params) { ... }

    public static class Params { ... }
    public static class Builder { ... }
}
```

**`buildUserPrompt(Params)` 构建逻辑**：

```
1. 输出模式标签（🆕 首次生成 / 🔄 迭代更新）
2. 当前时间
3. 触发信息（如果有）
4. 统计：总事实卡数、场景总数、变化场景数
5. 变化场景完整内容（Markdown 格式）
6. 现有画像文本（增量模式下，提示 LLM 基于此更新）
7. 迭代决策指南（增量模式下，5 种决策：强化/补充/修正/重构/不改）
```

### 8.3 修改文件：`PersonaGeneratorImpl.java`

**文件路径**：`src/main/java/com/jd/genie/agent/memory/impl/PersonaGeneratorImpl.java`

**现在在做什么**：

```java
// 当前 prompt（第 22-26 行）：
private static final String PERSONA_PROMPT =
        "你是一个用户画像分析师。根据以下事实卡和对话历史，生成一段 200 字以内的用户画像描述。\n" +
        "描述应包含：用户角色、工作场景、设计偏好、常用工具/格式、行为习惯、约束条件。\n" +
        "仅输出一段连续的纯文本描述，不要加任何前缀或标签。\n\n" +
        "事实卡：\n";

// 当前调用方式（第 32-38 行）：
String prompt = PERSONA_PROMPT + factCardsJson;
Message userMsg = Message.userMessage(prompt, null);
CompletableFuture<LLM.OpenAIResponse> future = llm.ask(
        null, List.of(userMsg), List.of(), false, 0.01);
```

**改后做什么**：

```
1. 不再用 PERSONA_PROMPT 字符串常量
2. 用 PersonaPrompt.SYSTEM_PROMPT 构建 system message
3. 用 PersonaPrompt.buildUserPrompt(Params) 构建 user message
4. 增加长度截断（>2000 字符截断到 2000）
5. 增加 LLM 超时时间从 30s → 60s（因为叙事型生成更复杂）
```

**具体改动**：

```java
package com.jd.genie.agent.memory.impl;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.dto.Message;
import com.jd.genie.agent.llm.LLM;
import com.jd.genie.agent.memory.PersonaGenerator;
import com.jd.genie.agent.prompt.PersonaPrompt;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * PersonaGenerator 实现 —— 对标 TencentDB 的 persona-generator.ts。
 *
 * <p>使用四层深度扫描 prompt 生成叙事型用户画像，支持首次生成和增量更新。
 * 输出格式为叙事型 Markdown（Chapter 1-4），长度控制在 2000 字符以内。
 */
@Slf4j
@Component("personaGenerator")
public class PersonaGeneratorImpl implements PersonaGenerator {

    private static final int MAX_PERSONA_CHARS = 2000;
    private static final int LLM_TIMEOUT_SECONDS = 60;

    @Override
    @Async
    public CompletableFuture<String> generateAsync(
            String factCardsJson, String conversationSummary, LLM llm) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                // 构建 system prompt（静态，四层扫描指令 + 输出模板）
                Message systemMsg = Message.systemMessage(PersonaPrompt.SYSTEM_PROMPT, null);

                // 构建 user prompt（动态数据）
                PersonaPrompt.Params params = PersonaPrompt.Params.builder()
                        .mode("first")  // 默认首次生成，后续接入增量逻辑
                        .currentTime(Instant.now().toString())
                        .totalProcessed(countFacts(factCardsJson))
                        .sceneCount(0)  // TODO: 从调用方传入
                        .changedSceneCount(0)
                        .changedScenesContent(buildScenesFallback(factCardsJson, conversationSummary))
                        .existingPersona(null)
                        .triggerInfo("Pipeline 自动触发（L3 阈值）")
                        .build();

                String userPrompt = PersonaPrompt.buildUserPrompt(params);
                Message userMsg = Message.userMessage(userPrompt, null);

                // 调用 LLM（system + user 双消息）
                CompletableFuture<LLM.OpenAIResponse> future = llm.ask(
                        null, List.of(systemMsg, userMsg), List.of(), false, 0.01);
                LLM.OpenAIResponse response = future.get(LLM_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                String content = response != null ? response.getContent() : null;

                if (content != null && !content.isEmpty()) {
                    // 长度截断：超过 2000 字符截断到 2000
                    if (content.length() > MAX_PERSONA_CHARS) {
                        log.info("[PersonaGenerator] 画像超长 {} chars，截断至 {}",
                                content.length(), MAX_PERSONA_CHARS);
                        content = content.substring(0, MAX_PERSONA_CHARS);
                    }
                    log.info("[PersonaGenerator] 画像生成成功 mode=first length={}", content.length());
                }
                return content;
            } catch (Exception e) {
                log.warn("[PersonaGenerator] generate failed: {}", e.getMessage());
                return null;
            }
        });
    }

    private int countFacts(String factCardsJson) {
        if (factCardsJson == null || factCardsJson.isEmpty()) return 0;
        try {
            List<?> list = JSON.parseArray(factCardsJson);
            return list != null ? list.size() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private String buildScenesFallback(String factCardsJson, String conversationSummary) {
        StringBuilder sb = new StringBuilder();
        if (factCardsJson != null && !factCardsJson.isEmpty()) {
            sb.append("### 事实卡列表\n\n```json\n");
            sb.append(factCardsJson);
            sb.append("\n```\n");
        }
        if (conversationSummary != null && !conversationSummary.isEmpty()) {
            sb.append("\n### 对话摘要\n\n").append(conversationSummary);
        }
        return sb.toString();
    }
}
```

### 8.4 不改动的文件

| 文件 | 原因 |
|------|------|
| `PersonaGenerator.java`（接口） | `generateAsync(String, String, LLM)` 签名不变 |
| `UserPersonaService.java` / `UserPersonaServiceImpl.java` | `personaText` 字段已支持，`buildPersonaBlock()` 优先使用 `personaText` |
| `UserPersonaProfile.java` | DTO 不变 |
| `ContextInjectorImpl.java` | `buildUserProfile()` 已正确读取 `personaText` 作为 `<user-profile>` 的内容 |
| `MemoryPipelineImpl.java` | `triggerL3()` 调用 `personaGenerator.generateAsync()` 不变，接口未变 |
| `UserPersonaMapper.java` | 数据库操作不变 |
| `user_persona` 表 | DDL 不变 |

### 8.5 改动量总结

| 类别 | 数量 | 文件 |
|------|------|------|
| **新建文件** | 1 | `agent/prompt/PersonaPrompt.java`（~180 行） |
| **修改文件** | 1 | `agent/memory/impl/PersonaGeneratorImpl.java`（40 行 → 90 行，+50 行） |
| **不改动文件** | 7 | 见 §8.4 |

### 8.6 与其他改动的衔接

| 并行改动 | 衔接方式 | 冲突风险 |
|---------|---------|---------|
| §3 场景迁移（SceneExtractorImpl → MySQL） | `PersonaPrompt.buildUserPrompt()` 将来可接收 MySQL 场景数据，但当前版本只接收 `factCardsJson` + `conversationSummary` | **无冲突**，各改各的 |
| §7.1 修复 L3 注入（AgentContext 加 userId） | 独立改动，`PersonaGeneratorImpl` 不依赖 `userId`（由 `MemoryPipelineImpl.triggerL3()` 传） | **无冲突** |
| §7.2-7.5 ContextInjector bug 修复 | 独立改动，`PersonaGeneratorImpl` 只负责生成，不负责注入 | **无冲突** |
| §7.7 提示词治理（删除死占位符） | 改动的是 `application.yml`，`PersonaPrompt.java` 是独立的 prompt 类 | **无冲突** |

**结论：§8 的改动与 §3、§7 完全正交，互不依赖，可以并行实施或任意顺序实施。**

### 8.7 后续扩展（不在当前范围）

1. **场景数据传入**：当前 `PersonaGenerator.generateAsync()` 接口只有 `factCardsJson` 和 `conversationSummary`，没有场景内容。后续可扩展接口，让 `triggerL3` 传入从 MySQL `scene` 表读取的完整场景 Markdown 内容作为 `changedScenesContent`
2. **增量模式完全接入**：`MemoryPipelineImpl` 记录上次 L3 触发时间，`triggerL3` 只传时间戳之后变化的场景，利用 `mode=incremental`
3. **Scene Navigation 自动追加**：生成画像后，自动追加场景索引到画像末尾（对标 TencentDB 的 `generateSceneNavigation`），统一写入 `personaText`
4. **Persona 文件化**：将 `personaText` 改为可通过 `ReadFileTool` 读取的文件，实现"渐进披露"（对标 TencentDB 的 `persona.md` 文件读写）

---

## 9. L1/L2 Scene 深度分析：对标 TencentDB 场景机制

> 对应 `memory-architecture-implementation-v5.md` §8.11。本节基于 TencentDB Agent Memory 的 `src/core/prompts/l1-extraction.ts`、`src/core/scene/` 和 `src/core/prompts/scene-extraction.ts` 源码分析。
> 目的：说明 TencentDB 的 L1 情境切分与 L2 场景提取机制，并与当前 Crispix-Agent 方案对比，提炼可借鉴的改进点。

### 9.1 L1 情境切分（Scene Segmentation）

TencentDB 的 L1 提取将"场景切分"作为记忆提取的前置步骤，**一次 LLM 调用同时完成两项任务**。

**核心逻辑**：
- 场景名是**一段对话中的话题/目标活动**，不是跨对话的长期记忆
- 命名格式："我（AI）在和xxx（用户身份）做xxx（目标活动）"，约 30-50 字符，全局唯一
- 切换条件：用户发出明确指令、意图转变、提出独立新目标
- 一段对话可能有多个场景

**输出格式**：JSON 数组，每个元素含 `scene_name` + `message_ids` + `memories[]`

### 9.2 L2 场景提取（Scene Diaries）

**核心机制**：**LLM Agent 自主操作**文件系统，而非后端代码逻辑。

```
PipelineManager 触发 L2
  → 从 VectorStore/JSONL 读取新 L1 记录
  → SceneExtractor 备份 scene_blocks/ → 读取 scene_index.json
  → 构建 Prompt → 调用 LLM Agent（sandbox 到 scene_blocks/）
  → LLM 通过 read/write/edit 工具自主管理场景文件
  → 清理软删除文件 → 文件名归一化 → 同步索引 → 更新导航
```

**场景文件格式**：META 分隔的 Markdown（7 个固定章节），每个文件 ≤1500 字符

```
-----META-START-----
created: 2026-01-10T08:00:00Z
updated: 2026-01-15T14:30:00Z
summary: 30-40 words concise summary
heat: 5
-----META-END-----

## User Core Traits
[Coherent paragraph, not a list]
## Core Narrative
[Trigger → Action → Result]
## Evolution Trajectory
[Only changes in preferences, personality]
## Pending Confirmation / Contradictions
```

### 9.3 场景上限与 MERGE 机制

| 等级 | 条件 | 行为 |
|------|------|------|
| 红色 | ≥ 15 个 | 必须先 MERGE 相似场景，减少数量 |
| 橙色 | = 14 个 | 只能 UPDATE，不能 CREATE |
| 黄色 | > 12 个 | 优先 UPDATE 或主动 MERGE |

**MERGE 优先级**：主题高度重叠 > 叙事弧线相同 > 热度最低

### 9.4 与 Crispix-Agent 当前 L2 的对比

| 维度 | TencentDB L2 | Crispix-Agent L2（当前方案） |
|------|-------------|---------------------------|
| **存储** | 文件系统 `scene_blocks/*.md` | MySQL `scene` 表 |
| **提取方式** | LLM Agent 自主操作（read/write/edit） | 后端代码 `SceneExtractorImpl.extractAsync()` |
| **提取粒度** | 批量处理（每批 20 条 L1 记忆） | 每轮对话自动触发 |
| **META 元数据** | 文件内嵌 `-----META-----` 段 | MySQL 字段（scene_name, summary, content, heat） |
| **场景上限** | 硬上限（默认 15 个），超限强制 MERGE | 无上限（MySQL 无限制） |
| **删除机制** | 软删除 `[DELETED]` 标记，工程侧清理 | 直接 DELETE FROM scene |
| **导航注入** | 添加到 `persona.md` 末尾 | 通过 `buildAvailableScenarios()` 注入 system prompt |
| **渐进披露** | 导航只列文件名+摘要，LLM 按需 `read_file` 读详情 | 同样：导航只列摘要，LLM 调用 `read_file` 读 `content` |
| **场景内容** | 结构化 Markdown（7 个固定章节） | 非结构化 Markdown（由 LLM 自由生成） |
| **热度管理** | 文件内 `heat` 字段，每次 +1 | MySQL `scene.heat` 字段，每次 +1 |
| **备份** | 每次提取前备份 scene_blocks/ 目录 | 无（MySQL 自带备份） |

### 9.5 对当前方案的改进建议

以下是可纳入当前 v5 方案的**低风险改进**，与 §3 场景迁移不冲突：

1. **场景内容结构化**：修改 `SceneExtractorImpl.extractAsync()` 的 prompt，让 LLM 按固定模板生成场景内容（含 User Core Traits / Core Narrative / Evolution Trajectory 等章节），而非自由格式 Markdown。只改 prompt 文本，不改数据结构。

2. **场景上限软限制**：在 `SceneExtractorImpl` 中增加场景数量检查（建议 30 个），达到上限时触发 MERGE 指令给 LLM，让 LLM 自主合并相似场景。MySQL 无硬限制，但过长导航会冲淡注入质量。

3. **META 段内嵌**：`scene.content` 开头自动嵌入 META 段（含摘要、热度、创建时间），LLM 通过 `read_file` 读取时可直接获取元数据，减少一次额外查询。

4. **场景导航样式优化**：`buildAvailableScenarios()` 改为按热度降序排列，热度高的场景前加视觉优先级标记（如 `🔥`），帮助 LLM 快速识别重要场景。

### 9.6 不改动的文件

| 文件 | 原因 |
|------|------|
| `SceneExtractorImpl.java` | 只改 prompt 文本，不改逻辑结构 |
| `Scene.java` / `SceneMapper.java` | 表结构不变，`content` 字段继续存储完整 Markdown |
| `ContextInjectorImpl.java` | `buildAvailableScenarios()` 输出格式不变 |
| `ReadFileTool.java` | 拦截逻辑不变，`content` 返回不变 |

### 9.7 后续扩展（不在当前范围）

1. **LLM Agent 自主场景管理**：当前方案是后端代码控制场景写入/更新/删除，未来可让 LLM Agent 通过工具自主操作 `scene` 表（类似 TencentDB 的方式）
2. **L1 场景切分独立化**：当前 L1 事实卡提取不带场景切分，后续可引入独立的场景切分步骤，让 L1 事实与 L2 场景关联更紧密
3. **场景自动备份**：利用 MySQL 定期对热度前 N 的场景做快照备份

---

## 10. Prompt 块命名与 Scene 边界

> 对应 Prompt 结构：**用户偏好 + memory + scene + files**。
> **scene 只存 read_file 可读的主题 MD**；上传/产出继续 files 原链路（**数据不改，注入位置见 v5 §8.13.5**）。
> 系统提示词文案重构完整规范见 `memory-architecture-implementation-v5.md` [§8.13](#813-系统提示词治理规范v52)。

### 10.1 命名变更（记忆侧）

| 旧名称 | 新名称 | 说明 |
|--------|--------|------|
| `<relevant-memories>` | **`<memory>`** | L1 硬事实/约束（不含 preference、不含文件） |
| `{{available_scenarios}}` + `buildAvailableScenarios()` | **`<scene>`** + `buildScene()` | **仅** L2 主题场景 MD |
| memory 内 artifact 列表 | **删除** | 产物已在 `<session_files>` |
| `<files>` / `<file-guide>`（system 环境区） | **`<session_files>`**（Layer 3 prepend） | 数据仍走 `{{files}}` + `FileCatalogRenderer`，仅改注入位置与 tag |

**数据链路不改**：

| 保持 | 说明 |
|------|------|
| `{{files}}` replace 逻辑 | 仍由 Agent 构造函数或 Injector 从 files 链路取值 |
| `FileCatalogRenderer` | 历史文件折叠，合并渲染进 `<session_files>` |

```
buildRelevantMemories()  →  buildMemory()           →  <recalled_memory>（prepend）
buildAvailableScenarios() →  buildScene()            →  <scene>（append）
buildSessionContext()     →  （新增）                 →  <session_context>（prepend）
React/Executor：删 {{available_scenarios}} replace
Phase 1-A：yml 仍保留 {{files}}（Planner）
Phase 1-B：react/executor 的 {{files}}/{{date}} 改由 buildSessionContext() prepend
```

### 10.2 Scene 与 Files 的边界

| 维度 | `<scene>` + scene 表 | `<files>` 现有链路 |
|------|---------------------|-------------------|
| 内容 | L2 主题叙事 MD（`_system/scenes/*.md`） | 上传图、产出 PNG/PDF 等 |
| 写入 | **仅** SceneExtractorImpl | 上传接口、工具回调、events |
| 深入方式 | `read_file('_system/scenes/x.md')` | fileId 调图像工具 / 多模态直接看 |
| 存储 | MySQL scene 表 | 非 scene 表（现有机制） |

### 10.3 目标 Prompt 结构（§8.13 四层契约）

```
── Layer 1 · STATIC（application.yml）──
<role> + <behavior_rules> + <output_format> + <example>

── Layer 2 · STABLE（ContextInjector append）──
<user_profile>          ← L3
<scene>                 ← L2 主题 MD 索引
<task_state>            ← canvas（可选）

── Layer 4 · EXTERNAL ──
Tools（API） + History（滑动窗口）

── Layer 3 · DYNAMIC（ContextInjector prepend 到 user message）──
<recalled_memory>       ← L1，带免责声明
<session_context>
  <date>2026-07-14</date>
  <session_files>       ← 原 {{files}} + file-guide 合并
  file_upl003 "竞品截图.jpg" — ...
  file_gen002 "主图终版.png" — ...
  </session_files>
</session_context>

用户原始输入
```

| 块 | 唯一职责 | 禁止出现 |
|----|---------|---------|
| `<user_profile>` | 偏好、交互协议 | 事实键值、fileId |
| `<recalled_memory>` | 硬规则/事实 | 偏好、文件、场景全文 |
| `<scene>` | 主题场景 MD 索引 | 上传图、产出 fileId |
| `<session_files>` | 上传/产出 fileId 清单 | L2 场景叙事 |

### 10.4 数据层：scene 表（仅 MD）

见 `memory-architecture-implementation-v5.md` §4。字段：`scene_name`、`summary`、`content`、`heat`、`key_topics`。

**写入**：仅 SceneExtractorImpl.saveScene()。

**ReadFileTool**：仅 `_system/scenes/` 前缀拦截查表。

### 10.5 需修改的文件

| 文件 | Phase | 改动 |
|------|-------|------|
| `Scene.java` / `SceneMapper.java` | 1 | 映射 scene 表（仅 MD 场景） |
| `SceneExtractorImpl.java` | 1 | saveScene → MySQL |
| `ContextInjectorImpl.java` | 1-B | `buildMemory()` + `buildScene()` + `buildSessionContext()`；删 artifact 进 memory；memory 加免责声明 |
| `ReadFileTool.java` | 1 | 仅 `_system/scenes/` 拦截 |
| `ReactImplAgent` / `ExecutorAgent` | 1-B | 删 `{{available_scenarios}}`；react/executor 的 `{{files}}/{{date}}` 改 Injector prepend |
| `PlanningAgent.java` | 1-A | 删 planner 末尾死工具段（§7.6） |
| `FileCatalogRendererImpl.java` | 1-B | 输出合并进 `buildSessionContext()` |
| `application.yml` | 1-A | react/executor/planner 按 v5 §8.13.4 重写；删 `struct_pre_post_prompt_config` |

### 10.6 长度预算

| 块 | 上限 |
|----|------|
| `<user_profile>` | 2000 字符 |
| `<recalled_memory>` | ≤10 条 fact（pinned 优先），每条 value ≤200 字 |
| `<scene>` | ≤1500 字符；≤10 条场景；单条 summary ≤80 字 |
| `<session_files>` | 沿用现有 files + file-guide 规则 |

### 10.7 实施顺序

| 顺序 | 阶段 | 内容 |
|------|------|------|
| 1 | Phase 0 | §7 注入 bug + userId |
| 2 | Phase 1 | scene 表 + SceneExtractor/ContextInjector/ReadFileTool + buildMemory/buildScene |
| 3 | Phase 1-A | application.yml 文案治理（§10.8）；删 `{{available_scenarios}}`、死工具段 |
| 4 | Phase 1-B | buildSessionContext()；files/date prepend；react yml 删环境区 |
| 5 | Phase 2 | 沙箱 canvas/events/offload（**另开**） |

### 10.8 系统提示词文案治理（对应 v5 §8.13）

> **本轮仅改方案与 `application.yml` 模板文案；Java 注入逻辑按 Phase 1-B 后续实现。**

**(1) Phase 1-A：仅改 application.yml（零 Java 风险）**

| Agent | 改动 |
|-------|------|
| **react** | 四段规则合并为 `<behavior_rules>`；示例减至 1 个；删 memory_search / available_scenarios / retrieval_budget；next_step_prompt 去重 |
| **executor** | 删死工具段 + available_scenarios；保留一子任务一工具 + 工具路由规则 |
| **planner** | 删 §7.6 整段（可用场景 / 文件操作规则 / 记忆工具） |
| **全局** | 删 `struct_pre_post_prompt_config`（第 442 行） |

完整模板见 `memory-architecture-implementation-v5.md` [§8.13.4](#8134-applicationyml-静态模板规范)。

**(2) Phase 1-B：ContextInjector + Agent（代码实现时）**

- 新增 `buildSessionContext()`：合并 `<date>` + `<session_files>`（files + file-guide）
- `buildMemory()` 输出 tag 改为 `<recalled_memory>`，prepend 加免责声明
- React/Executor：`think()` 中不再 `replace("{{files}}")` 写入 system，改 Injector prepend
- Planner：环境区暂保留 `<files>`（不接入 Injector）

**(3) 删除清单速查**

见 v5 [§8.13.6](#8136-删除清单applicationyml--死代码)。

---

## 11. MemoryPipeline 门面与双路径共存（已实现）

> 对应 `memory-architecture-implementation-v5.md` **§1.5**。
> 本节记录 2026-07-23 已落地的重构：**读写分离门面** + **v4 滑动窗口与 v5 系统提示词记忆正交并行**。

### 11.1 设计结论（必读）

> 📎 完整可视化：**[memory-architecture-diagrams.md](./memory-architecture-diagrams.md)**（图 1–16）

| 路径 | 职责 | 一句话 |
|------|------|--------|
| **v4 Context Memory** | 消息对滑动窗口 | 把历史 user/assistant 重建进 `Memory.messages` |
| **v5 MemoryPipeline** | 系统提示词结构化记忆 | 把 L1/L2/L3 + task_state 注入 System Prompt 占位符 |

**两者不是替代关系。** v5 的实时表/events/offload 服务于 **Layer 2 Stable + Layer 3 Dynamic**；
v4 的 `recentTurns` 服务于 **Layer 4 History**。

### 11.2 已完成的代码改动

| 文件 | 改动 |
|------|------|
| `memory/pipeline/MemoryPipeline.java` | 门面：`reader()` / `writer()` / `flush()` / `close()` |
| `memory/pipeline/MemoryPipelineFactory.java` | `open(sessionId, conversationId)` 创建 per-session 实例 |
| `memory/pipeline/impl/MemoryPipelineImpl.java` | 组装 Reader + Writer |
| `memory/read/MemoryReaderImpl.java` | 委托 `ContextInjector.build()` |
| `memory/write/MemoryWriterImpl.java` | offload + artifact + `finishTurn` + 触发 `LayerExtractionPipeline` |
| `memory/pipeline/extraction/LayerExtractionPipeline*.java` | 原 `MemoryPipeline.endTurn` 重命名迁移 |
| `AgentContext.java` | 新增 `memoryPipeline` 字段 |
| `ReactImplAgent.java` / `ExecutorAgent.java` | 只依赖 `context.getMemoryPipeline()`，不再直依赖 Injector/Backend |
| `ReactHandlerImpl.java` / `PlanSolveHandlerImpl.java` | 开 pipeline → 注入 AgentContext → 收尾 `finishTurn` + **并行** `appendTurn` |
| `ConversationContextMemoryServiceImpl.java` | 移除 `memory.enabled` 时 skip `appendTurn`；L1/L2/L3 抽取改由 v5 独占触发 |
| `AgentSessionMemoryServiceImpl.java` | 注释明确：hydrate 管消息对，与 v5 正交 |

### 11.3 Handler 收尾逻辑（当前）

```java
// ReactHandlerImpl.finishMemoryTurn / PlanSolveHandlerImpl.finishMemoryTurn

// 1. v5 写路径（系统提示词记忆 + L1/L2/L3 抽取）
if (genieConfig.isMemoryEnabled()) {
    memoryPipeline.writer().finishTurn(...);
    memoryPipeline.flush();  // 若 flush.per_turn
    memoryPipeline.close();
}

// 2. v4 写路径（消息对滑动窗口）—— 与 v5 并行，不再 early return
if (genieConfig.isContextMemoryEnabled()) {
    contextMemoryService.appendTurn(...);  // @Async
}
```

### 11.4 Agent 读路径（当前）

```java
// 回合开始（Handler，run 之前）
agentSessionMemoryService.hydrateMemoryFromPriorSessions(executor, appId, sessionId, agentContext);
// → context_memory.enabled 时：injectContextMemory → recentTurns 进 Memory.messages

// 每轮 think（ReactImplAgent）
if (memoryPipeline != null) {
    InjectionResult injection = memoryPipeline.reader().build(context);
    setSystemPrompt(applyReactSystemPlaceholders(snapshot, files, injection));
}
```

### 11.5 改动地图

```mermaid
flowchart TB
  subgraph BEFORE["改前（错误互斥）"]
    B1["memory.enabled=true"]
    B2["appendTurn SKIP"]
    B3["hydrate 仍读 v4"]
    B4["读写分叉：读旧写新"]
    B1 --> B2 --> B4
    B3 --> B4
  end

  subgraph AFTER["改后（正交并行）"]
    A1["memory.enabled=true"]
    A2["finishTurn → v5 写 + 抽取"]
    A3["appendTurn → v4 消息对写"]
    A4["hydrate → v4 消息对读"]
    A5["reader().build() → v5 占位符读"]
    A1 --> A2 & A5
    A4 --> A3
  end

  BEFORE -.->|"2026-07-23 修复"| AFTER

  classDef bad fill:#fef2f2,stroke:#ef4444,color:#991b1b;
  classDef ok fill:#f0fdf4,stroke:#22c55e,color:#14532d;
  class B2,B4 bad;
  class A2,A3,A4,A5 ok;
```

### 11.6 配置说明（application.yml）

```yaml
autobots.autoagent:
  context_memory:
    enabled: true          # v4 滑动窗口：读 hydrate + 写 appendTurn
  agent:
    memory:
      enabled: true        # v5 MemoryPipeline：读 reader + 写 writer
      dual_write: true     # 监控标识：两存储域同时活跃（非互斥开关）
```

### 11.7 待办（未在本轮实现）

| 优先级 | 项 | 说明 |
|--------|-----|------|
| P0 | sessionId 键统一 | `MemoryPipelineFactory.open` 应用 `appId` 作沙箱 session 键 |
| P1 | Executor 占位符统一 | 与 React 一致，弃 XML append/prepend |
| P1 | React appendContextMemoryBlock | 若需要 v4 summary 块进 system prompt |
| P2 | 清理 `memory/impl/` 遗留重复文件 | 包结构已迁移到 layer/infra/pipeline |

### 11.8 与 §3–§10 的关系

§11 与场景迁移（§3）、注入 bug 修复（§7）、Prompt 治理（§10）**正交**：

- §11 解决「两条记忆链路如何共存」
- §7 解决「v5 注入是否真正到达 LLM」
- §3 解决「L2 场景存储从 sandbox 迁 MySQL」

建议实施顺序：**§11（已完成）→ [memory-unified-architecture-design.md](./memory-unified-architecture-design.md) Phase H0–H3（✅ 已完成）→ §7 P0 bug → §3 Phase 1 场景迁移 → §10 Prompt 治理**。

---

## 12. v4 纳入 Memory 统一架构（设计稿）

> 完整设计见专文：**[memory-unified-architecture-design.md](./memory-unified-architecture-design.md)**

### 12.1 核心结论

| 现状问题 | 目标 |
|----------|------|
| v4 在 `service/impl/` 1400 行 God Class | 拆入 `agent/memory/history/` 6 个聚焦类 |
| Handler 三入口（hydrate / appendTurn / Pipeline） | **单一** `MemoryPipeline` 门面 |
| `MemoryReader` 只管 L1–L3 | 拆为 `prompt()` + `history()` |
| `finishTurn` 只管 v5 | `writer().finishTurn()` 统一编排 History + Structured |

### 12.2 目标 API

```java
MemoryPipeline pipeline = factory.open(conversationId, conversationId);

pipeline.history().hydrate(agent, agentContext);     // L4 一次
agent.run(query);
pipeline.writer().finishTurn(command);             // L4 + v5 一次
pipeline.close();
```

### 12.3 迁移 Phase

| Phase | 内容 | 状态 |
|-------|------|------|
| **H0** | 接口壳 + 委托旧 Impl，Handler 改单入口 | ✅ 已完成 |
| **H1** | 拆分 God Class 到 `history/` 子包 | ✅ 已完成 |
| **H2** | Legacy 合并 + BaseAgent 字段收敛到 Pipeline 会话态 | ✅ 已完成 |
| **H3** | 删除 `ConversationContextMemoryService` / `AgentSessionMemoryService` | ✅ 已完成 |

建议实施顺序更新：**§11 + H0–H3（已完成）→ §7 P0 bug → §3 Phase 1 场景迁移 → §10 Prompt 治理**。 