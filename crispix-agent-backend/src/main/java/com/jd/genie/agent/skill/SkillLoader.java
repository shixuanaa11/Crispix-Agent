package com.jd.genie.agent.skill;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

@Slf4j
public class SkillLoader {
    /**
     * Skill 目录中的主入口文件名。
     *
     * <p>约定：一个 skill 是一个目录，目录内至少包含一个 {@code SKILL.md}。
     * {@code SKILL.md} 顶部包含 YAML frontmatter（本实现只支持极简单行 key/value），后面是技能正文（markdown）。</p>
     */
    public static final String SKILL_MD = "SKILL.md";


    /**
     * 扫描一个 tier 根目录（如 {@code skills/general/} 或 {@code skills/selectable/}）下的直接子目录 skill。
     */
    public List<SkillEntry> loadFromRoot(Path root, String source, int maxFileBytes) {
        if (root == null) return List.of();
        if (!Files.exists(root) || !Files.isDirectory(root)) return List.of();

        // 形态 1：root/SKILL.md 存在，则 root 本身视为一个 skill
        Path rootSkillMd = root.resolve(SKILL_MD);
        if (Files.exists(rootSkillMd) && Files.isRegularFile(rootSkillMd)) {
            SkillEntry entry = parseSkillMd(rootSkillMd, root, source, maxFileBytes);
            return entry != null ? List.of(entry) : List.of();
        }

        List<SkillEntry> entries = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path child : stream) {
                // 只考虑 root 的直接子目录，子目录名通常就是 skill 文件夹名（不强依赖，但便于组织）
                if (!Files.isDirectory(child)) continue;
                String name = child.getFileName() != null ? child.getFileName().toString() : "";
                if (name.startsWith(".")) continue;
                if ("node_modules".equalsIgnoreCase(name) || ".git".equalsIgnoreCase(name)) continue;

                Path skillMd = child.resolve(SKILL_MD);
                if (!Files.exists(skillMd) || !Files.isRegularFile(skillMd)) continue;

                SkillEntry entry = parseSkillMd(skillMd, child, source, maxFileBytes);
                if (entry != null) {
                    entries.add(entry);
                }
            }
        } catch (IOException e) {
            log.error("load skills from root failed: {}", root, e);
        }
        return entries;
    }

    /**
     * 解析单个 {@code SKILL.md} 并转成 {@link SkillEntry}。
     *
     * <p>最小校验（MVP）：</p>
     * <ul>
     *   <li>文件大小不超过 {@code maxFileBytes}</li>
     *   <li>必须存在 frontmatter 且能解析出 {@code name} 与 {@code description}</li>
     * </ul>
     *
     * <p>注意：这里把 raw 全文保存在 {@link SkillEntry#}，是为了调试与未来扩展，
     * 但真正的“按需读取”仍应以 {@code skill_read_tool} 为入口，避免模型拿到任意路径读取能力。</p>
     */
    private SkillEntry parseSkillMd(Path skillMdPath, Path baseDir, String source, int maxFileBytes) {
        try {
            long size = Files.size(skillMdPath);
            if (maxFileBytes > 0 && size > maxFileBytes) {
                log.warn("skip skill {} due to size {} > {}", skillMdPath, size, maxFileBytes);
                return null;
            }
            String raw = Files.readString(skillMdPath, StandardCharsets.UTF_8);
            Frontmatter fm = parseFrontmatter(raw);
            if (fm == null || fm.kv == null) return null;

            // name/description 是“发现层目录注入”的核心字段：name 用于选择与索引，description 用于匹配。
            String name = fm.kv.getOrDefault("name", "").trim();
            String description = fm.kv.getOrDefault("description", "").trim();
            if (name.isEmpty() || description.isEmpty()) {
                return null;
            }

            return SkillEntry.builder()
                    .name(name)
                    .description(description)
                    // 存储绝对规范化路径，避免后续相对路径/重复路径导致的歧义
                    .skillMdPath(skillMdPath.toAbsolutePath().normalize())
                    .baseDir(baseDir.toAbsolutePath().normalize())
                    .source(source)
                    .frontmatter(fm.kv)
                    .rawSkillMd(raw)
                    .build();
        } catch (Exception e) {
            log.error("parse SKILL.md failed: {}", skillMdPath, e);
            return null;
        }
    }

    /**
     * 解析 {@code SKILL.md} 顶部 YAML frontmatter（MVP 极简版）。
     *
     * <h3>支持的格式</h3>
     * <pre>
     * ---
     * name: xxx
     * description: yyy
     * ---
     * （markdown body...）
     * </pre>
     *
     * <h3>刻意不支持的内容（MVP）</h3>
     * <ul>
     *   <li>多行字符串（例如 {@code description: | ...}）</li>
     *   <li>嵌套 YAML 结构</li>
     *   <li>重复 key 的复杂合并语义</li>
     * </ul>
     *
     * <p>原因：实现简单、解析更确定、减少解析器差异带来的不可控行为。
     * 后续若要支持 {@code metadata}，建议要求其为“单行 JSON 字符串”。</p>
     */
    private Frontmatter parseFrontmatter(String raw) {
        if (raw == null) return null;
        // stripLeading：允许文件前面有空白/换行，不要求从第 0 字符开始就是 ---
        String text = raw.stripLeading();
        if (!text.startsWith("---")) return null;

        // 第一个 '---' 理论上在开头，但仍用 indexOf 保持鲁棒性
        int first = text.indexOf("---");
        // 寻找结束分隔符：'\n---'。注意：这里要求结束符独占一行的开始位置。
        int second = text.indexOf("\n---", first + 3);
        if (second < 0) {
            // 兼容 Windows CRLF：'\r\n---'
            second = text.indexOf("\r\n---", first + 3);
        }
        if (second < 0) return null;

        String block = text.substring(first + 3, second).trim();
        Map<String, String> kv = new LinkedHashMap<>();
        for (String line : block.split("\r?\n")) {
            String l = line.trim();
            if (l.isEmpty() || l.startsWith("#")) continue;
            // 仅支持 key: value（单行），因此只取第一个 ':' 作为分隔。
            int idx = l.indexOf(':');
            if (idx <= 0) continue;
            String key = l.substring(0, idx).trim();
            String value = l.substring(idx + 1).trim();
            kv.put(key, value);
        }
        return new Frontmatter(kv);
    }

    private record Frontmatter(Map<String, String> kv) {}
}

