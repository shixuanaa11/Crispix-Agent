package com.jd.genie.agent.memory.offload;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * offload-L3 会话状态管理器（对齐后端 {@code OffloadStateManager}：fast-path / L1 lock / QUICK-SKIP）。
 *
 * 职责：
 * - fast-path：消息指纹未变 + heuristic 估算 &lt; 40% 窗口时直接跳过精确计数
 * - QUICK-SKIP：连续 QUICK_SKIP_THRESHOLD（5）次 skip 后强制执行一次精确计数，防止估算长期失准
 * - L1 lock：同一 session 同时只允许一个压缩任务在跑，避免并发重复压缩
 *
 * 骨架版：内存 LRU（上限 20），与 {@link SessionRegistry} 独立（L2 画布状态归 SessionRegistry）。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
public class OffloadStateManager {

    /**
     * 连续快速跳过多少次后强制执行精确计数（对齐 QUICK-SKIP：连续 5 次强制精确计数）
     */
    public static final int QUICK_SKIP_THRESHOLD = 5;

    /**
     * fast-path heuristic 安全边界：估算值低于该比例直接跳过
     */
    public static final double FAST_EST_SAFETY_MARGIN = 0.85;

    /**
     * LRU 上限
     */
    private static final int MAX_SESSIONS = 20;

    /** sessionId → L3 会话状态映射（LRU，最多 {@link #MAX_SESSIONS} 个） */
    private final Map<String, L3SessionState> states = new LinkedHashMap<>(32, 0.75f, true);

    /**
     * 获取（或创建）指定 session 的 L3 压缩状态。
     *
     * @param sessionId 会话隔离键，空串或 null 时返回 null
     * @return L3 会话状态；sessionId 为空时返回 null
     */
    public synchronized L3SessionState getOrCreate(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return null;
        }
        L3SessionState state = states.get(sessionId);
        if (state == null) {
            state = new L3SessionState();
            states.put(sessionId, state);
            evictIfNeeded();
            log.info("[OffloadStateManager] 新建 L3 状态 sessionId={} total={}", sessionId, states.size());
        }
        return state;
    }

    /**
     * 移除指定 session 的状态（会话结束清理）。
     *
     * @param sessionId 会话隔离键，可为 null
     */
    public synchronized void remove(String sessionId) {
        if (sessionId != null) {
            states.remove(sessionId);
        }
    }

    private void evictIfNeeded() {
        while (states.size() > MAX_SESSIONS) {
            String eldest = states.entrySet().iterator().next().getKey();
            states.remove(eldest);
            log.info("[OffloadStateManager] LRU 淘汰 sessionId={}", eldest);
        }
    }

    /**
     * 每 session 的 L3 压缩状态。
     *
     * @author axuan
     * @since 1.0.0
     */
    public static class L3SessionState {

        /**
         * L1 lock：压缩任务在跑时置 true，防止并发重复压缩
         */
        private final AtomicBoolean l1Locked = new AtomicBoolean(false);

        /**
         * 连续快速跳过计数（QUICK-SKIP）
         */
        private volatile int quickSkipCount;

        /**
         * 上次消息指纹（判断 messages 是否未变）
         */
        private volatile String lastFingerprint;

        /**
         * 上次精确计数结果
         */
        private volatile int lastPreciseTokens = -1;

        /**
         * 上次压缩级别（stall 判断用）
         */
        private volatile String lastLevel;

        /**
         * 停滞计数：连续无进展后 emergency 兜底
         */
        private volatile int stallCount;

        public boolean tryLock() {
            return l1Locked.compareAndSet(false, true);
        }

        public void unlock() {
            l1Locked.set(false);
        }

        public int getQuickSkipCount() {
            return quickSkipCount;
        }

        public void setQuickSkipCount(int quickSkipCount) {
            this.quickSkipCount = quickSkipCount;
        }

        public String getLastFingerprint() {
            return lastFingerprint;
        }

        public void setLastFingerprint(String lastFingerprint) {
            this.lastFingerprint = lastFingerprint;
        }

        public int getLastPreciseTokens() {
            return lastPreciseTokens;
        }

        public void setLastPreciseTokens(int lastPreciseTokens) {
            this.lastPreciseTokens = lastPreciseTokens;
        }

        public String getLastLevel() {
            return lastLevel;
        }

        public void setLastLevel(String lastLevel) {
            this.lastLevel = lastLevel;
        }

        public int getStallCount() {
            return stallCount;
        }

        public void setStallCount(int stallCount) {
            this.stallCount = stallCount;
        }
    }
}