package com.jd.genie.agent.storage;

import com.jd.genie.config.AgentWorkspaceProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 工作区存储入口判定器（refine §4.2 · 模板方法路由）。
 *
 * <p>由 {@code autobots.autoagent.agent.workspace.mode} 决定整条存储链路走哪一侧，
 * 与 React/Plan handler 按 {@code agentType} 分派同理：入口判定一次，之后整条链路统一，
 * 不再按组件各自分裂。
 *
 * <ul>
 *   <li>{@code mode=local}：返回 {@link LocalStorageTemplate}，memory-core 与 offload 全部落本地磁盘；</li>
 *   <li>{@code mode=sandbox}：返回 {@link SandboxStorageTemplate}，全部经 Sidecar 调腾讯云 AGS 沙箱。</li>
 * </ul>
 *
 * <p>装配层面 {@link LocalStorageTemplate} 与 {@link SandboxStorageTemplate} 按 mode 互斥
 * （{@code @ConditionalOnProperty}），任意 mode 下仅存在一个 {@link StorageTemplate} bean，
 * 组件注入抽象 {@link StorageTemplate} 即自动得到正确实现。本类聚焦"判定"语义，供需要
 * 显式判断当前链路的调用方使用，不承载具体 I/O。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryStorageRouter {

    private final AgentWorkspaceProperties workspaceProperties;

    /**
     * 是否沙箱模式。
     *
     * @return {@code true} 表示当前链路走腾讯云 AGS 沙箱
     */
    public boolean isSandbox() {
        return workspaceProperties.isSandboxMode();
    }

    /**
     * 当前 mode 名称。
     *
     * @return {@code sandbox} 或 {@code local}（小写）
     */
    public String currentMode() {
        return workspaceProperties.getMode();
    }
}