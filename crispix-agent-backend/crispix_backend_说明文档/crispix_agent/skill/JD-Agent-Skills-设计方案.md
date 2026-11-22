# JD-Agent Skills 设计方案（复用 OpenClaw Skill 范式）

本文档给出一套**在 Java / JD-Agent + OpenAI Chat API（tool-calling）**中实现 skills 的推荐设计。前提是你的 `SKILL.md` 范式与 OpenClaw 基本一致：skill 是目录，核心是 `SKILL.md`（frontmatter + markdown 指令体），模型通过 `<available_skills>` 看到 skill 列表，并在需要时调用 `read` 工具读取某个 `SKILL.md`。

目标：在工程上做到 **可控（可见性/权限/allowlist）**、**安全（防路径逃逸/注入/泄露）**、**稳定（快照 + 限流）**、**可扩展（多来源覆盖/插件/热更新）**。

---

## 1. 总体架构（组件拆分）

建议按职责拆 6 个组件（类/模块）：

1. **`SkillsRootsResolver`**
   - 输入：workspace 路径、全局配置、agentId、插件启用状态
   - 输出：按优先级排序的 roots 列表（每个 root 带 `source` 标识）

2. **`SkillLoader`**
   - 输入：一个 root（dir + source）与 limits
   - 输出：该 root 下的 `List<LoadedSkillRecord>`（含 skill + frontmatter）
   - 负责：扫描规则、大小限制、路径安全（realpath containment / symlink）

3. **`SkillMerger`**
   - 输入：来自多个来源的 skills 列表（低优先级→高优先级）
   - 输出：合并后的 `Map<name, LoadedSkillRecord>`（同名覆盖）

4. **`SkillEligibilityEvaluator`**
   - 输入：SkillEntry、config、runtimeContext（OS/PATH/env/remote node）
   - 输出：eligible / ineligible + 缺失原因（可选）

5. **`SkillsPromptBuilder`**
   - 输入：eligible skills、limits、格式策略
   - 输出：skillsPrompt（`<available_skills>` XML 段 + 强约束说明）

6. **`SkillSnapshotManager`**
   - 输入：workspace、agentId、config、runtimeContext
   - 输出：SkillSnapshot（prompt + eligible list + primaryEnv/requiredEnv）
   - 负责：会话快照缓存、watcher 触发刷新、版本号递增

> 备注：如果你想极简落地，可以先把 1~5 合并成一个服务类，等功能稳定后再拆。

---

## 2. 目录结构与覆盖优先级（强烈建议照抄）

### 2.1 roots（建议）

按“低 → 高”优先级（高者覆盖同名 skill）：

1. `skills.load.extraDirs`（配置额外目录；也可把插件 skills roots 拼进这里）
2. `bundled`（随应用发布的 skills）
3. `~/.jdagent/skills`（managed/local，全局覆盖）
4. `~/.agents/skills`（个人技能，可选）
5. `<workspace>/.agents/skills`（项目 agent 技能）
6. `<workspace>/skills`（当前工作区 skills，最高优先级）

### 2.2 合并规则

- 以 `name` 为 key。
- 低优先级先写入 map，高优先级后写入覆盖。

---

## 3. `SKILL.md` 规范（契约）

### 3.1 最小 frontmatter

必须包含：
- `name`
- `description`

示例：

```markdown
---
name: github
description: GitHub 工作流辅助
---

（技能指令体，markdown）
```

### 3.2 可选 frontmatter（可见性/命令）

- `user-invocable: true|false`（默认 true）
  - false：不暴露为 slash command（如果实现了 slash commands）
- `disable-model-invocation: true|false`（默认 false）
  - true：不注入 `<available_skills>`（模型不会“自动发现”），但允许手动触发（可选）
- `command-dispatch: tool`
- `command-tool: <toolName>`
- `command-arg-mode: raw`
  - 用于 slash command 直连 tool（绕过模型）

### 3.3 `metadata`（gating）

