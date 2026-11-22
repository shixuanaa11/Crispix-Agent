package com.jd.genie.model.response;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

/**
 * Agent SSE 流式事件 Poll 响应体，供断线续看接口返回。
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentStreamEventsResponse implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 消息段 ID */
    private String sessionId;

    /** 本轮 Agent 请求 ID（traceId） */
    private String requestId;

    /**
     * 运行态：RUNNING-执行中；COMPLETED-已完成；FAILED-失败
     */
    private String runStatus;

    /** 当前回放表最大 seq，Poll 时作为下次 sinceSeq 基准 */
    private int latestSeq;

    /** 与实时 SSE 相同结构的增量事件列表 */
    private List<GptProcessResult> events;
}
