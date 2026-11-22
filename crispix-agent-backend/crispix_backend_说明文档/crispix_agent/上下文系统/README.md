# Crispix Memory System

> **Agents remember. Crispix compounds.**
>
> Crispix Agent 的团队级记忆中心 —— 对齐腾讯云 [TencentDB-Agent-Memory](https://github.com/Tencent/TencentDB-Agent-Memory)
> 记忆架构的完整落地：对话分层蒸馏、任务画布、三级上下文压缩、混合检索、按需注入。

---

## 📦 快速开始

```bash
# 1. 打开记忆系统（application.yml）
autobots.autoagent.agent.memory:
  enabled: true
  tencent_aligned: true        # 对齐腾讯链路全量切换（P5 起）
  core:
    enabled: true              # 长期记忆（SQLite + persona.md）
  offload:
    l3_enabled: true           # 三级上下文压缩
  vector:
    provider: vikingdb         # 向量检索：vikingdb（线上）/ sqlite（本地 FTS）
    # embedding:
    #   dimension: 1024        # 豆包 embedding 维度

# 2. 编译运行
./build.sh && ./start.sh
```

5 分钟跑起来，之后它就开始"记住"你。

---

## 💡 它解决什么问题

> *"今天又得重新交代一遍我的品牌色、尺寸规范、还有上次那个做到一半的 618 主图。"*

这是所有长会话 AI 的痛点：**每次新会话都是一次失忆**。

Crispix Memory 把对话变成可复用的记忆资产：

```
每一次对话 → L0 原文 → L1 事实 → L2 场景 → L3 画像（蒸馏沉淀）
           → 任务画布 + Checkpoint（进度保存）
           → 混合索引（关键词 + 语义，随时召回）
```

---

## 🧠 核心特性

### 1. L0→L3 蒸馏金字塔 —— 记忆不是流水账，是分层沉淀

| 层 | 内容 | 存储 | 生命周期 |
|---|---|---|---|
| **L0** | 对话原文 / 工具结果原文 | `offload-{sessionId}.jsonl` + `refs/*.md` | 短期（可下钻） |
| **L1** | 核心事实（persona / episodic / instruction） | SQLite `l1_records` + FTS5 | 长期（LLM 四分类去重） |
| **L2** | 主题场景 + 任务画布 | `scene_blocks/` + `mmds/*.mmd` | 长期（跨会话共享） |
| **L3** | 用户画像（persona.md） | 文件 + 自动更新 | 长期（随对话演化） |

每层都经过 LLM 提炼，**新事实与旧记忆比对后执行 store / update / merge / skip 四分类**——记忆库保持精炼、无冗余、与时俱进。

### 2. 🗺️ 任务画布 + Checkpoint —— 中断不是重来，是续跑

长任务有"进度条"：MMD 画布可视化任务节点（done/doing/todo），每轮迭代存档到 `message_plan` 表。

> *"继续上次那个 618 主图。"* → L1.5 判定延续 → 恢复 Plan → **从第 3 步接着做，不重做前两步**。

配合 L1.5 任务边界门神：自动区分**闲聊 / 新任务 / 延续旧任务**，任务切了画布就切，上下文不串。

### 3. ⚡ offload-L3 三级上下文压缩 —— 压缩不是遗忘，是换形态

| 级别 | 触发 | 动作 |
|---|---|---|
| **mild** | token ≥50% | L1 摘要替换 tool_result 正文（消息还在，token 大降） |
| **aggressive** | ≥85% | 头删 + 历史画布补偿 |
| **emergency** | ≥95% | 头删 → 尾删 → 单条截断 |

压缩后原文仍在 `refs/`，**需要时可下钻**——省 token 不丢细节。

### 4. 🔍 混合检索 —— 记住的不只是字面，还有语义

- **关键词路**：SQLite FTS5 trigram（中文友好，BM25 排序）
- **语义路**：VikingDB 稠密向量（豆包 embedding）+ 稀疏 BM25 向量混合检索
- **5s 超时保护**：召回失败跳过注入，绝不阻塞用户

> 你上次说"喜欢橙色主题"，这次问"暖色调方案"——语义路能命中。

### 5. 🧩 五段注入编排 —— 记忆不是全局塞给你，是按需武装

每次请求注入五段：`<user_persona>`（画像）/ `<scene>`（场景索引）/ `<task_state>`（当前画布）/ `<recalled_memory>`（语义召回）/ `<session_context>`（会话上下文）——**稳定层挂 system，动态层贴用户消息**，各司其职。

### 6. 🔒 存储级隔离 + 记忆域零 MySQL

- memory-core 按 **userId** 隔离（每用户独立 `memory.db` + `persona.md`），offload 按 sessionId
- P5 起**注入零读 MySQL**，P6 起记忆域零 MySQL——记忆只存在于文件 + SQLite + 向量库
- 产品层 MySQL 仅保留：消息历史 / 任务计划 / 产出物注册表

---

## ⚖️ 对比：不是又一个"聊天记录仓库"

| 维度 | 旧滑动窗口 | 标准 RAG | **Crispix Memory** |
|---|---|---|---|
| 会话内 | 滑窗压缩（丢内容） | 无治理 | **L3 三级压缩（换形态保语义）** |
| 跨会话 | 原文回放 | 文档切块检索 | **L0-L3 蒸馏 + 语义召回** |
| 任务进度 | ❌ 无 | ❌ 无 | **MMD 画布 + Checkpoint 断点续跑** |
| 记忆质量 | 原始 | 原始文档 | **LLM 四分类去重（store/update/merge/skip）** |
| 检索 | LIKE 关键词 | 向量-only | **关键词 + 语义混合** |
| 隔离 | 单库共享 | 按库 | **per-user 独立库** |

**记忆是资产，不是存档。** 旧系统"记得你说了什么"，Crispix "记得你是什么样的人、任务做到哪了"。

---

## 🔬 技术实现深潜

### 分层记忆 L0–L3（对齐腾讯）

```
对话回合
  └─ L0: agent_end 双写（JSONL + SQLite）          ← 原始留痕
      └─ L1: 情境切分 + 三类记忆提取 + LLM 去重      ← 事实提炼
          ├─ L2: 场景块（scene_blocks/）            ← 主题沉淀
          └─ L3: 画像（persona.md，随会话演化）       ← 用户建模
```

### L1.5 任务边界门神

每轮判定五字段：`taskCompleted / isLongTask / isContinuation / continuationMmdFile / newTaskLabel`——长任务建画布、闲聊不建、延续任务激活历史画布。**PlanSolve checkpoint 恢复也由它把关**（isContinuation=true 才恢复，false 清理废弃计划）。

### 存储引擎（可插拔）

```
MemoryRecordStore（L0/L1 读写）
  ├─ SqliteMemoryRecordStore（本地）
  └─ FileMemoryRecordStore（文件）

MemoryVectorStore（检索）
  ├─ SqliteMemoryStore（本地 FTS 路）
  └─ VikingDbMemoryStore（线上稠密+稀疏混合）
```

### 关键设计决策

- **注入零读 MySQL**（P5）：persona/scene/recall/session_context 全部来自文件 + SQLite + 向量库
- **L4 滑窗退役**（P6）：NoOp 双实现预埋，feature-flag 切换，不留死代码
- **串库防御**（P5 修复）：`Map<workspaceId, Connection>` 连接池 + WAL + busy_timeout
- **内务 LLM 集中**：`llm/` 包统一 executor + prompt，5s 超时保护

---

## 📁 文档导航

| 文档 | 层级 | 内容 |
|---|---|---|
| [v7-refined（架构计划）](memory-architecture-implementation-v7-refined.md) | 架构级 | 终态架构、分阶段演进（P0-P7）、门禁 |
| [Cookbook（实现手册）](Crispix-Memory-Implementation-Cookbook.md) | 实现级 | 每模块 Prompt 全文 + 算法 + Java 适配 |
| [TencentDB 深度解析](tencentdb-agent-memory-深度解析.md) | 对标级 | 腾讯源码逐层解析（3775 行） |
| [PlanSolve Checkpoint Resume](PlanSolve-Checkpoint-Resume-实现方案.md) | 实现级 | 任务中断恢复精确实现 |
| [P7 混合检索（v7-refined §10）](memory-architecture-implementation-v7-refined.md) | 架构级 | FTS5 + 向量 + RRF 检索链路 |

---

## 📝 Notes（诚实说明）

- **无记忆衰减**：旧偏好不会自动降权（mem0 有时序衰减）——用户主动改偏好靠 L1 四分类 update 覆盖
- **无知识图谱**：实体-关系推理（Mem0-g 式）不在当前范围，V1 用稠密+稀疏向量近似
- **无用户侧记忆 API**：记忆的查看/删除接口未开放（隐私合规上的下一优先项）
- **检索融合取舍**：VikingDB 一体式稠密+稀疏混合（单路），未做 FTS5+向量双路 RRF 交叉验证（refine §10 的 P7.5 扩展项）
- **本地向量退化**：`provider=sqlite` 时向量路走 FTS/LIKE，是降级兜底，非完整向量

---

## 🤝 贡献

- 🐞 报 Bug / 💡 提需求：直接开 Issue
- 🛠️ 改代码：请先读 Cookbook（实现级基准），保持 L0-L3 语义一致
- 📐 新类归位：见 v7-refined §9.1 十包结构，单实现→具体类，多实现→接口+Standard/NoOp

---

**Let the path the team has walked become the next Agent's starting line.**

MIT © Crispix-Agent Team
