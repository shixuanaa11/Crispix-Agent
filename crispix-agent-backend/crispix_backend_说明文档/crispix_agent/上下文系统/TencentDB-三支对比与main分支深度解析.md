# TencentDB Agent Memory · 三支对比与 main 分支深度解析

> **结论先行**：`D:/code/TencentDB-Agent-Memory/` 本地的就是 **main 分支**。我们已写的 3775 行深度解析文档，以及 v7-refined / Cookbook / PlanSolve 方案，全部基于 main 分支——不需要推翻重来。
>
> 本文回答：main 分支到底实现了什么、和 feat/server / feat/server_team 的差异、main 分支自身的覆盖面。

| 字段 | 值 |
|---|---|
| 仓库 | github.com/TencentCloud/tencentdb-agent-memory |
| 默认分支 | **feat/server_team**（GitHub 上设的默认） |
| main 分支 | 单用户 OpenClaw 插件 — **这是我们深度解析的来源** |
| feat/server | main + SDK(Python/TS) + openclaw-plugin 独立目录 |
| feat/server_team | feat/server + 团队协作层（Metadata / Skill / Quota / 多租户） |

---

## 1. main 分支完整目录结构

```
TencentDB-Agent-Memory/ (main)
│
├── index.ts (36KB)                  ← OpenClaw 插件主入口：注册 10 个 hook
├── openclaw.plugin.json (14KB)      ← 插件元数据 + 默认配置
├── package.json                      ← npm 包定义
│
├── src/
│   ├── config.ts (28KB)            ← 全局配置解析 (MemoryTdaiConfig)
│   │
│   ├── core/                        ← Memory Core 子系统（host-neutral）
│   │   ├── tdai-core.ts (28KB)     ← 门面：initialize / recall / capture / search
│   │   ├── types.ts                 ← 核心类型定义
│   │   ├── index.ts
│   │   │
│   │   ├── conversation/
│   │   │   └── l0-recorder.ts      ← L0 原始对话记录器（双重去重 + 原子捕获）
│   │   │
│   │   ├── hooks/
│   │   │   ├── auto-recall.ts (40KB) ← 自动记忆召回（FTS5 + 向量 + RRF + 5s 超时）
│   │   │   └── auto-capture.ts      ← 自动对话捕获（agent_end 编排）
│   │   │
│   │   ├── record/
│   │   │   ├── l1-extractor.ts      ← L1 记忆提取（情境切分 + 三类记忆 + LLM）
│   │   │   ├── l1-writer.ts         ← L1 记忆写入（JSONL + VectorStore 双写）
│   │   │   ├── l1-reader.ts         ← L1 记忆读取（SQLite 首选 / JSONL fallback）
│   │   │   └── l1-dedup.ts (14KB)  ← 批量去重：向量召回 + LLM 判断 store/update/merge/skip
│   │   │
│   │   ├── scene/
│   │   │   ├── scene-extractor.ts   ← L2 场景提取（沙箱化 LLM agent + 15 场景上限）
│   │   │   ├── scene-format.ts
│   │   │   ├── scene-index.ts
│   │   │   ├── scene-navigation.ts
│   │   │   └── filename-normalizer.ts
│   │   │
│   │   ├── persona/
│   │   │   ├── persona-generator.ts ← L3 画像生成（四层深度扫描 + CleanContext）
│   │   │   └── persona-trigger.ts   ← 五级触发判断
│   │   │
│   │   ├── profile/
│   │   │   └── profile-sync.ts      ← 本地 Profile ↔ 远程同步
│   │   │
│   │   ├── prompts/
│   │   │   ├── l1-extraction.ts     ← core-L1 System Prompt 常量
│   │   │   ├── l1-dedup.ts          ← 去重 System Prompt
│   │   │   ├── scene-extraction.ts  ← core-L2 System Prompt (含 PERSONA_UPDATE_REQUEST)
│   │   │   └── persona-generation.ts← core-L3 System Prompt
│   │   │
│   │   ├── store/
│   │   │   ├── types.ts             ← IMemoryStore 抽象接口
│   │   │   ├── factory.ts           ← SQLite / TCVDB 后端工厂
│   │   │   ├── embedding.ts (29KB)  ← Embedding 服务（本地 + OpenAI + ZeroEntropy）
│   │   │   ├── sqlite.ts            ← SQLite VectorStore 实现
│   │   │   ├── tcvdb.ts             ← 腾讯云 VectorDB 实现
│   │   │   ├── tcvdb-client.ts
│   │   │   ├── bm25-local.ts        ← 本地 BM25 编码器
│   │   │   ├── bm25-client.ts       ← BM25 远程客户端
│   │   │   └── search-utils.ts
│   │   │
│   │   ├── tools/
│   │   │   ├── memory-search.ts     ← tdai_memory_search Agent 工具
│   │   │   └── conversation-search.ts ← tdai_conversation_search Agent 工具
│   │   │
│   │   ├── seed/
│   │   │   ├── input.ts             ← seed 输入处理
│   │   │   ├── seed-runtime.ts      ← seed CLI 运行时
│   │   │   └── types.ts
│   │   │
│   │   └── report/
│   │       └── reporter.ts          ← 指标上报
│   │
│   ├── offload/                      ← Context Offload 子系统
│   │   ├── index.ts (36KB)         ← 注册 offload hooks + 编排 L1/L1.5/L2/L4
│   │   ├── types.ts (7KB)          ← 类型定义 + PLUGIN_DEFAULTS (30+ 参数)
│   │   ├── state-manager.ts (17KB)  ← 运行时状态 + state.json 持久化
│   │   ├── storage.ts (27KB)       ← 文件 I/O：jsonl/refs/mmd/state 读写
│   │   ├── mmd-injector.ts         ← MMD 注入器（插入位置算法 + 增量更新）
│   │   ├── mmd-meta.ts             ← MMD 元数据提取
│   │   ├── context-token-tracker.ts ← Token 计数器（tiktoken + WeakMap 缓存）
│   │   ├── l3-helpers.ts           ← replaceWithSummary / compressNonCurrentToolUseBlocks
│   │   ├── l3-token-counter.ts
│   │   ├── l3-token-helpers.ts
│   │   ├── fast-token-estimate.ts   ← P1 快速估算
│   │   ├── benchmark-token-estimate.ts
│   │   ├── reclaimer.ts (19KB)     ← 数据回收器（5 步清理）
│   │   ├── backend-client.ts       ← 远程后端 HTTP 客户端
│   │   ├── opik-tracer.ts          ← Opik 可观测性追踪
│   │   ├── session-registry.ts     ← Session 注册表
│   │   ├── state-reporter.ts
│   │   ├── auth-profile-key.ts
│   │   ├── user-id.ts
│   │   ├── time-utils.ts
│   │   │
│   │   ├── hooks/
│   │   │   ├── after-tool-call.ts  ← 工具调用后：缓冲 + L3 三级压缩触发
│   │   │   ├── before-agent-start.ts ← Agent 启动前：L1.5 任务边界判定
│   │   │   ├── before-prompt-build.ts ← Prompt 构建前：fast-path + L3 + MMD
│   │   │   ├── llm-input-l3.ts (~100KB) ← L3 压缩核心算法
│   │   │   └── llm-output.ts
│   │   │
│   │   ├── pipelines/
│   │   │   └── l2-mermaid.ts       ← L2 Mermaid 画布生成
│   │   │
│   │   └── local-llm/
│   │       ├── index.ts             ← 本地 LLM 客户端
│   │       ├── llm-caller.ts
│   │       └── prompts/
│   │           ├── l1-prompt.ts
│   │           ├── l15-prompt.ts
│   │           └── l2-prompt.ts
│   │
│   ├── utils/                        ← 共享工具
│   │   ├── pipeline-factory.ts      ← Pipeline 工厂（创建 L1/L2/L3 runner）
│   │   ├── pipeline-manager.ts (44KB) ← Pipeline 调度器（warm-up + downward-only + GC）
│   │   ├── checkpoint.ts (18KB)     ← Split-State checkpoint + 原子捕获
│   │   ├── clean-context-runner.ts  ← 隔离 LLM 执行环境
│   │   ├── backup.ts
│   │   ├── manifest.ts
│   │   ├── session-filter.ts
│   │   ├── serial-queue.ts
│   │   ├── managed-timer.ts
│   │   ├── env.ts
│   │   ├── time.ts
│   │   ├── text-utils.ts
│   │   ├── sanitize.ts
│   │   ├── no-think-fetch.ts
│   │   ├── memory-cleaner.ts
│   │   ├── ensure-hook-policy.ts
│   │   └── openclaw-state-dir.ts
│   │
│   ├── adapters/                     ← Host 适配器
│   │   ├── openclaw/
│   │   │   ├── host-adapter.ts
│   │   │   ├── llm-runner.ts
│   │   │   └── index.ts
│   │   └── standalone/
│   │       ├── host-adapter.ts      ← 独立模式适配器（无需 OpenClaw）
│   │       ├── llm-runner.ts
│   │       └── index.ts
│   │
│   ├── gateway/                      ← HTTP Gateway 模式
│   │   ├── server.ts               ← HTTP 服务器（无框架，纯 Node http）
│   │   ├── config.ts
│   │   └── types.ts
│   │
│   └── cli/
│       ├── index.ts
│       └── commands/
│           └── seed.ts
│
├── scripts/                          ← 运维脚本
│   ├── install-hermes-plugin-v2.sh
│   ├── install-openclaw-plugin-v2.sh
│   ├── memory-tencentdb-ctl.sh (38KB)
│   ├── seed-v2/
│   ├── stress-test-v2.sh
│   └── ...
│
├── docker/
│   └── opensource/
│       ├── Dockerfile.hermes
│       └── README-hermes.md
│
├── hermes-plugin/                    ← Hermes Agent 插件
│   └── memory/memory_tencentdb/
│       ├── __init__.py (50KB)
│       ├── client.py
│       ├── supervisor.py
│       └── plugin.yaml
│
└── 文档
    ├── README.md / README_CN.md
    ├── SKILL.md（安装指引）
    ├── SKILL-DIAGNOSTIC-EXPORT.md
    ├── SKILL-MIGRATION.md
    └── CHANGELOG.md
```