为了简化解析，建议与 OpenClaw 一样：`metadata` 仅支持**单行 JSON 字符串**，并使用你自己的命名空间：

```markdown
---
name: github
description: GitHub 工作流辅助
metadata: {"jdagent":{"os":["win32","linux","darwin"],"requires":{"bins":["gh"],"env":["GITHUB_TOKEN"],"config":["github.enabled"]},"primaryEnv":"GITHUB_TOKEN"}}
---
```

推荐支持字段：
- `always: boolean`（跳过其它 gating）
- `os: string[]`
- `requires.bins: string[]` / `requires.anyBins: string[]`
- `requires.env: string[]`
- `requires.config: string[]`
- `primaryEnv: string`

---

## 4. 扫描与加载规则（Discovery + Safety + Limits）

### 4.1 扫描形态（与 OpenClaw 对齐）

对每个 root：

1) 若存在 `root/SKILL.md`：root 本身视为 skill 目录  
2) 否则：只扫描一级子目录 `root/*/SKILL.md`

额外兼容：若传入的是仓库/插件根目录，允许自动识别嵌套 root：
- 若 `root/skills` 存在，且 `root/skills/*/SKILL.md` 任意存在，则把真实扫描根视为 `root/skills`。

### 4.2 路径安全（必须做）

建议实现与 OpenClaw 同款的三道防线：

- **realpath containment**：对 root 与 candidate 取 realpath，candidate 必须在 root realpath 内
- **拒绝 symlink SKILL.md**：读文件时拒绝 symlink（或显式检查 `Files.isSymbolicLink(path)`）
- **二次过滤**：即便加载成功，也要验证返回的 `baseDir` 与 `filePath` 仍在 root 内

### 4.3 限制（建议默认值）

与 OpenClaw 保持一致即可：

- `maxCandidatesPerRoot = 300`
- `maxSkillsLoadedPerSource = 200`
- `maxSkillFileBytes = 256KB`
- prompt：
  - `maxSkillsInPrompt = 150`
  - `maxSkillsPromptChars = 18000`

---

## 5. Eligibility（哪些 skills “本次可用”）

建议把“加载”和“可用性过滤”解耦：

- Loader 负责：读取/解析/安全/合并
- Eligibility 负责：是否 eligible，以及可选的 missing reasons（便于 `skills check` 诊断）

### 5.1 config 层开关

建议配置结构：

```json5
{
  "skills": {
    "allowBundled": ["github", "weather"], // 只限制 bundled 技能
    "load": { "extraDirs": [], "watch": true, "watchDebounceMs": 250 },
    "limits": { "maxSkillFileBytes": 256000, "maxSkillsPromptChars": 18000 },
    "entries": {
      "github": {
        "enabled": true,
        "apiKey": { "source": "env", "id": "GITHUB_TOKEN" }, // 或直接字符串
        "env": { "GITHUB_TOKEN": "..." }
      }
    }
  },
  "agents": {
    "defaults": { "skills": ["github","weather"] },
    "list": [
      { "id": "writer" },
      { "id": "locked-down", "skills": [] }
    ]
  }
}
```

规则：
- `skills.entries.<key>.enabled == false` → 直接 ineligible
- `skills.allowBundled` → 只对 bundled 来源生效

### 5.2 per-agent allowlist（强烈建议）

规则照抄 OpenClaw：
- 若 agent 显式设置了 `skills` 字段（即便为空数组），该字段是最终 allowlist（完全替换 defaults）
- 否则继承 `agents.defaults.skills`
- 若 defaults 不存在 → 不限制（skills 全开放）
- allowlist 是 `[]` → 该 agent 无 skills

### 5.3 metadata gating

对每个 skill：
- `always == true` → 直接 eligible
- `os` gate
- `requires.bins/anyBins` gate（宿主 PATH 或 remote node 能力）
- `requires.env` gate（`process env` 或可由 `skills.entries.<skill>.env/apiKey` 注入满足）
- `requires.config` gate（配置路径 truthy，可选默认值兜底）

