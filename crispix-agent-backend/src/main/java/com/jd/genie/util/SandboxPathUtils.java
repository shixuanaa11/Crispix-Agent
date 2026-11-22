package com.jd.genie.util;

import org.apache.commons.lang3.StringUtils;

/**
 * 工作区相对路径工具类。
 *
 * <p>Tool 与 Memory 层统一只接受相对路径；若 LLM 误传绝对路径（如 {@code /mnt/workspace/foo.md}），
 * 在此剥离前缀后再交给存储层。
 */
public final class SandboxPathUtils {

    /** LLM 可能误传的绝对路径前缀，需剥离为相对路径 */
    private static final String[] ABSOLUTE_PREFIXES = {
            "/home/user/workspace/",
            "/mnt/workspace/",
            "/mnt/cos/",
            "/workspace/"
    };

    private SandboxPathUtils() {
    }

    /**
     * 将原始路径规范化为工作区内相对路径。
     *
     * @param rawPath LLM 或调用方传入的路径，可为相对或绝对
     * @return 规范化后的相对路径
     * @throws IllegalArgumentException 路径为空或含 {@code ..} 穿越
     */
    public static String normalizeRelativePath(String rawPath) {
        if (StringUtils.isBlank(rawPath)) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        String path = rawPath.trim().replace('\\', '/');
        while (path.startsWith("/")) {
            path = path.substring(1);
        }
        for (String prefix : ABSOLUTE_PREFIXES) {
            String p = prefix.startsWith("/") ? prefix.substring(1) : prefix;
            if (path.startsWith(p)) {
                path = path.substring(p.length());
                break;
            }
        }
        if (path.contains("..")) {
            throw new IllegalArgumentException("不允许使用 .. 路径穿越: " + rawPath);
        }
        return path;
    }
}