---

## 2. main 分支实现了什么（按子系统）

### 2.1 Context Offload — 完整实现 ✅

| 机制 | 文件 | 行数 | 完整度 |
|---|---|---|---|
| L1 工具结果摘要 | `offload/hooks/after-tool-call.ts` + `local-llm/prompts/l1-prompt.ts` | ~600 | ✅ 完整 |
| L1.5 任务边界判定 | `offload/hooks/before-agent-start.ts` + `local-llm/prompts/l15-prompt.ts` | ~300 | ✅ 完整 |
| L2 Mermaid 画布生成 | `offload/pipelines/l2-mermaid.ts` + `local-llm/prompts/l2-prompt.ts` | ~500 | ✅ 完整 |
| L3 三级压缩 | `offload/hooks/llm-input-l3.ts` | ~3000 | ✅ 完整（三级 + token cache + aggressive/emergency 后备） |
| MMD 注入器 | `offload/mmd-injector.ts` | ~400 | ✅ 完整（插入位置算法 + 增量更新 + tool pair 保护） |
| 存储层 | `offload/storage.ts` | ~700 | ✅ 完整（jsonl/refs/mmd/state 四层读写） |
| Token 计数 | `offload/context-token-tracker.ts` | ~170 | ✅ 完整（tiktoken + WeakMap 缓存 + P1 快速跳过） |
| 数据回收 | `offload/reclaimer.ts` | ~500 | ✅ 完整（5 步清理 + retentionDays≥3 门槛） |

