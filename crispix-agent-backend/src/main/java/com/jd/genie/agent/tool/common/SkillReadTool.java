package com.jd.genie.agent.tool.common;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.tool.ToolOutput;
import com.jd.genie.agent.enums.ToolEventType;
import com.jd.genie.agent.skill.SkillEntry;
import com.jd.genie.agent.skill.SkillSnapshot;
import com.jd.genie.agent.tool.BaseTool;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Data
public class SkillReadTool implements BaseTool {
    private AgentContext agentContext;

    @Override
    public String getName() {
        return "skill_read_tool";
    }

    @Override
    public String getToolType() {
        return "skill";
    }

    @Override
    public String getDisplayName() {
        return "Skill 加载";
    }

    @Override
    public String getDescription() {
        return "这是一个skill读取工具，可以读取一个技能的文件内容。可传 skill_name（来自 <available_skills>）读取 SKILL.md；" +
                "也可同时传 skill_name + relative_path 读取该技能目录内的引用文件（如 reference.md、examples.md、scripts/helper.py）；" +
                "或传 file_path（来自 <location>）直接按绝对路径读取。" +
                "重要：读取 SKILL.md 后，若正文指示需要 reference，必须再次调用本工具并传 relative_path，不要跳过。";
    }

    @Override
    public Map<String, Object> toParams() {
        Map<String, Object> skillName = new HashMap<>();
        skillName.put("type", "string");
        skillName.put("description", "技能名称（必须来自 <available_skills> 的 <name>）。也可用 skillName 或 name 作为别名。");

        Map<String, Object> skillNameAlias = new HashMap<>();
        skillNameAlias.put("type", "string");
        skillNameAlias.put("description", "skill_name 的别名，二者等价");

        Map<String, Object> nameAlias = new HashMap<>();
        nameAlias.put("type", "string");
        nameAlias.put("description", "skill_name 的别名，三者等价");

        Map<String, Object> relativePath = new HashMap<>();
        relativePath.put("type", "string");
        relativePath.put("description", "相对于该技能目录的文件路径（如 reference.md、examples.md、scripts/helper.py）。" +
                "仅在同时提供 skill_name 时有效，用于读取 SKILL.md 中引用的附属文件。不填则默认读取 SKILL.md。");

        Map<String, Object> filePath = new HashMap<>();
        filePath.put("type", "string");
        filePath.put("description", "技能文件绝对路径（必须来自 <available_skills> 的 <location>，并且位于允许的 skills roots 内）");

        Map<String, Object> parameters = new HashMap<>();
        parameters.put("type", "object");
        Map<String, Object> properties = new HashMap<>();
        properties.put("skill_name", skillName);
        properties.put("skillName", skillNameAlias);
        properties.put("name", nameAlias);
        properties.put("relative_path", relativePath);
        properties.put("file_path", filePath);
        parameters.put("properties", properties);
        parameters.put("required", List.of("skill_name"));
        return parameters;
    }

