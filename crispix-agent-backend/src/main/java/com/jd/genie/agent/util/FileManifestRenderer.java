package com.jd.genie.agent.util;

import com.jd.genie.agent.agent.AgentContext;
import com.jd.genie.agent.dto.File;
import com.jd.genie.model.dto.FileInformation;
import org.apache.commons.lang3.StringUtils;

import java.util.List;
import java.util.stream.Collectors;

/**
 * 将当前会话的可用文件渲染为 manifest 文本（供 {@code <files>{{files}}</files>} 替换）。
 *
 * <p>LLM 调用图像工具时应直接使用 fileId，不要传 URL。
 */
public final class FileManifestRenderer {

    private FileManifestRenderer() {}

    /**
     * 渲染当前会话的可用文件清单。
     *
     * @param ctx 当前 Agent 运行上下文
     * @return manifest 文本块，若无可用文件则返回空字符串
     */
    public static String render(AgentContext ctx) {
        if (ctx == null) return "";

        List<FileInformation> uploads = ctx.getUploadFiles();
        List<File> products = ctx.getProductFiles() == null ? List.of() :
                ctx.getProductFiles().stream()
                        .filter(f -> f != null && !Boolean.TRUE.equals(f.getIsInternalFile()))
                        .collect(Collectors.toList());
        // 合并 taskProductFiles（PlanSolve 并发执行的子任务产物）
        List<File> taskProducts = ctx.getTaskProductFiles() == null ? List.of() :
                ctx.getTaskProductFiles().stream()
                        .filter(f -> f != null && !Boolean.TRUE.equals(f.getIsInternalFile()))
                        .collect(Collectors.toList());

        boolean hasUploads = uploads != null && !uploads.isEmpty();
        boolean hasProducts = !products.isEmpty() || !taskProducts.isEmpty();

        if (!hasUploads && !hasProducts) {
            return "";
        }

        StringBuilder sb = new StringBuilder();

        if (hasUploads) {
            sb.append("## 用户上传\n");
            for (FileInformation fi : uploads) {
                sb.append("- ");
                if (StringUtils.isNotBlank(fi.getFileId())) {
                    sb.append(fi.getFileId());
                } else {
                    sb.append("[url] ").append(StringUtils.defaultIfBlank(fi.getOssUrl(), "未知"));
                }
                sb.append(": \"").append(StringUtils.defaultIfBlank(fi.getFileName(), "未命名")).append("\"");
                if (StringUtils.isNotBlank(fi.getFileType())) {
                    sb.append(" (").append(fi.getFileType()).append(")");
                }
                if (StringUtils.isNotBlank(fi.getFileDesc())) {
                    sb.append(" - ").append(fi.getFileDesc());
                }
                sb.append("\n");
            }
        }

        if (hasProducts) {
            if (!products.isEmpty()) {
                sb.append("## Agent 产出\n");
                appendFileList(sb, products);
            }
            if (!taskProducts.isEmpty()) {
                sb.append("## 子任务产出\n");
                appendFileList(sb, taskProducts);
            }
        }

        if (!sb.isEmpty()) {
            sb.append("\n## 引用说明\n");
            sb.append("调用图像工具时：有 fileId（file_xxx）的传 fileId；标注 [url] 的直接传该 URL。");
        }
        return sb.toString().trim();
    }

    private static void appendFileList(StringBuilder sb, List<File> files) {
        for (File f : files) {
            sb.append("- ");
            if (StringUtils.isNotBlank(f.getFileId())) {
                sb.append(f.getFileId());
            } else {
                sb.append("[url] ").append(StringUtils.defaultIfBlank(f.getOssUrl(), "未知"));
            }
            sb.append(": \"").append(StringUtils.defaultIfBlank(f.getFileName(), "未命名")).append("\"");
            if (StringUtils.isNotBlank(f.getFileType())) {
                sb.append(" (").append(f.getFileType()).append(")");
            }
            if (StringUtils.isNotBlank(f.getDescription())) {
                String shortDesc = f.getDescription().length() > 60
                        ? f.getDescription().substring(0, 60) + "..." : f.getDescription();
                sb.append(" - ").append(shortDesc);
            }
            sb.append("\n");
        }
    }

    /**
     * 构建历史轮次用户上传附件的 fileId 引用文本（用于注入 message content 文本通道）。
     *
     * <p>fileId 优先；fileId 为空时降级到 URL（旧数据兼容）。
     *
     * @param name   文件名（可为 null）
     * @param fileId 文件 fileId（可为 null，会降级到 url）
     * @param url    文件 URL（降级用）
     * @return 单行引用文本，形如 "文件名: xxx.png, fileId: file_abc123" 或 "URL: https://..."
     */
    public static String buildFileRef(String name, String fileId, String url) {
        StringBuilder ref = new StringBuilder();
        if (StringUtils.isNotBlank(name)) {
            ref.append("文件名: ").append(name).append(", ");
        }
        if (StringUtils.isNotBlank(fileId)) {
            ref.append("fileId: ").append(fileId);
        } else if (StringUtils.isNotBlank(url)) {
            ref.append("URL: ").append(url);
        }
        return ref.toString();
    }
}