### 2.2 Memory Core — 完整实现 ✅

| 机制 | 文件 | 行数 | 完整度 |
|---|---|---|---|
| L0 对话记录 | `core/conversation/l0-recorder.ts` | ~600 | ✅ 完整（双重去重 + 原子捕获） |
| L1 记忆提取 | `core/record/l1-extractor.ts` | ~600 | ✅ 完整（情境切分 + 三类记忆 + LLM） |
| L1 记忆去重 | `core/record/l1-dedup.ts` | ~500 | ✅ 完整（向量召回 + LLM 判断 4 动作） |
| L2 场景提取 | `core/scene/scene-extractor.ts` | ~500 | ✅ 完整（沙箱化 agent + 15 场景上限） |
| L3 画像生成 | `core/persona/persona-generator.ts` | ~400 | ✅ 完整（四层扫描 + CleanContext + 增量/首次模式） |
| AutoRecall 召回 | `core/hooks/auto-recall.ts` | ~900 | ✅ 完整（FTS5 + 向量 + RRF + budget + 超时） |
| Embedding | `core/store/embedding.ts` | ~900 | ✅ 完整（本地 embeddinggemma-300m + OpenAI + ZeroEntropy） |
| Pipeline 调度 | `utils/pipeline-manager.ts` | ~1200 | ✅ 完整（warm-up + downward-only + L3 mutex + GC） |
| Checkpoint | `utils/checkpoint.ts` | ~500 | ✅ 完整（Split-State + atomicWriteJson + 原子捕获） |

### 2.3 main 分支没有的东西

以下在 feat/server 和 feat/server_team 中存在，但在 main 分支中**完全不存在**：

