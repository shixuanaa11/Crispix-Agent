package com.jd.genie.agent.memory.core;

import com.jd.genie.config.GenieConfig;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 记忆资源回收调度器（refine §7.8 · P6）。
 *
 * <p>周期扫描活跃会话，将空闲超时的 workspace 交给 {@link MemoryCleaner} 回收其 SQLite 连接，
 * 与 {@link PipelineManager} 的 idle flush 互补：后者触发 L1 兜底，前者负责连接池 GC。
 *
 * <p>扫描周期复用 {@code memory.core.idle_scan_seconds}，空闲阈值取 {@code memory.core.idle_flush_ms}，
 * 保证与 core 链路的会话生命周期语义一致。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryReclaimer {

    private final PipelineManager pipelineManager;
    private final MemoryCleaner memoryCleaner;
    private final GenieConfig genieConfig;

    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void start() {
        long scanSeconds = Math.max(30, genieConfig.getMemoryCoreIdleScanSeconds());
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "memory-reclaimer-gc");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::reclaim, scanSeconds, scanSeconds, TimeUnit.SECONDS);
        log.info("[MemoryReclaimer] GC 定时器启动 scanSeconds={}s", scanSeconds);
    }

    @PreDestroy
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /**
     * 回收空闲 workspace 的连接（幂等，多线程安全）。供测试直接调用。
     */
    void reclaim() {
        try {
            long idleMs = Math.max(1000, genieConfig.getMemoryCoreIdleFlushMs());
            List<String> idle = pipelineManager.idleWorkspaces(idleMs);
            if (idle.isEmpty()) {
                return;
            }
            log.info("[MemoryReclaimer] 发现 {} 个空闲 workspace 待回收", idle.size());
            memoryCleaner.closeWorkspaces(idle);
        } catch (Exception e) {
            log.warn("[MemoryReclaimer] 回收异常: {}", e.getMessage());
        }
    }
}