---

## 6. Skills Prompt 注入（OpenAI Chat API 关键落地点）

### 6.1 强约束段落（建议直接复制）

你应该在 system prompt 里固定加入：

```text
## Skills (mandatory)
Before replying: scan <available_skills> <description> entries.
- If exactly one skill clearly applies: read its SKILL.md at <location>, then follow it.
- If multiple could apply: choose the most specific one, then read/follow it.
- If none clearly apply: do not read any SKILL.md.
Constraints: never read more than one skill up front; only read after selecting.
```

然后拼接 `<available_skills>` 列表：

```xml
<available_skills>
  <skill>
    <name>github</name>
    <description>GitHub 工作流辅助</description>
    <location>/abs/path/to/skills/github/SKILL.md</location>
  </skill>
</available_skills>
```

### 6.2 预算降级策略（full → compact → 截断）

建议完全复用 OpenClaw 思路：

1. full：name + description + location
2. compact：name + location（不带 description）
3. compact 仍超预算：二分找最大前缀并截断

### 6.3 `~/` 路径压缩（建议）

如果你的 `read` 工具支持 `~` 展开：
- 把 home 前缀替换为 `~/...` 降 token

---

## 7. SkillSnapshot（稳定性 + 性能）

### 7.1 建议快照内容

```text
SkillSnapshot:
  - prompt: string
  - skills: [{ name, primaryEnv?, requiredEnv?[] }]
  - resolvedSkills: [{ name, description, filePath, baseDir, source, ... }]  // 可选
  - skillFilter?: string[]
  - version?: long
```

### 7.2 刷新策略

- **默认**：会话启动时算一次 snapshot，后续复用
- **watcher**：监听 roots 下 `SKILL.md` 改动（debounce），标记下个 turn 重新生成
- **agent 切换**：agent allowlist 变化时也应刷新（避免“旧技能集合”泄露到新 agent）

---

## 8. per-turn env 注入（可选，建议按你项目形态实现）

OpenClaw 的做法是对宿主 `process.env` 注入并回滚。你在 Java 里更推荐：

- **把 env 注入做成“tool 执行上下文”的 map**（不要改 JVM 全局环境）
- 只对允许的 key 生效（primaryEnv + requiredEnv 白名单）
- 维护危险 key 黑名单（例如影响 SSL/JVM 行为、动态加载、进程启动的变量）

---

## 9. 插件 skills（可选）

如果你有插件体系：

- 插件 manifest 声明 `skills` 目录列表（相对插件根）
- 启用插件时把这些目录拼进 `extraDirs`（最低优先级）
- 对每个插件 skill root 做 **realpath containment**（candidate 必须在插件根内）

---

## 10. 最小落地路线（推荐）

1. **MVP**：roots + loader + merge + eligibility（只做 enabled/allowlist）+ prompt `<available_skills>` + `read` 工具
2. 加入 metadata gating（os/bins/env/config）
3. 加入 snapshot + watcher
4. 加入 slash commands + tool dispatch（可选）
5. 加入 env 注入与安全策略（可选）

---

## 11. 你可以直接复用的“规则清单”（对齐 OpenClaw）

- 覆盖优先级：extra < bundled < managed < personal < project < workspace
- 发现规则：root/SKILL.md 或 root/*/SKILL.md；支持 nested `root/skills`
- 必要字段：name + description
- 安全：realpath containment + 拒绝 symlink + 二次校验 baseDir/filePath
- 限制：maxCandidatesPerRoot / maxSkillsLoadedPerSource / maxSkillFileBytes / prompt budget
- 可见性：disable-model-invocation（不进 prompt）、user-invocable（不出 slash）
- allowlist：agent 显式 skills 替换 defaults；显式 [] 表示无 skills
- prompt 强约束：先扫描 `<available_skills>`，只读一个 skill