| 能力 | main | feat/server | feat/server_team |
|---|---|---|---|
| Python/TypeScript SDK | ❌ | ✅ | ✅ |
| 独立 HTTP Gateway 服务 | ✅ 有 `src/gateway/server.ts` | ✅ 增强 | ✅ 增强（v2-router 96KB） |
| openclaw-plugin 独立目录 | ❌（混在 `src/` 下） | ✅ | ✅ |
| Skill 子系统 | ❌ | ❌ | ✅ `core/skill/` |
| Knowledge/Wiki 端点 | ❌ | ❌ | ✅ `gateway/knowledge-handlers.ts` |
| Metadata 子系统 (MongoDB) | ❌ | ❌ | ✅ `metadata/` |
| 多租户 Store 池 | ❌ | ❌ | ✅ `store/store-pool.ts` |
| 团队权限/配额 | ❌ | ❌ | ✅ `quota/` |
| 远程后端 L4 调用 | ⚠️ 有 `backend-client.ts:L4Request` 定义，但本地不可用 | ✅ 有 | ✅ 有 |
| Monorepo (pnpm workspace) | ❌ | ❌ | ✅ |

---

## 3. 你在本地 D:\code\ 下的分支确认

本地目录结构匹配的是 **main** 分支：

| main 特有文件 | 本地存在 | feat/server 新增 | 本地存在 | feat/server_team 新增 | 本地存在 |
|---|---|---|---|---|---|
| `src/offload/` | ✅ | `sdk/` | ❌ | `MemoryCore/` | ❌ |
| `src/core/` | ✅ | `openclaw-plugin/` | ❌ | `src/core/skill/` | ❌ |
| `docker/` | ✅ | `kubb.config.ts` | ❌ | `src/metadata/` | ❌ |
| `vitest.config.ts` | ✅ | `.dockerignore` | ❌ | `pnpm-workspace.yaml` | ❌ |

**结论：`D:/code/TencentDB-Agent-Memory/` = main 分支。我们的深度解析文档基于正确版本的代码。**

---

## 4. main 分支的完整性评估

从 Chat Memory（单用户记忆）视角评估：

| 维度 | 评分 | 说明 |
|---|---|---|
| Context Offload 写链路 | ⭐⭐⭐⭐⭐ | L1/L1.5/L2 全部完善，Prompt 完整 |
| Context Offload 压缩链路 | ⭐⭐⭐⭐⭐ | L3 三级压缩含完整 token cache 和后备算法 |
| Memory Core L0-L3 金字塔 | ⭐⭐⭐⭐⭐ | 提取/去重/场景/画像全链路实现 |
| AutoRecall 检索 | ⭐⭐⭐⭐⭐ | FTS5 + 向量 + RRF + budget + 超时保护 |
| Pipeline 调度 | ⭐⭐⭐⭐⭐ | warm-up + downward-only + GC + 错误恢复 |
| CleanContext 隔离 | ⭐⭐⭐⭐⭐ | 五层隔离完整实现 |
| Checkpoint 持久化 | ⭐⭐⭐⭐⭐ | Split-State + 原子写入 + 崩溃恢复 |
| Embedding 服务 | ⭐⭐⭐⭐⭐ | 三种后端 + batch(256) + 指数退避重试 |
| 团队/多租户 | ⭐ | 全无 |
| Skill 资产 | ⭐ | 只有 README 概念，代码层无 |
| Wiki/Knowledge | ⭐ | 全无 |
| 前端面板 (8125) | ⭐ | 全无 |

**main 分支 = 一个完整、精致的单用户 Chat Memory 系统。这是 README "四大资产" 故事的 1/4——也是最核心的 1/4。**

---

## 5. 与 v7 方案的关系

| v7 Phase | 对应 main 的哪部分 | 差距 |
|---|---|---|
| P1 (offload 落盘) | `offload/storage.ts` + L1 摘要 | 需 Java 重写文件 I/O 层 |
| P2 (MMD + L1.5) | `offload/pipelines/l2-mermaid.ts` + `offload/hooks/before-agent-start.ts` | 需 Java 重写 LLM 调用 + MMD 注入 |
| P3 (offload-L3) | `offload/hooks/llm-input-l3.ts` + `offload/l3-helpers.ts` | 需 Java 重写压缩算法 + token 计数 |
| P4 (core + SQLite) | `core/` 全部 + `utils/pipeline-manager.ts` | 需 sqlite-jdbc + Java 重写 Pipeline 调度 |

**v7 不是推翻重来，而是逐层翻译 main 分支的设计到 Java。main 分支的每一行代码都是 v7 每个 Phase 的行为 oracle。**

---

> **三支关系一句话**：main 是 Chat Memory 的完整实现，feat/server 加了 SDK 和独立服务化，feat/server_team 加了团队协作层。v7 对标的是 main——先把 Chat Memory 做稳，Skill/团队是 P6 之后的事。
