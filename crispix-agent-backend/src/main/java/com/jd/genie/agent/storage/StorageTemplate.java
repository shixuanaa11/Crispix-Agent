package com.jd.genie.agent.storage;

import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 工作区存储模板类。
 *
 * <p>由 {@code autobots.autoagent.agent.workspace.mode} 决定具体策略：
 * <ul>
 *   <li><b>local</b>：{@link LocalStorageTemplate} 直接读写服务器磁盘</li>
 *   <li><b>sandbox</b>：{@link SandboxStorageTemplate} 经 Sidecar 调腾讯云 AGS</li>
 * </ul>
 *
 * <p>模板方法思想：{@link #modifyFile} / {@link #appendLine} / {@link #readTail}
 * 在基类基于 {@link #readFile}/{@link #writeFile} 实现，子类只需实现读写与执行差异。
 */
public abstract class StorageTemplate {

    /**
     * Bash 命令执行结果，与 Sidecar {@code /exec} 响应结构对齐。
     */
    public record BashResult(int exitCode, String stdout, String stderr) {
    }

    /**
     * 读取文件全文。
     *
     * @return 文件内容；不存在或读取失败时返回 {@code null}
     */
    public abstract String readFile(String workspaceId, String relativePath);

    /**
     * 写入或覆盖文件，自动创建父目录。
     *
     * @return 给调用方看的成功或失败文案
     */
    public abstract String writeFile(String workspaceId, String relativePath, String content);

    /**
     * 在工作区根目录执行 Bash 命令。
     *
     * @return 退出码、stdout、stderr
     */
    public abstract BashResult exec(String workspaceId, String command);

    /**
     * 将相对路径解析为工作区内绝对路径。
     *
     * <p>本地策略返回真实磁盘 {@link Path}（供 SQLite/文件枚举等本地语义使用）；
     * 沙箱策略无本地路径概念，返回 {@code null}。
     */
    public abstract Path resolve(String workspaceId, String relativePath);

    /**
     * 将相对路径解析为本地可写路径字符串。
     *
     * <p>供 SQLite 等需要真实 JDBC 路径的组件使用：local 返回真实磁盘路径；
     * sandbox 返回本地缓存盘路径（先写本地，由外部统一同步到沙箱）。
     *
     * @param workspaceId  会话隔离键
     * @param relativePath 工作区内相对路径
     * @return 可写路径字符串；实现不支持时返回 {@code null}
     */
    public abstract String getWorkspacePath(String workspaceId, String relativePath);

    /**
     * 精确替换文件中唯一匹配的文本片段（edit_file Tool 语义）。
     *
     * @return 给调用方看的成功或失败文案
     */
    public String modifyFile(String workspaceId, String relativePath, String oldContent, String newContent) {
        String existing = readFile(workspaceId, relativePath);
        if (existing == null) {
            return "文件不存在: " + relativePath;
        }
        if (!existing.contains(oldContent)) {
            return "未找到匹配的 old_string，编辑失败: " + relativePath;
        }
        int count = existing.split(java.util.regex.Pattern.quote(oldContent), -1).length - 1;
        if (count > 1) {
            return "old_string 在文件中出现 " + count + " 次，请提供更精确的上下文";
        }
        return writeFile(workspaceId, relativePath, existing.replace(oldContent, newContent));
    }

    /** 在文件末尾追加一行 */
    public void appendLine(String workspaceId, String relativePath, String line) {
        String existing = readFile(workspaceId, relativePath);
        String merged = (existing != null ? existing : "") + line + "\n";
        writeFile(workspaceId, relativePath, merged);
    }

    /** 读取文件末尾 N 行 */
    public String readTail(String workspaceId, String relativePath, int lines) {
        String content = readFile(workspaceId, relativePath);
        if (content == null || content.isEmpty()) {
            return "";
        }
        String[] parts = content.split("\n");
        int from = Math.max(0, parts.length - lines);
        return Stream.of(parts).skip(from).collect(Collectors.joining("\n"));
    }
}