    @Override
    public Object execute(Object input) {
        try {
            if (!(input instanceof Map)) {
                return "Error: invalid input for skill_read_tool";
            }
            Map<?, ?> params = (Map<?, ?>) input;

            // 参数别名兼容：skill_name、skillName、name 三者等价
            String skillName = firstNonBlank(
                    params.get("skill_name"),
                    params.get("skillName"),
                    params.get("name")
            );

            String relativePath = "";
            Object relObj = params.get("relative_path");
            if (relObj != null) relativePath = String.valueOf(relObj).trim();

            String filePath = "";
            Object fileObj = params.get("file_path");
            if (fileObj != null) filePath = String.valueOf(fileObj).trim();

            if (skillName.isEmpty() && filePath.isEmpty()) {
                return "Error: skill_name or file_path is required";
            }

            SkillSnapshot snapshot = agentContext != null ? agentContext.getSkillSnapshot() : null;
            if (snapshot == null) {
                return "Error: skills snapshot not available";
            }

            Path p;
            Path containmentBase = null; // 用于 relative_path 的更严格 containment 校验
            SkillEntry entry = null; // 保留后续用于 reference 清单扫描

            if (!skillName.isEmpty()) {
                if (snapshot.getByName() == null) {
                    return "Error: skills snapshot not available";
                }
                entry = snapshot.getByName().get(skillName);
                if (entry == null) {
                    return "Error: unknown skill_name: " + skillName;
                }

                if (!relativePath.isEmpty()) {
                    // 读取 skill 目录内的引用文件：containment 限定在 baseDir 内
                    Path baseDir = entry.getBaseDir();
                    if (baseDir == null) {
                        return "Error: skill baseDir not available";
                    }
                    // 防止路径遍历（../ 等）
                    Path resolved = baseDir.resolve(relativePath).normalize();
                    if (!resolved.startsWith(baseDir.normalize())) {
                        return "Error: relative_path escapes skill directory";
                    }
                    p = resolved;
                    containmentBase = baseDir.toAbsolutePath().normalize();
                } else {
                    p = entry.getSkillMdPath();
                }
            } else {
                p = Paths.get(filePath);
            }

            if (p == null) return "Error: skill file not found";
            p = p.toAbsolutePath().normalize();
            if (!Files.exists(p) || !Files.isRegularFile(p)) return "Error: skill file not found";

            // 安全：拒绝 symlink（避免通过 skills 目录绕过读取任意文件）
            if (Files.isSymbolicLink(p)) {
                return "Error: skill file is symlink";
            }

            Path candidateReal = p.toRealPath();

            // relative_path 模式：containment 必须在 baseDir 内（更严格）
            if (containmentBase != null) {
                try {
                    Path baseDirReal = containmentBase.toRealPath();
                    if (!candidateReal.startsWith(baseDirReal)) {
                        return "Error: relative_path not contained in skill directory";
                    }
                } catch (Exception e) {
                    return "Error: skill path containment check failed";
                }
            } else {
                // 普通模式：candidate 必须落在允许的 roots realpath 内
                List<Path> rootsReal = snapshot.getAllowedRootRealPaths();
                if (rootsReal != null && !rootsReal.isEmpty()) {
                    boolean ok = false;
                    for (Path r : rootsReal) {
                        if (r != null && candidateReal.startsWith(r)) {
                            ok = true;
                            break;
                        }
                    }
                    if (!ok) {
                        return "Error: skill path not allowed";
                    }
                }
            }

            long maxBytes = 256_000L;
            long size = Files.size(p);
            if (size > maxBytes) {
                return "Error: skill file too large";
            }

            String content = Files.readString(p, StandardCharsets.UTF_8);

            // 当读取 SKILL.md 时，自动扫描 skill 目录内的 reference/scripts 文件并追加清单
            if (relativePath.isEmpty() && !skillName.isEmpty() && entry != null) {
                String refList = buildReferenceList(entry.getBaseDir());
                if (!refList.isEmpty()) {
                    content = content + "\n\n---\n## 本 skill 可读取的附属文件\n\n" + refList
                            + "\n\n若需要上述文件的详细内容，请继续调用 skill_read_tool 并传入 skill_name + relative_path。";
                }
            }
            // ssePayload 仅携带元数据，不发送文件内容；llmResult 保留完整内容供 LLM 使用
            String resolvedSkillName = skillName.isEmpty()
                    ? Paths.get(filePath).getFileName().toString()
                    : skillName;
            Map<String, Object> payload = new java.util.HashMap<>();
            payload.put("skillName", resolvedSkillName);
            return ToolOutput.builder()
                    .llmResult(content)
                    .sseEventType(ToolEventType.SKILL)
                    .ssePayload(payload)
                    .build();
        } catch (Exception e) {
            log.error("{} skill_read_tool error", agentContext != null ? agentContext.getRequestId() : "n/a", e);
            return "Error: skill_read_tool failed";
        }
    }

    /**
     * 返回第一个非空字符串参数值。
     */
    private String firstNonBlank(Object... values) {
        for (Object v : values) {
            if (v != null) {
                String s = String.valueOf(v).trim();
                if (!s.isEmpty()) return s;
            }
        }
        return "";
    }

    /**
     * 扫描 skill 目录下的 references/ 和 scripts/ 子目录，生成可读文件清单。
     * 仅列出直接子文件（不递归），按路径排序，限制最多 50 条。
     */
    private String buildReferenceList(Path baseDir) {
        if (baseDir == null) return "";
        StringBuilder sb = new StringBuilder();
        String[] subDirs = {"references", "scripts"};
        int count = 0;
        int maxCount = 50;
        for (String sub : subDirs) {
            Path dir = baseDir.resolve(sub);
            if (!Files.exists(dir) || !Files.isDirectory(dir)) continue;
            try (Stream<Path> stream = Files.list(dir)) {
                List<Path> files = stream
                        .filter(Files::isRegularFile)
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .collect(Collectors.toList());
                for (Path f : files) {
                    if (count >= maxCount) break;
                    String name = f.getFileName().toString();
                    String relative = sub + "/" + name;
                    try {
                        long size = Files.size(f);
                        sb.append("- `").append(relative).append("` (").append(formatSize(size)).append(")\n");
                    } catch (IOException e) {
                        sb.append("- `").append(relative).append("`\n");
                    }
                    count++;
                }
            } catch (IOException e) {
                // skip unreadable directory
            }
        }
        return sb.toString();
    }

    private String formatSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes / 1024.0);
        return String.format("%.1fMB", bytes / (1024.0 * 1024.0));
    }
}

