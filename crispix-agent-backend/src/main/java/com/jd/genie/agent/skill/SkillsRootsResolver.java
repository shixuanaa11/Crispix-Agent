package com.jd.genie.agent.skill;

import lombok.extern.slf4j.Slf4j;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Skills 扫描根目录解析器。
 *
 * <p>仅扫描项目 {@code skills/} 下两个层级目录（低 → 高优先级）：
 * <ul>
 *   <li>{@code skills/general/} — 通用 skill（默认启用）</li>
 *   <li>{@code skills/selectable/} — 用户可选 skill</li>
 * </ul>
 * 同名 skill 以 selectable 覆盖 general。
 * </p>
 */
@Slf4j
public class SkillsRootsResolver {

    public static final String GENERAL_DIR = "general";
    public static final String SELECTABLE_DIR = "selectable";

    public List<SkillRoot> resolveDefaultRoots(Path workspaceRoot) {
        Path ws = workspaceRoot != null ? workspaceRoot : Paths.get(System.getProperty("user.dir"));
        Path skillsBase = ws.resolve("skills");

        List<SkillRoot> roots = new ArrayList<>();
        roots.add(maybe(skillsBase.resolve(GENERAL_DIR), GENERAL_DIR, 50));
        roots.add(maybe(skillsBase.resolve(SELECTABLE_DIR), SELECTABLE_DIR, 60));

        roots.removeIf(r -> r == null || r.getRoot() == null);
        roots.removeIf(r -> !Files.exists(r.getRoot()) || !Files.isDirectory(r.getRoot()));

        roots.sort(Comparator.comparingInt(SkillRoot::getPrecedence));
        if (roots.isEmpty()) {
            log.warn("no skill roots found under {}", skillsBase);
        }
        return roots;
    }

    private SkillRoot maybe(Path p, String source, int precedence) {
        return SkillRoot.builder()
                .root(p.toAbsolutePath().normalize())
                .source(source)
                .precedence(precedence)
                .build();
    }
}
