package com.jd.genie.agent.memory.core.persona;

import com.jd.genie.agent.storage.StorageTemplate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * core-L3 用户画像存储（对齐 v7 §7.5）。
 *
 * <p>产出 {@code .memory/memory-core/persona.md}（≤2000 字符），
 * 含 Archetype / Basic Info / Preferences / Chapter 1 Context / Chapter 3 Interaction Protocol。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PersonaFileStore {

    /** persona.md 正文最大字符数，超出截断。 */
    public static final int MAX_PERSONA_CHARS = 2000;

    private static final String PERSONA_PATH = ".memory/memory-core/persona.md";

    private static final String BACKUP_DIR = ".memory/memory-core/.backup";

    private static final int MAX_BACKUPS = 3;

    /** 备份文件名序号，保证同秒多次写入不互相覆盖。 */
    private static final java.util.concurrent.atomic.AtomicLong BACKUP_SEQ = new java.util.concurrent.atomic.AtomicLong();

    private final StorageTemplate workspaceStorage;

    /**
     * 读取 persona.md 正文（剔除 scene-navigation 部分）。
     *
     * @param workspaceId 会话隔离键
     * @return 正文；不存在或正文全为空白时返回 {@code null}
     */
    public String read(String workspaceId) {
        String content = workspaceStorage.readFile(workspaceId, PERSONA_PATH);
        if (content == null) {
            return null;
        }
        String stripped = stripSceneNavigation(content);
        return stripped.isBlank() ? null : stripped;
    }

    /**
     * 判断 persona.md 是否已存在正文。
     *
     * @param workspaceId 会话隔离键
     * @return 已存在非空正文返回 {@code true}，否则 {@code false}
     */
    public boolean exists(String workspaceId) {
        String content = read(workspaceId);
        return content != null && !content.isBlank();
    }

    /**
     * 写入 persona.md（截断至 {@value #MAX_PERSONA_CHARS} 字符）。
     *
     * <p>重写前先备份当前内容到 {@code .backup/persona-{yyyyMMdd-HHmmss}.md}，最多保留 {@value #MAX_BACKUPS} 份。
     *
     * @param workspaceId 会话隔离键
     * @param personaText persona 正文；为 null 时直接返回
     */
    public void write(String workspaceId, String personaText) {
        if (personaText == null) {
            return;
        }
        backupBeforeOverwrite(workspaceId);
        String trimmed = personaText.trim();
        if (trimmed.length() > MAX_PERSONA_CHARS) {
            log.warn("[MemoryCore][Persona] persona.md 超出 {} 字符，已截断", MAX_PERSONA_CHARS);
            trimmed = trimmed.substring(0, MAX_PERSONA_CHARS);
        }
        workspaceStorage.writeFile(workspaceId, PERSONA_PATH, trimmed);
        log.info("[MemoryCore][Persona] persona.md 写入完成 workspaceId={} chars={}",
                workspaceId, trimmed.length());
    }

    /**
     * 重写前把当前 persona.md 备份到 {@code .backup/}（保留 {@value #MAX_BACKUPS} 份，超出删最旧）。
     */
    private void backupBeforeOverwrite(String workspaceId) {
        try {
            String existing = workspaceStorage.readFile(workspaceId, PERSONA_PATH);
            if (existing == null) {
                return;
            }
            String ts = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                    + "-" + BACKUP_SEQ.incrementAndGet();
            workspaceStorage.writeFile(workspaceId, BACKUP_DIR + "/persona-" + ts + ".md", existing);
            trimBackups(workspaceId);
        } catch (Exception e) {
            log.warn("[MemoryCore][Persona] 重写前备份失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    private void trimBackups(String workspaceId) {
        try {
            Path backupDir = workspaceStorage.resolve(workspaceId, BACKUP_DIR);
            if (!java.nio.file.Files.isDirectory(backupDir)) {
                return;
            }
            List<Path> backups;
            try (java.util.stream.Stream<Path> stream = java.nio.file.Files.list(backupDir)) {
                backups = stream.filter(p -> p.getFileName().toString().startsWith("persona-"))
                        .sorted()
                        .collect(java.util.stream.Collectors.toList());
            }
            while (backups.size() > MAX_BACKUPS) {
                java.nio.file.Files.deleteIfExists(backups.remove(0));
            }
        } catch (Exception e) {
            log.warn("[MemoryCore][Persona] 备份目录清理失败 workspaceId={}: {}", workspaceId, e.getMessage());
        }
    }

    /**
     * 追加 scene-navigation 到 persona.md 尾部（对齐 PersonaGeneratorImpl 行为）。
     *
     * @param workspaceId 会话隔离键
     * @param navigation  导航文本；为 null 或空白时直接返回
     */
    public void appendSceneNavigation(String workspaceId, String navigation) {
        if (navigation == null || navigation.isBlank()) {
            return;
        }
        String base = workspaceStorage.readFile(workspaceId, PERSONA_PATH);
        String stripped = base != null ? stripSceneNavigation(base) : "";
        String merged = (stripped != null && !stripped.isBlank() ? stripped : "")
                + "\n\n" + navigation;
        if (merged.length() > MAX_PERSONA_CHARS) {
            log.warn("[MemoryCore][Persona] persona.md 追加导航后超长，截断");
            merged = merged.substring(0, MAX_PERSONA_CHARS);
        }
        workspaceStorage.writeFile(workspaceId, PERSONA_PATH, merged);
    }

    /**
     * 移除 persona.md 尾部的 {@code ## 可用场景} 导航区（对齐 PersonaSceneSupport.stripSceneNavigation）。
     *
     * @param content persona 正文；可为 {@code null}
     * @return 去除导航区并 trim 后的正文；入参为 {@code null} 时返回 {@code null}
     */
    public static String stripSceneNavigation(String content) {
        if (content == null) {
            return null;
        }
        int idx = content.indexOf("## 可用场景");
        if (idx >= 0) {
            return content.substring(0, idx).trim();
        }
        return content.trim();
    }
}
