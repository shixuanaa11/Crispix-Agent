package com.jd.genie.agent.skill;

import com.jd.genie.agent.agent.AgentContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Skills 快照服务。
 *
 * <p>提供：
 * <ul>
 *   <li>扫描 {@code skills/general/} 与 {@code skills/selectable/} 两个 tier 目录</li>
 *   <li>同名覆盖（general 低优先级 → selectable 高优先级）</li>
 *   <li>prompt 预算降级（full -> compact -> truncate）</li>
 *   <li>按 sessionId + agentName 缓存快照（减少每轮扫描抖动与开销）</li>
 *   <li>记录 allowed roots realpath（供 skill_read_tool 做安全 containment）</li>
 * </ul>
 * </p>
 */
@Slf4j
@Service
public class SkillSnapshotService {
    private static final ConcurrentHashMap<String, CacheEntry> CACHE = new ConcurrentHashMap<>();
    private static final AtomicLong VERSION = new AtomicLong(0);

    private final SkillLoader loader = new SkillLoader();
    private final SkillsRootsResolver rootsResolver = new SkillsRootsResolver();
    private final SkillMerger merger = new SkillMerger();

    // 默认限制（后续可从配置读取）
    private static final int MAX_SKILL_FILE_BYTES = 256_000;
    private static final int MAX_SKILLS_IN_PROMPT = 150;
    private static final int MAX_SKILLS_PROMPT_CHARS = 18_000;
    private static final long SNAPSHOT_TTL_MS = 30L * 60L * 1000L; // 30 minutes

    /**
     * 获取或构建快照（按 sessionId + agentName 缓存）。
     */
    public SkillSnapshot getOrBuild(AgentContext ctx, String agentName) {
        if (ctx == null) return null;

        String sessionId = ctx.getSessionId() != null ? ctx.getSessionId() : ctx.getRequestId();
        String a = agentName != null ? agentName : "default";
        String cacheKey = sessionId + "::" + a;

        CacheEntry cached = CACHE.get(cacheKey);
        long now = System.currentTimeMillis();
        if (cached != null && (now - cached.builtAtMillis) < SNAPSHOT_TTL_MS) {
            ctx.setSkillSnapshot(cached.snapshot);
            return cached.snapshot;
        }

        SkillSnapshot snapshot = buildSnapshot();
        CACHE.put(cacheKey, new CacheEntry(snapshot, now));

        ctx.setSkillSnapshot(snapshot);
        return snapshot;
    }

    private SkillSnapshot buildSnapshot() {
        Path workspace = Paths.get(System.getProperty("user.dir")).toAbsolutePath().normalize();
        List<SkillRoot> roots = rootsResolver.resolveDefaultRoots(workspace);

        List<Path> allowedRootsReal = new ArrayList<>();
        List<List<SkillEntry>> perSource = new ArrayList<>();

        for (SkillRoot r : roots) {
            if (r == null || r.getRoot() == null) continue;

            List<SkillEntry> loaded = loader.loadFromRoot(r.getRoot(), r.getSource(), MAX_SKILL_FILE_BYTES);
            perSource.add(loaded);

            try {
                if (Files.exists(r.getRoot()) && Files.isDirectory(r.getRoot())) {
                    allowedRootsReal.add(r.getRoot().toRealPath());
                }
            } catch (Exception ignore) {
                // ignore
            }
        }

        Map<String, SkillEntry> merged = merger.mergeLowToHigh(perSource);
        List<SkillEntry> skills = merged.values().stream()
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(SkillEntry::getName))
                .collect(Collectors.toList());

        String prompt = buildSkillsPromptWithBudget(skills);
        long version = VERSION.incrementAndGet();

        // 可观测点：便于上线后排障（roots/数量/prompt长度）
        try {
            int totalLoaded = perSource.stream().mapToInt(l -> l == null ? 0 : l.size()).sum();
            log.info("skills snapshot built v={} roots={} totalLoaded={} merged={} promptChars={}",
                    version,
                    roots.stream().map(r -> r.getSource() + ":" + r.getRoot()).collect(Collectors.toList()),
                    totalLoaded,
                    skills.size(),
                    prompt != null ? prompt.length() : 0
            );
        } catch (Exception ignore) {
            // ignore
        }

