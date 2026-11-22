package com.jd.genie.agent.storage;

import com.jd.genie.config.AgentWorkspaceProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本地磁盘工作区存储实现。
 *
 * <p>根目录为 {@code {user.dir}/{local-root}/{workspaceId}/}，
 * 相对路径布局与 AGS 沙箱模式一致，便于本地开发与生产切换。
 *
 * <p>始终装配：memory-core 组件（L0/SQLite/Persona/Scene/Checkpoint）依赖本地文件系统与 SQLite，
 * 无远程语义，须以本地存储为基座。sandbox 模式下 {@link SandboxStorageTemplate} 以 {@code @Primary}
 * 覆盖 Tool 层（ReadFile/EditFile/WriteFile/Bash）选择。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(
        prefix = "autobots.autoagent.agent.workspace",
        name = "mode",
        havingValue = "local",
        matchIfMissing = true)
public class LocalStorageTemplate extends StorageTemplate {

    private final AgentWorkspaceProperties workspaceProperties;

    /**
     * 将相对路径解析为绝对 Path，并校验不越界工作区根目录。
     *
     * @throws IllegalArgumentException 路径穿越（如含 {@code ..} 导致越界）
     */
    @Override
    public Path resolve(String workspaceId, String relativePath) {
        Path root = workspaceRoot(workspaceId);
        Path target = root.resolve(relativePath).normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("路径越界: " + relativePath);
        }
        return target;
    }

    /**
     * 将相对路径解析为本地磁盘绝对路径字符串（进 SQLite JDBC 用）。
     *
     * @return 真实磁盘路径字符串
     */
    @Override
    public String getWorkspacePath(String workspaceId, String relativePath) {
        return resolve(workspaceId, relativePath).toString();
    }

    /**
     * 读取文件全文。
     *
     * @return 文件内容；不存在或 IO 失败时返回 {@code null}
     */
    @Override
    public String readFile(String workspaceId, String relativePath) {
        try {
            Path file = resolve(workspaceId, relativePath);
            if (!Files.exists(file)) {
                return null;
            }
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("[LocalWorkspace] read failed workspaceId={} path={}: {}", workspaceId, relativePath, e.getMessage());
            return null;
        }
    }

    /**
     * 写入或覆盖文件，自动创建父目录。
     *
     * @return 给调用方看的成功或失败文案
     */
    @Override
    public String writeFile(String workspaceId, String relativePath, String content) {
        try {
            Path file = resolve(workspaceId, relativePath);
            Files.createDirectories(file.getParent());
            Files.writeString(file, content != null ? content : "", StandardCharsets.UTF_8);
            return "文件写入成功: " + relativePath;
        } catch (IOException e) {
            return "文件写入失败: " + e.getMessage();
        }
    }

    /**
     * 在工作区根目录执行 Bash 命令（本地开发用，生产沙箱模式走 Sidecar）。
     *
     * @return 退出码、stdout、stderr
     */
    @Override
    public BashResult exec(String workspaceId, String command) {
        try {
            Path root = workspaceRoot(workspaceId);
            Files.createDirectories(root);
            ProcessBuilder pb = new ProcessBuilder();
            pb.directory(root.toFile());
            pb.command("bash", "-lc", command);
            Process process = pb.start();
            String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
            int exit = process.waitFor();
            return new BashResult(exit, stdout, stderr);
        } catch (Exception e) {
            return new BashResult(-1, "", e.getMessage());
        }
    }

    /** 当前会话的工作区根目录 */
    private Path workspaceRoot(String workspaceId) {
        return Paths.get(System.getProperty("user.dir"), workspaceProperties.getLocalRoot(), workspaceId)
                .toAbsolutePath().normalize();
    }
}
