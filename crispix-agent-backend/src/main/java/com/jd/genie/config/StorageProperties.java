package com.jd.genie.config;

import cn.hutool.core.io.FileUtil;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 图片与文件存储配置。
 * 支持 {@code local}（本地磁盘，适合开源零云依赖启动）与 {@code cos}（腾讯云 COS）。
 */
@Configuration
@ConfigurationProperties(prefix = "crispix.storage")
@Data
public class StorageProperties {

    /**
     * 存储模式：local（本地磁盘）或 cos（腾讯云 COS）。
     * 缺省保持 cos 以兼容存量配置；开源模板 application.yml.example 默认配置为 local。
     */
    private String mode = "cos";

    /**
     * 本地存储根目录（mode=local 时生效）。
     */
    private String localDir = "tmp/uploads";

    /**
     * 对外可访问的基础 URL（mode=local 时用于拼接图片访问链接）。
     */
    private String publicBaseUrl = "http://localhost:8080";

    public boolean isLocalMode() {
        return "local".equalsIgnoreCase(mode);
    }

    /**
     * 获取规范化后的本地存储根目录绝对路径。
     */
    public Path resolveLocalRoot() {
        return Paths.get(localDir).toAbsolutePath().normalize();
    }

    /**
     * 将文件保存到本地存储目录，并返回可公开访问的 URL。
     */
    public String saveLocalFile(File sourceFile, String relativePath) {
        String normalized = normalizeRelativePath(relativePath);
        Path root = resolveLocalRoot();
        Path target = root.resolve(normalized).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("Invalid storage path: " + relativePath);
        }
        FileUtil.mkParentDirs(target.toFile());
        FileUtil.copy(sourceFile, target.toFile(), true);
        return buildLocalUrl(normalized);
    }

    /**
     * 拼接本地静态资源访问 URL（映射到 WebConfig 中的 /uploads/**）。
     */
    public String buildLocalUrl(String relativePath) {
        String base = publicBaseUrl == null ? "" : publicBaseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String normalized = normalizeRelativePath(relativePath);
        return base + "/uploads/" + normalized;
    }

    private String normalizeRelativePath(String path) {
        String normalized = path == null ? "" : path.replace("\\", "/");
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }
}
