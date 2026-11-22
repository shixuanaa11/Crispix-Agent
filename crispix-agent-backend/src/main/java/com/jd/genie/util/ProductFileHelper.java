package com.jd.genie.util;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.File;
import org.apache.commons.lang3.StringUtils;
import org.springframework.util.CollectionUtils;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Agent 产出文件工具类，提供统一的图片类型判断和文件提取逻辑。
 *
 * <p>解决图像工具上传时 {@code picName = FileUtil.mainName(originFilename)} 去掉扩展名，
 * 导致 {@code isImageFile(fileName)} 恒 false 的问题。
 * 判断优先级：{@code fileType} 字段 → URL 路径后缀 → fileName 后缀。
 */
public final class ProductFileHelper {

    private static final Set<String> IMAGE_TYPES = Set.of(
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "tiff", "tif");

    private ProductFileHelper() {}

    /**
     * 从 agentContext 提取所有非内部产出文件（过滤 isInternalFile=true）。
     * 供 Handler 总结阶段调用，替代各 Handler 中重复的 extractImageUrls 逻辑。
     */
    public static List<File> extractProductFiles(AgentContext agentContext) {
        if (agentContext == null || CollectionUtils.isEmpty(agentContext.getProductFiles())) {
            return Collections.emptyList();
        }
        return agentContext.getProductFiles().stream()
                .filter(f -> f != null && !Boolean.TRUE.equals(f.getIsInternalFile()))
                .collect(Collectors.toList());
    }

    /**
     * 判断 File 是否为图片类型。
     *
     * <p>判断优先级（从高到低）：
     * <ol>
     *   <li>{@code fileType} 字段（最可靠，由工具直接设置 picFormat）</li>
     *   <li>{@code ossUrl} / {@code domainUrl} 路径后缀（COS URL 通常保留真实后缀）</li>
     *   <li>{@code fileName} 后缀（最后兜底，生成图片无后缀时返回 false）</li>
     * </ol>
     */
    public static boolean isImageFile(File f) {
        if (f == null) return false;

        // 1. fileType 字段（picFormat 直接设置，最可靠）
        if (StringUtils.isNotBlank(f.getFileType())) {
            return IMAGE_TYPES.contains(f.getFileType().toLowerCase());
        }

        // 2. URL 路径后缀（COS URL 通常包含真实扩展名，即使 fileName 无后缀）
        String url = f.getOssUrl();
        if (StringUtils.isNotBlank(url)) {
            String ext = extractExtension(url);
            if (StringUtils.isNotBlank(ext) && IMAGE_TYPES.contains(ext)) {
                return true;
            }
        }

        // 3. fileName 后缀（兜底）
        return StringUtils.isNotBlank(f.getFileName())
                && IMAGE_TYPES.contains(extractExtension(f.getFileName()));
    }

    /**
     * 从路径/URL 中提取小写扩展名（不含点），自动去掉 query string。
     * 示例："https://cos.../image_001.png?sign=xxx" → "png"
     */
    public static String extractExtension(String path) {
        if (StringUtils.isBlank(path)) return "";
        // 去掉 query string
        int q = path.indexOf('?');
        if (q > 0) path = path.substring(0, q);
        int dot = path.lastIndexOf('.');
        int slash = path.lastIndexOf('/');
        // 确保点在最后一个斜杠之后（避免把域名里的点当扩展名）
        if (dot < 0 || dot < slash || dot >= path.length() - 1) return "";
        return path.substring(dot + 1).toLowerCase();
    }
}
