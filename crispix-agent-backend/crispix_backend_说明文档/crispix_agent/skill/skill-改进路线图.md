## Skill 架构改进路线图（对齐 `JD-Agent-Skills-设计方案.md`）

本文档用于指导你把当前已落地的 Skill MVP（`SkillLoader/SkillSnapshotService/skill_read_tool` + system prompt 注入）逐步演进到设计方案要求的“**可控 / 安全 / 稳定 / 可扩展**”的 skill 平台。

> 读者定位：后端实现者（Java），目标是“按步骤改代码、可验收”。

---

## 0. 现状回顾（你现在已经有的能力）

你当前仓库实现的 skill 关键点：

- **skills root**：写死扫描 `System.getProperty("user.dir")/skills`
- **发现**：只扫描 `root/*/SKILL.md`（一层）
- **解析**：极简 frontmatter（单行 `key: value`），只用 `name/description`
- **注入**：每轮 `think()` 动态构建 snapshot，并把 `<available_skills>` append 到 system prompt
- **读取**：`skill_read_tool` 只收 `skill_name`，通过 `AgentContext.skillSnapshot.byName` 解析真实路径读 `SKILL.md`
- **限制**：`maxSkillFileBytes`（256KB）在 loader 和 read tool 里各做了一次

优点：闭环已跑通、并且 `location` 用 `skill_name=` 指针而非绝对路径（比设计方案示例更安全）。

主要缺口：roots 多来源覆盖、eligibility（allowlist+gating）、prompt 预算降级、session snapshot 缓存、path realpath containment、watcher、诊断工具等。

---

## 1. 总体演进策略（推荐顺序）

建议按三阶段推进：

- **P0（必须，先补安全与稳定）**：roots+覆盖、prompt预算、session快照、realpath安全
- **P1（治理，提升可控性与可用性）**：allowlist、metadata gating、ineligible原因、skills list/check/info
- **P2（体验与生态）**：watcher热更新、slash commands、command-dispatch、env注入、插件 skills

每一阶段都要做到：可回滚、可观测（日志/接口）、可验收（用例/测试）。

---

## 2. P0：必须改进（安全 + 稳定 + 性能）

### 2.1 RootsResolver：支持多来源 roots（并按优先级覆盖）

**目标**
- 支持设计方案的 roots 优先级：extraDirs < bundled < managed < personal < project < workspace
- 同名 skill：高优先级覆盖低优先级

**建议实现**
- 新增 `SkillsRootsResolver`
  - 输入：workspacePath、配置、是否启用插件
  - 输出：`List<SkillRoot>`（按低→高排序，每个 root 带 `source`）

**代码落点（建议）**
- 新包：`com.jd.genie.agent.skill`
  - `SkillRoot`（`Path root; String source; int precedence;`）
  - `SkillsRootsResolver`
  - `SkillMerger`

**配置落点（建议）**
- `application.yml` 新增：
  - `skills.load.extraDirs`
  - `skills.load.workspaceDir`（默认 `${user.dir}/skills`）
  - `skills.load.projectAgentDir`（默认 `${user.dir}/.agents/skills`）
  - `skills.load.managedDir`（默认 `${user.home}/.jdagent/skills`）
  - `skills.allowBundled`（可选）

**验收**
- 在 `skills/` 与 `.agents/skills/` 放同名 skill，最终注入的 entry 来自 workspace（高优先级）

---

### 2.2 扩展 Discovery：支持 `root/SKILL.md` 与 nested `root/skills`

**目标**
- 兼容设计方案：root 本身是 skill（`root/SKILL.md`）
- 若传入的是仓库根目录，能自动识别 `root/skills/*/SKILL.md`

**建议实现**
- 修改 `SkillLoader`：
  - 先检查 `root/SKILL.md` 存在则 load root 作为 skill
  - 否则扫描 `root/*/SKILL.md`
  - 若 `root/skills` 存在且其下存在 `*/SKILL.md`，把真实 root 视为 `root/skills`

**验收**
- `.agents/skills/<skillName>/SKILL.md` 能被发现
- `some-skill-repo/SKILL.md` 能被发现（root skill）

---

### 2.3 Prompt 预算降级：full → compact → truncate（强烈建议）

**目标**
- skills 多时不撑爆 system prompt（你 executor/react prompt 本身已经很长）

**建议实现**
- 新增 `SkillsPromptBuilder`：
  - full：name + description + location
  - compact：name + location（去 description）
  - truncate：按 name 排序，截断到 `maxSkillsInPrompt`
  - 预算判断用字符数（与设计方案一致）

**配置**
- `skills.limits.maxSkillsPromptChars`（默认 18000）
- `skills.limits.maxSkillsInPrompt`（默认 150）

**验收**
- 当 skills 超过阈值时，prompt 自动降级且不抛异常

---

### 2.4 Session Snapshot：按 sessionId 缓存（避免每轮扫描）

**目标**
- 设计方案：会话启动时生成 snapshot，后续复用
- 你当前是每轮 `think()` 都扫描 + 构建 prompt，性能浪费且会话内抖动

**建议实现**
- 新增 `SkillSnapshotManager`
  - key：`(sessionId, agentName/agentType, skillFilterHash, rootsVersion)`
  - value：`SkillSnapshot { prompt, eligible list, byName, version }`
  - TTL：可选（例如 10~30 分钟），防内存泄露

**代码落点**
- `SkillSnapshotService` 改为：
  - `getOrBuildSnapshot(ctx, agentId)`
  - 支持“标记下轮刷新”

**验收**
- 同一 session 内多轮执行，loader 扫描次数显著减少（日志可观测）

---

