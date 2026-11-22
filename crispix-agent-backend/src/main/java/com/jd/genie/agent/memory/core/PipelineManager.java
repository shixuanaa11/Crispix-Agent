package com.jd.genie.agent.memory.core;

import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * core 记忆管线调度器（对齐 v7 §7.2 调度节奏，P5 前置）。
 *
 * <p>职责：
 * <ul>
 *   <li><b>warm-up 节流</b>：L1 触发阈值按 1→2→4→8→N 递增（见 {@link CoreMemoryPipeline#nextWarmupThreshold}），
 *       冷启动快速积累画像，稳态后固定为 N；</li>
 *   <li><b>idle timer</b>：周期扫描活跃会话，会话空闲超过 {@code idle_flush_ms} 且有待处理 L0 消息时
 *       兜底触发一次 L1，避免会话结束但未达阈值时数据滞留；</li>
 *   <li><b>session GC</b>（P6 遗留）：idle flush 后即从活跃表移除，天然防泄漏。</li>
 * </ul>
 *
 * <p>与 {@link CoreMemoryPipeline} 单向依赖：pipeline 调 {@link #touch} 登记活动，并注册
 * {@link L1FlushHandler} 供定时器回调。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PipelineManager {

    /**
     * idle flush 回调：由 {@link CoreMemoryPipeline} 注册，定时器扫描到空闲会话时回调。
     *
     * @author axuan
     * @since 1.0.0
     */
    public interface L1FlushHandler {
        /**
         * 触发一次兜底 L1 flush。
         *
         * @param workspaceId    会话隔离键
         * @param sessionKey     会话标识
         * @param conversationId 对话 ID
         */
        void onFlush(String workspaceId, String sessionKey, String conversationId);
    }

    /** 会话活跃记录：会话标识 + 对话 ID + 最后活跃时间（毫秒）。 */
    private record SessionActivity(String sessionKey, String conversationId, long lastActivityMs) {
    }

    private final GenieConfig genieConfig;

    private final Map<String, SessionActivity> active = new ConcurrentHashMap<>();

    private volatile L1FlushHandler l1FlushHandler;

    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void start() {
        long scanSeconds = Math.max(30, genieConfig.getMemoryCoreIdleScanSeconds());
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "memory-core-idle-timer");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::scanIdle, scanSeconds, scanSeconds, TimeUnit.SECONDS);
        log.info("[MemoryCore][PipelineManager] idle timer 启动 scanSeconds={}s", scanSeconds);
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /**
     * 注册 idle flush 回调处理器。
     *
     * @param handler 回调处理器；由 {@link CoreMemoryPipeline} 在初始化时注册
     */
    public void setL1FlushHandler(L1FlushHandler handler) {
        this.l1FlushHandler = handler;
    }

    /**
     * 登记会话活动（agent_end 记录 L0 后调用），刷新空闲时间戳。
     *
     * @param workspaceId    会话隔离键；为 null 时直接返回
     * @param sessionKey     会话标识
     * @param conversationId 对话 ID
     */
    public void touch(String workspaceId, String sessionKey, String conversationId) {
        if (workspaceId == null) {
            return;
        }
        active.put(workspaceId,
                new SessionActivity(sessionKey, conversationId, System.currentTimeMillis()));
    }

    /**
     * 返回空闲超过 {@code idleMs} 的 workspaceId 集合（连接池 GC 用）。
     *
     * <p>只读查询不修改活跃表，由 {@link MemoryReclaimer} 定期调用后逐个关闭对应 SQLite 连接，
     * 解决 P5 遗留的连接池只增不减问题。
     *
     * @param idleMs 空闲阈值（毫秒），小于等于 0 时视为全部返回
     * @return 空闲超时的 workspaceId 列表；无则返回空列表
     */
    public List<String> idleWorkspaces(long idleMs) {
        long now = System.currentTimeMillis();
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, SessionActivity> entry : active.entrySet()) {
            if (idleMs > 0 && now - entry.getValue().lastActivityMs() < idleMs) {
                continue;
            }
            result.add(entry.getKey());
        }
        return result;
    }

    /** 供测试直接调用的空闲扫描（幂等，多线程安全）。 */
    void scanIdle() {
        long idleMs = Math.max(1000, genieConfig.getMemoryCoreIdleFlushMs());
        long now = System.currentTimeMillis();
        L1FlushHandler handler = l1FlushHandler;
        for (Map.Entry<String, SessionActivity> entry : active.entrySet()) {
            SessionActivity activity = entry.getValue();
            if (now - activity.lastActivityMs() < idleMs) {
                continue;
            }
            String workspaceId = entry.getKey();
            try {
                if (handler != null) {
                    log.info("[MemoryCore][PipelineManager] idle flush workspaceId={} idleMs={}",
                            workspaceId, now - activity.lastActivityMs());
                    handler.onFlush(workspaceId, activity.sessionKey(), activity.conversationId());
                }
            } catch (Exception e) {
                log.warn("[MemoryCore][PipelineManager] idle flush 失败 workspaceId={}: {}",
                        workspaceId, e.getMessage());
            } finally {
                // flush 后移除，下次 recordMessage 会重新登记；状态在 checkpoint，无丢失风险
                active.remove(workspaceId);
            }
        }
    }
}
