package com.jd.genie.agent.memory.offload;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * SessionRegistry：per-session {@link CanvasSessionState} 管理器（对齐后端 per-session OffloadStateManager）。
 *
 * <p>骨架版：内存 LRU（上限 20，对齐 v7 §5.5-9 SessionRegistry LRU 20）。
 * P5 灰度起按 userId 控制；本组件只负责状态生命周期，不做 userId 过滤。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionRegistry {

    /**
     * LRU 上限：对齐 v7 SessionRegistry LRU 20
     */
    private static final int MAX_SESSIONS = 20;

    private final Map<String, CanvasSessionState> sessions =
            new LinkedHashMap<>(32, 0.75f, true);

    /**
     * 获取（或创建）指定 session 的画布状态。
     *
     * @param sessionId 会话隔离键，空串或 null 时返回 null
     * @return 画布状态；sessionId 为空时返回 null
     */
    public synchronized CanvasSessionState getOrCreate(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return null;
        }
        CanvasSessionState state = sessions.get(sessionId);
        if (state == null) {
            state = new CanvasSessionState(sessionId);
            sessions.put(sessionId, state);
            evictIfNeeded();
            log.info("[SessionRegistry] 新建画布状态 sessionId={} total={}", sessionId, sessions.size());
        }
        return state;
    }

    /**
     * 获取指定 session 的画布状态（不创建）。
     *
     * @param sessionId 会话隔离键，可为 null
     * @return 画布状态；不存在或 sessionId 为 null 时返回 null
     */
    public synchronized CanvasSessionState get(String sessionId) {
        return sessionId == null ? null : sessions.get(sessionId);
    }

    /**
     * 会话结束：清理状态，释放内存与 L2 锁。
     */
    public synchronized void remove(String sessionId) {
        if (sessionId != null) {
            sessions.remove(sessionId);
            log.info("[SessionRegistry] 清理画布状态 sessionId={} total={}", sessionId, sessions.size());
        }
    }

    private void evictIfNeeded() {
        while (sessions.size() > MAX_SESSIONS) {
            Map.Entry<String, CanvasSessionState> eldest = sessions.entrySet().iterator().next();
            sessions.remove(eldest.getKey());
            log.info("[SessionRegistry] LRU 淘汰 sessionId={}", eldest.getKey());
        }
    }
}