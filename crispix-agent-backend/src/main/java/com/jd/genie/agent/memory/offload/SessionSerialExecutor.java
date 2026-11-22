package com.jd.genie.agent.memory.offload;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-session 串行写队列。
 *
 * 同一 sessionId 的所有 offload 写操作共享一个单线程执行器，FIFO 执行，
 * 保证 offload-{sessionId}.jsonl 行序完整、不交错。
 *
 * PlanSolve slave 与 master 共享同一 sessionId 时，天然落入同一队列串行写——
 * 这是 §8.2 slave 与 master 共用 MemoryPipeline 的写入侧保证。
 *
 * 线程为 daemon，不阻塞 JVM 退出；session 生命周期结束时应调用
 * {@link #shutdown(String)} 释放（P6 由 SessionRegistry 统一管理）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
public class SessionSerialExecutor {

    private final Map<String, ExecutorService> executors = new ConcurrentHashMap<>();

    /**
     * 提交一个写任务到指定 session 的串行队列。
     *
     * @param sessionId 会话隔离键，空串或 null 时直接返回
     * @param task      待执行的写任务，null 时直接返回
     */
    public void submit(String sessionId, Runnable task) {
        if (sessionId == null || sessionId.isEmpty() || task == null) {
            return;
        }
        ExecutorService executor = executors.computeIfAbsent(sessionId, this::newSerialExecutor);
        try {
            executor.submit(task);
        } catch (Exception e) {
            log.warn("[SessionSerialExecutor] 提交失败 sessionId={}: {}", sessionId, e.getMessage());
        }
    }

    /**
     * 关闭并移除某 session 的队列（并等待）。
     *
     * @param sessionId 会话隔离键，null 时直接返回
     */
    public void shutdown(String sessionId) {
        if (sessionId == null) {
            return;
        }
        ExecutorService executor = executors.remove(sessionId);
        if (executor != null) {
            executor.shutdown();
        }
    }

    private ExecutorService newSerialExecutor(String sessionId) {
        AtomicInteger seq = new AtomicInteger(0);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "offload-serial-" + sessionId + "-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        return Executors.newSingleThreadExecutor(factory);
    }
}