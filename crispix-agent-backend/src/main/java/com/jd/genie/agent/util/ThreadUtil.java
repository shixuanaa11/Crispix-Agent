package com.jd.genie.agent.util;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.concurrent.BasicThreadFactory;

import java.util.concurrent.*;

@Slf4j
public class ThreadUtil {
    private static ThreadPoolExecutor executor = null;

    private ThreadUtil() {
    }

    public static synchronized void initPool(int poolSize) {
        if (executor == null) {
            ThreadFactory threadFactory = (new BasicThreadFactory.Builder()).namingPattern("exe-pool-%d").daemon(true).build();
            // 优化拒绝策略：记录日志并抛出异常，避免任务被静默丢弃
            RejectedExecutionHandler handler = (r, executor) -> {
                log.error("线程池已满，任务被拒绝。当前线程池状态: active={}, poolSize={}, queueSize={}", 
                    executor.getActiveCount(), executor.getPoolSize(), executor.getQueue().size());
                throw new RejectedExecutionException("线程池已满，无法执行新任务");
            };
            int maxPoolSize = Math.max(poolSize, 1000);
            executor = new ThreadPoolExecutor(poolSize, maxPoolSize, 60000L, TimeUnit.MILLISECONDS, new SynchronousQueue(), threadFactory, handler);
        }

    }

    public static void execute(Runnable runnable) {
        if (executor == null) {
            initPool(100);
        }

        executor.execute(runnable);
    }

    public static CountDownLatch getCountDownLatch(int count) {
        return new CountDownLatch(count);
    }

    public static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (Exception var2) {
        }
    }

    public static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException var3) {
        }
    }


}
