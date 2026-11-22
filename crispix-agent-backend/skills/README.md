# Skills 目录

运行时仅扫描以下两个 tier 目录（见 `SkillsRootsResolver`）：

```text
skills/
  general/       # 通用 skill（默认启用，selectable=0）
    <skill-name>/
      SKILL.md
  selectable/    # 用户可选 skill（selectable=1）
    <skill-name>/
      SKILL.md
      references/  # 可选附属文件
```

- 每个 skill 必须是 **直接子目录**，且包含 `SKILL.md`
- `SKILL.md` frontmatter 需含单行 `name` 与 `description`
- 同名 skill：`selectable/` 覆盖 `general/`
