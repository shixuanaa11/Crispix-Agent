package com.jd.genie.agent.storage;

import com.jd.genie.manager.AgsManager;
import com.jd.genie.util.SandboxPathUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 腾讯云 AGS 沙箱工作区存储实现（{@code workspace.mode=sandbox} 时使用）。
 *
 * <p>包装 {@link AgsManager}，经 Python Sidecar 调腾讯云 AGS，
 * 文件持久化由 AGS + COS 挂载完成。
 *
 * <p>sandbox 模式下以 {@code @Primary} 胜出，使 Tool 层（ReadFile/EditFile/WriteFile/Bash）
 * 注入 {@link StorageTemplate} 时选中沙箱实现；local 模式下该 bean 不创建，唯一候选为
 * {@link LocalStorageTemplate}。
 */
@Slf4j
@Component
@Primary
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "autobots.autoagent.agent.workspace", name = "mode", havingValue = "sandbox")
public class SandboxStorageTemplate extends StorageTemplate {

    private final AgsManager agsManager;

    @Override
    public String readFile(String workspaceId, String relativePath) {
        return agsManager.readFile(workspaceId, SandboxPathUtils.normalizeRelativePath(relativePath));
    }

    @Override
    public String writeFile(String workspaceId, String relativePath, String content) {
        return agsManager.writeFile(workspaceId, SandboxPathUtils.normalizeRelativePath(relativePath), content);
    }

    @Override
    public BashResult exec(String workspaceId, String command) {
        return agsManager.exec(workspaceId, command);
    }

    @Override
    public Path resolve(String workspaceId, String relativePath) {
        // 沙箱模式无本地路径概念，仅记录路径，返回 null
        return null;
    }

    /**
     * 将相对路径解析为本地缓存盘路径（先写本地，由外部统一同步到沙箱）。
     *
     * <p>SQLite 等需要真实 JDBC 路径的组件在 sandbox 模式下先落本地缓存盘，
     * 待连接关闭（checkpoint）后由外部同步把 memory.db 推送到沙箱。
     *
     * @return {@code {user.dir}/tmp/workspace-sandbox-cache/{workspaceId}/{relativePath}}
     */
    @Override
    public String getWorkspacePath(String workspaceId, String relativePath) {
        return java.nio.file.Paths.get(
                        System.getProperty("user.dir"),
                        "tmp/workspace-sandbox-cache",
                        workspaceId,
                        relativePath)
                .toAbsolutePath().normalize().toString();
    }
}