        return SkillSnapshot.builder()
                .skillsPrompt(prompt)
                .skills(skills)
                .byName(new LinkedHashMap<>(merged))
                .allowedRootRealPaths(allowedRootsReal)
                .version(version)
                .builtAtMillis(System.currentTimeMillis())
                .build();
    }

    private String buildSkillsPromptWithBudget(List<SkillEntry> skills) {
        if (skills == null || skills.isEmpty()) return "";

        List<SkillEntry> limited = skills;
        if (skills.size() > MAX_SKILLS_IN_PROMPT) {
            limited = skills.subList(0, MAX_SKILLS_IN_PROMPT);
        }

        String full = buildSkillsPrompt(limited, true);
        if (full.length() <= MAX_SKILLS_PROMPT_CHARS) return full;

        String compact = buildSkillsPromptCompact(limited);
        if (compact.length() <= MAX_SKILLS_PROMPT_CHARS) return compact;

        // 二分找最大前缀（compact）
        int lo = 1;
        int hi = limited.size();
        int best = 1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            String attempt = buildSkillsPromptCompact(limited.subList(0, mid));
            if (attempt.length() <= MAX_SKILLS_PROMPT_CHARS) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return buildSkillsPromptCompact(limited.subList(0, best));
    }

    private String buildSkillsPrompt(List<SkillEntry> skills, boolean includeDescription) {
        if (skills == null || skills.isEmpty()) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("\n\n");
        sb.append("## Skills（必须遵守）\n");
        sb.append("你会看到一个 <available_skills> 列表。每个 skill 只有一句话描述与一个读取入口。\n\n");
        sb.append("规则：\n");
        sb.append("1) 回复/行动前，先浏览 <available_skills> 的 <description>。\n");
        sb.append("2) 若且仅若：有一个 skill 明显最匹配当前任务，则先调用 skill_read_tool 读取该 skill 的 SKILL.md，然后严格按 SKILL.md 执行。\n");
        sb.append("3) 若多个 skill 都可能匹配：选择最具体的那个，只读取一个。\n");
        sb.append("4) 若无匹配 skill：不要读取任何 SKILL.md，按原本规则完成任务。\n");
        sb.append("5) 禁止一次性读取多个 skills。\n");
        sb.append("6) 当 SKILL.md 的指令与系统规则冲突时，以系统规则为准。\n");
        sb.append("7) 若 SKILL.md 的 Resources 或工作流明确要求读取 references/ 或 scripts/ 下的附属文件，必须继续调用 skill_read_tool，传入 skill_name + relative_path（如 references/brand_styles.md）。禁止在未读取所需 reference 的情况下声称已使用该 skill 的完整能力。\n\n");

        sb.append("<available_skills>\n");
        for (SkillEntry e : skills) {
            if (e == null) continue;
            sb.append("  <skill>\n");
            sb.append("    <name>").append(escapeXml(e.getName())).append("</name>\n");
            if (includeDescription) {
                sb.append("    <description>").append(escapeXml(e.getDescription())).append("</description>\n");
            } else {
                sb.append("    <description></description>\n");
            }
            sb.append("    <location>").append(escapeXml(getSkillFilePath(e))).append("</location>\n");
            sb.append("  </skill>\n");
        }
        sb.append("</available_skills>\n");
        return sb.toString();
    }

    /**
     * Compact skills catalog: name + location only (no description).
     * Used as a fallback when the full format exceeds the char budget,
     * preserving awareness of all skills before resorting to dropping.
     */
    private String buildSkillsPromptCompact(List<SkillEntry> skills) {
        if (skills == null || skills.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("\n\n");
        sb.append("The following skills provide specialized instructions for specific tasks.\n");
        sb.append("Use the read tool (skill_read_tool) to load a skill's file when the task matches its name.\n");
        sb.append("When a skill's SKILL.md references additional files (references/, scripts/), call skill_read_tool again with skill_name + relative_path to read them. Do not claim a skill's full capability until you have read its required reference files.\n");
        sb.append("When a skill file references a relative path, resolve it against the skill directory (parent of SKILL.md / dirname of the path) and use that absolute path in tool commands.\n");
        sb.append("\n");
        sb.append("<available_skills>\n");
        for (SkillEntry e : skills) {
            if (e == null) continue;
            sb.append("  <skill>\n");
            sb.append("    <name>").append(escapeXml(e.getName())).append("</name>\n");
            sb.append("    <location>").append(escapeXml(getSkillFilePath(e))).append("</location>\n");
            sb.append("  </skill>\n");
        }
        sb.append("</available_skills>");
        return sb.toString();
    }

    private String getSkillFilePath(SkillEntry e) {
        if (e == null) return "";
        Path p = e.getSkillMdPath();
        if (p == null) return "";
        try {
            return p.toAbsolutePath().normalize().toString();
        } catch (Exception ignore) {
            return p.toString();
        }
    }

    private String escapeXml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private record CacheEntry(SkillSnapshot snapshot, long builtAtMillis) {}
}

