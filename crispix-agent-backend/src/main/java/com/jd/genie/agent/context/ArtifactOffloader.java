package com.jd.genie.agent.context;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 超大工具输出外置器（Filesystem as Context）。
 *
 * <p>当单次工具输出超过内联阈值时，将完整原文落盘到对话专属的 artifact 目录，
 * 在对话上下文中只保留紧凑的摘要与 {@code read_artifact} 指针。
 * 这样既避免超长工具输出撑爆上下文窗口，又避免了事后原地篡改历史消息（破坏 KV Cache 与真相源）。
 */
@Slf4j
@Component
public class ArtifactOffloader {

    public static final String OFFLOAD_HEADER_PREFIX = "[Artifact Offloaded |";
    private static final int DEFAULT_PREVIEW_CHARS = 400;
    private static final int MAX_READ_LIMIT = 8000;
    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("[^a-zA-Z0-9_-]");

    @Value("${context.artifact_offload_enabled:true}")
    private boolean enabled = true;

    @Value("${context.artifact_inline_max_chars:2500}")
    private int maxInlineChars = 2500;

    @Value("${context.artifact_base_dir:}")
    private String configuredBaseDir = "";

    public ArtifactOffloader() {
    }

    /**
     * 供单元测试构造的便捷构造方法。
     */
    public ArtifactOffloader(boolean enabled, int maxInlineChars, String baseDir) {
        this.enabled = enabled;
        this.maxInlineChars = maxInlineChars;
        this.configuredBaseDir = baseDir;
    }

    /**
     * 若工具输出超过内联阈值则落盘并返回紧凑指针；否则原样返回。
     */
    public String offloadIfNeeded(String conversationId, String toolName, String toolCallId, String rawOutput) {
        if (!enabled || rawOutput == null || rawOutput.length() <= maxInlineChars) {
            return rawOutput;
        }
        if (rawOutput.startsWith(OFFLOAD_HEADER_PREFIX)) {
            return rawOutput;
        }

        String safeConv = sanitizeId(StringUtils.defaultIfBlank(conversationId, "default"));
        String shortRand = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String safeTool = sanitizeId(StringUtils.defaultIfBlank(toolName, "tool"));
        String artifactId = "art_" + safeTool + "_" + shortRand;

        try {
            Path dir = resolveConversationDir(safeConv);
            Files.createDirectories(dir);
            Path target = dir.resolve(artifactId + ".txt").normalize();
            if (!target.startsWith(dir)) {
                log.warn("[ArtifactOffloader] Path traversal blocked for artifactId={}", artifactId);
                return rawOutput;
            }
            Files.writeString(target, rawOutput, StandardCharsets.UTF_8);

            String preview = buildPreview(rawOutput, DEFAULT_PREVIEW_CHARS);
            log.info("[ArtifactOffloader] Offloaded tool output conversationId={} tool={} toolCallId={} artifactId={} chars={}",
                    safeConv, safeTool, toolCallId, artifactId, rawOutput.length());

            return String.format(
                    "%s id=%s | tool=%s | chars=%d]\nPreview: %s\n"
                            + "(完整输出已外置存储；仅在需要精确细节时调用 read_artifact(artifact_id=\"%s\", offset=0, limit=3000) 分段读取)",
                    OFFLOAD_HEADER_PREFIX, artifactId, safeTool, rawOutput.length(), preview, artifactId
            );
        } catch (IOException e) {
            log.warn("[ArtifactOffloader] Failed to offload artifact conversationId={} tool={}: {}",
                    safeConv, safeTool, e.getMessage());
            return rawOutput;
        }
    }

    /**
     * 按偏移量分段读取已外置的 artifact 内容。
     */
    public String readArtifact(String conversationId, String artifactId, int offset, int limit) {
        if (StringUtils.isBlank(artifactId)) {
            return "Error: artifact_id is required.";
        }
        String safeConv = sanitizeId(StringUtils.defaultIfBlank(conversationId, "default"));
        String safeArt = sanitizeId(artifactId);
        int safeOffset = Math.max(0, offset);
        int safeLimit = Math.min(Math.max(100, limit <= 0 ? 3000 : limit), MAX_READ_LIMIT);

        Path dir = resolveConversationDir(safeConv);
        Path target = dir.resolve(safeArt + ".txt").normalize();
        if (!target.startsWith(dir) || !Files.exists(target)) {
            return "Error: artifact not found: " + safeArt;
        }
        try {
            String full = Files.readString(target, StandardCharsets.UTF_8);
            int total = full.length();
            if (safeOffset >= total) {
                return String.format("[Artifact %s | total=%d chars | offset=%d 超出末尾，无更多内容]",
                        safeArt, total, safeOffset);
            }
            int end = Math.min(total, safeOffset + safeLimit);
            String chunk = full.substring(safeOffset, end);
            boolean hasMore = end < total;
            return String.format("[Artifact %s | chars %d..%d / %d | hasMore=%s]\n%s",
                    safeArt, safeOffset, end, total, hasMore, chunk);
        } catch (IOException e) {
            return "Error reading artifact " + safeArt + ": " + e.getMessage();
        }
    }

    private Path resolveConversationDir(String safeConv) {
        Path base = StringUtils.isNotBlank(configuredBaseDir)
                ? Paths.get(configuredBaseDir)
                : Paths.get(System.getProperty("java.io.tmpdir"), "crispix-artifacts");
        return base.toAbsolutePath().normalize().resolve(safeConv).normalize();
    }

    private String sanitizeId(String id) {
        String cleaned = SAFE_ID_PATTERN.matcher(id).replaceAll("_");
        if (cleaned.length() > 64) {
            cleaned = cleaned.substring(0, 64);
        }
        return cleaned.isEmpty() ? "default" : cleaned;
    }

    private String buildPreview(String raw, int maxChars) {
        String compact = raw.replaceAll("\\s+", " ").trim();
        if (compact.length() <= maxChars) {
            return compact;
        }
        return compact.substring(0, maxChars) + "...";
    }
}
