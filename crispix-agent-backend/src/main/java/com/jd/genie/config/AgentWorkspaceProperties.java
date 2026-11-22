package com.jd.genie.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Agent 工作区文件存储配置（本地 / 腾讯云 AGS 沙箱）。
 *
 * <p>沙箱模式下 HTTP 调用与搜索工具共用 {@code autobots.autoagent.crispix_tool_url}（crispix-tool 单服务）。
 */
@Data
@Component
@ConfigurationProperties(prefix = "autobots.autoagent.agent.workspace")
public class AgentWorkspaceProperties {

    /**
     * 工作区存储模式：{@code local} 本地磁盘；{@code sandbox} 腾讯云 AGS（经 crispix-tool）。
     */
    private String mode = "local";

    /**
     * 调用 crispix-tool 工作区 API 的超时（秒，sandbox 模式）。
     */
    private int requestTimeoutSeconds = 300;

    /**
     * 本地模式工作区根目录（相对 user.dir）。
     */
    private String localRoot = "tmp/workspace";

    public boolean isSandboxMode() {
        return "sandbox".equalsIgnoreCase(mode);
    }

    public boolean isLocalMode() {
        return !isSandboxMode();
    }
}
