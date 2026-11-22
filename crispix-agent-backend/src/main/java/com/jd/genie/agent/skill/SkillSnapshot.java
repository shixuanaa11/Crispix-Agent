package com.jd.genie.agent.skill;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SkillSnapshot {
    /**
     * 注入到 system prompt 的 skills 文本（包含规则 + <available_skills>）
     */
    private String skillsPrompt;

    /**
     * 本会话可用 skills（仅 MVP：不做 gating/allowlist）
     */
    private List<SkillEntry> skills;

    /**
     * name -> entry，供 skill_read_tool 解析
     */
    private Map<String, SkillEntry> byName;

    /**
     * 允许读取的 skills roots（realpath），用于 read-tool 的 containment 校验。
     */
    private List<Path> allowedRootRealPaths;

    /**
     * 快照版本号（每次重建递增），便于观测与缓存失效策略。
     */
    private long version;

    private long builtAtMillis;
}

