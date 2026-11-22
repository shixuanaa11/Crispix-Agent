package com.jd.genie.agent.skill;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 读取 skills-lock.json，将其中记录的、本地已存在的 SKILL.md 路径
 * 作为补充来源提供给 SkillSnapshotService。
 *
 * <p>lock 文件格式（每条 entry）：
 * <pre>
 * {
 *   "version": 1,
 *   "skills": {
 *     "skill-name": {
 *       "source": "owner/repo",
 *       "sourceType": "github",
 *       "skillPath": "skills/skill-name/SKILL.md",
 *       "computedHash": "..."
 *     }
 *   }
 * }
 * </pre>
 * skillPath 相对于 workspaceRoot。
 * </p>
 */
@Slf4j
public class SkillLockReader {

    private static final String LOCK_FILE = "skills-lock.json";

    /**
     * 读取 lock 文件，返回所有在本地文件系统中实际存在的 skill 目录（SKILL.md 的 parent）。
     * 这些目录会作为优先级最低（10）的额外 roots 供 SnapshotService 扫描。
     */
    public List<SkillRoot> readLockRoots(Path workspaceRoot) {
        List<SkillRoot> roots = new ArrayList<>();
        if (workspaceRoot == null) return roots;

        Path lockFile = workspaceRoot.resolve(LOCK_FILE);
        if (!Files.exists(lockFile) || !Files.isRegularFile(lockFile)) {
            return roots;
        }

        try {
            String content = Files.readString(lockFile, StandardCharsets.UTF_8);
            List<String> skillPaths = extractSkillPaths(content);

            for (String skillPath : skillPaths) {
                if (skillPath == null || skillPath.isBlank()) continue;
                Path fullSkillMd = workspaceRoot.resolve(skillPath).normalize();
                if (!Files.exists(fullSkillMd) || !Files.isRegularFile(fullSkillMd)) {
                    log.debug("skills-lock.json: skill file not found locally, skip: {}", fullSkillMd);
                    continue;
                }
                Path skillDir = fullSkillMd.getParent();
                if (skillDir == null) continue;

                roots.add(SkillRoot.builder()
                        .root(skillDir.toAbsolutePath().normalize())
                        .source("lock")
                        .precedence(10)
                        .build());
            }
            log.info("skills-lock.json: found {} locally available skills out of {} registered",
                    roots.size(), skillPaths.size());
        } catch (IOException e) {
            log.error("Failed to read skills-lock.json: {}", lockFile, e);
        }
        return roots;
    }

    /**
     * 极简 JSON 解析：从 lock 文件文本中提取所有 "skillPath": "..." 的值。
     * 不引入额外 JSON 库依赖，与 frontmatter 解析风格一致。
     */
    private List<String> extractSkillPaths(String json) {
        List<String> paths = new ArrayList<>();
        if (json == null) return paths;

        int searchFrom = 0;
        final String key = "\"skillPath\"";
        while (true) {
            int keyIdx = json.indexOf(key, searchFrom);
            if (keyIdx < 0) break;

            int colonIdx = json.indexOf(':', keyIdx + key.length());
            if (colonIdx < 0) break;

            int openQuote = json.indexOf('"', colonIdx + 1);
            if (openQuote < 0) break;

            int closeQuote = json.indexOf('"', openQuote + 1);
            if (closeQuote < 0) break;

            String path = json.substring(openQuote + 1, closeQuote).trim();
            if (!path.isEmpty()) {
                paths.add(path);
            }
            searchFrom = closeQuote + 1;
        }
        return paths;
    }
}