### 2.5 Path 安全：realpath containment + 禁止 symlink（至少在 read tool 做）

**目标**
- 防止恶意 skill 目录通过 symlink/.. 逃逸，导致 `skill_read_tool` 读到非 skills 文件

**建议实现（最小改动路径）**
- 在 `skill_read_tool` 执行读取前：
  - 对 candidate `SKILL.md` 做 `toRealPath()`
  - 对允许的 roots 做 `toRealPath()`
  - 要求 candidateReal 以某个 rootReal 为前缀（containment）
  - 拒绝 `Files.isSymbolicLink(skillMdPath)`

> 先在 read tool 做，是因为 read tool 才是“真正读取入口”，更关键；loader 的 containment 可以后续补齐（P1）。

**验收**
- skill folder 内放一个 symlink 指向敏感文件，read tool 必须拒绝

---

## 3. P1：治理能力（可控性 + 可诊断）

### 3.1 per-agent allowlist（强烈建议）

**目标**
- 每个 agent 只看见自己允许的 skills（避免模型误选 + 安全面缩小）

**建议实现**
- 参考设计方案：
  - 若 agent 显式配置了 skills（即使是 `[]`），则完全替换 defaults
  - defaults 不存在则不限制

**配置建议**
- `skills.agents.defaults.allowlist`
- `skills.agents.list.executor.allowlist`
- `skills.agents.list.react.allowlist`

**验收**
- executor 只看见 allowlist skills；react 看见另一组；显式 `[]` 则为空

---

### 3.2 `metadata`（单行 JSON）+ gating（os/bins/env/config）

**目标**
- 支持设计方案中的 gating，提高“可用性正确率”（模型只看到能用的技能）

**建议实现**
- 扩展 frontmatter：支持 `metadata: {json}` 单行字符串
- 解析 `metadata.jdagent`：
  - os
  - requires.bins / anyBins
  - requires.env
  - requires.config
  - always
  - primaryEnv（先记录，不必立刻做 env 注入）

**验收**
- Windows 上 `os: ["linux"]` 的 skill 不注入
- 缺少 bin/env 的 skill 不注入，并能输出缺失原因（下一节）

---

### 3.3 ineligible 原因与诊断命令（skills list/check/info）

**目标**
- 能解释“为什么某 skill 没被注入”

**建议实现**
- `SkillEligibilityEvaluator` 返回：
  - `eligible: boolean`
  - `reasons: [MISSING_BIN, MISSING_ENV, OS_MISMATCH, CONFIG_FALSE, DISABLED, NOT_IN_ALLOWLIST, ...]`
- 暴露诊断入口（任选一种）：
  - 后端接口：`GET /skills/list` / `GET /skills/check`
  - 或日志：启动时打印 summary

**验收**
- `skills check` 能列出缺失原因，便于部署排障

---

## 4. P2：体验与生态（可选但很增益）

### 4.1 watcher 热更新（SKILL.md 修改后下轮生效）

**目标**
- 修改 `SKILL.md` 不重启服务即可生效（下一个 turn）

**建议实现**
- `WatchService` 监听 roots 下的 `SKILL.md` 改动
- debounce（250ms）
- 标记 snapshotManager 对应 key “下一轮刷新”

---

### 4.2 slash commands + command-dispatch: tool

**目标**
- 允许用户显式 `/skillName` 触发
- 某些 skill 可以绕过 LLM 直接调用固定 tool（类似管理命令）

**建议实现**
- frontmatter 支持：
  - `user-invocable`
  - `disable-model-invocation`
  - `command-dispatch: tool`
  - `command-tool`
  - `command-arg-mode: raw`

---

### 4.3 per-turn env 注入（建议做成“tool 执行上下文”，不要改 JVM 全局）

**目标**
- 为某些 skills 注入 API key/endpoint 等配置，但不写入 prompt，不污染全局

**建议实现**
- 在 `ToolCollection.execute(...)` 增加可选 `ExecutionContext`（包含 env overlay）
- 仅允许白名单 key（primaryEnv + requires.env）
- 维护危险 key 黑名单

---

### 4.4 插件 skills（如果你未来做插件）

**目标**
- 插件可携带 skills root，并按最低优先级加载

**建议实现**
- 插件 manifest 声明 `skills` 目录
- rootsResolver 把插件 skills roots 拼进 extraDirs
- 对插件 roots 同样做 realpath containment

---

## 5. 建议的落地节奏（你应该先做什么）

如果你想最快变稳定，我建议两周节奏：

- **第 1 周（P0）**
  - roots + merge 覆盖
  - prompt 预算降级
  - session snapshot 缓存
  - read tool realpath/symlink 安全
- **第 2 周（P1）**
  - allowlist
  - metadata（单行 JSON）+ os/bins/env gating
  - skills check/info 接口或日志

P2 等稳定后再做。

---

## 6. 你现在最需要的一次“兼容性修复”（baoyu skills 问题）

你仓库里已经出现 OpenClaw/AgentSkills 风格的 skills（例如 `skills/baoyu-xhs-images/SKILL.md`），它们常用：
- 多行 YAML frontmatter
- `metadata:` 的嵌套结构

要兼容它们，你有两条路：

1) **继续坚持 MVP 极简 frontmatter**：要求技能作者把 `metadata` 改成单行 JSON，并保持 `name/description` 单行；其余 YAML 不保证可解析。
2) **升级 frontmatter 解析器**：引入稳定 YAML 解析库（SnakeYAML），完整解析 frontmatter，再将 metadata 转成对象。

推荐：**先走 1)**（工程风险更小），等 skill 生态扩大后再考虑 2)。

