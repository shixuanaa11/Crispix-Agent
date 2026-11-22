package com.jd.genie.agent.stream;

import com.alibaba.fastjson.JSON;
import com.jd.genie.data.Service.AgentStreamEventService;
import com.jd.genie.model.response.GptProcessResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Agent SSE 流式事件追加器，负责单 session 内序号分配与回放表写入。
 *
 * <p>实时 SSE 与 Poll 回放共用同一 {@link GptProcessResult} 结构，前端 reducer 无需双实现。</p>
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Component
public class AgentStreamEventAppender {

    /** 进程内 seq 计数器，key 为 message_session.session_id */
    private final ConcurrentHashMap<String, AtomicInteger> seqBySession = new ConcurrentHashMap<>();

    @Autowired
    private AgentStreamEventService agentStreamEventService;

    /**
     * 清除 session 的内存序号，防止 completed 后 seq 泄漏占用。
     *
     * @param sessionId 消息段 ID，可为 null（忽略）
     */
    public void resetSessionSeq(String sessionId) {
        if (sessionId != null) {
            seqBySession.remove(sessionId);
        }
    }

    /**
     * 追加一条 SSE 载荷到回放表，并将 seq 写入 {@code resultMap.seq}。
     *
     * <p>写入失败仅打日志，不阻断 SSE 主链路。</p>
     *
     * @param sessionId 消息段 ID
     * @param requestId Agent 请求 ID（traceId）
     * @param payload   待持久化的 SSE 包，可为 null
     * @return 带 seq 的载荷；入参为 null 时原样返回
     */
    public GptProcessResult appendAndTag(String sessionId, String requestId, GptProcessResult payload) {
        if (sessionId == null || requestId == null || payload == null) {
            return payload;
        }
        int seq = nextSeq(sessionId);
        payload = withSeq(payload, seq);
        try {
            agentStreamEventService.append(sessionId, requestId, seq, JSON.toJSONString(payload));
        } catch (Exception e) {
            log.warn("[AgentStream] append failed sessionId={} seq={}: {}", sessionId, seq, e.getMessage());
        }
        return payload;
    }

    /**
     * 构建并持久化 {@code turn_started} 首包，供前端立即展示「思考中」。
     *
     * @param sessionId 消息段 ID
     * @param requestId Agent 请求 ID
     * @return 已写入回放表的首包
     */
    public GptProcessResult buildTurnStarted(String sessionId, String requestId) {
        GptProcessResult result = GptProcessResult.builder()
                .status("running")
                .finished(false)
                .responseType("text")
                .reqId(requestId)
                .traceId(requestId)
                .packageType("result")
                .build();
        Map<String, Object> resultMap = new HashMap<>();
        Map<String, Object> eventData = new HashMap<>();
        eventData.put("messageType", "turn_started");
        eventData.put("messageId", sessionId + ":turn_started");
        eventData.put("messageOrder", 1);
        Map<String, Object> inner = new HashMap<>();
        inner.put("messageType", "turn_started");
        inner.put("isFinal", false);
        inner.put("resultMap", Map.of("status", "thinking"));
        eventData.put("resultMap", inner);
        resultMap.put("eventData", eventData);
        result.setResultMap(resultMap);
        return appendAndTag(sessionId, requestId, result);
    }

    private int nextSeq(String sessionId) {
        return seqBySession.computeIfAbsent(sessionId, ignored -> new AtomicInteger(0)).incrementAndGet();
    }

    private GptProcessResult withSeq(GptProcessResult payload, int seq) {
        Map<String, Object> resultMap = payload.getResultMap();
        if (resultMap == null) {
            resultMap = new HashMap<>();
            payload.setResultMap(resultMap);
        }
        resultMap.put("seq", seq);
        return payload;
    }
}
