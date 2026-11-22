package com.jd.genie.agent.stream;

import com.alibaba.fastjson.JSON;
import com.jd.genie.agent.stream.enums.AgentSessionRunStatus;
import com.jd.genie.data.Service.AgentStreamEventService;
import com.jd.genie.data.Service.MessageSessionService;
import com.jd.genie.data.entity.AgentStreamEvent;
import com.jd.genie.data.entity.MessageSession;
import com.jd.genie.model.response.AgentStreamEventsResponse;
import com.jd.genie.model.response.GptProcessResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Agent SSE 流式事件回放查询服务，供断线续看 Poll 接口使用。
 *
 * @author axuan
 * @since 1.0.0
 */
@Slf4j
@Service
public class AgentStreamReplayService {

    @Autowired
    private AgentStreamEventService agentStreamEventService;

    @Autowired
    private MessageSessionService messageSessionService;

    /**
     * 按 session 增量拉取 SSE 回放事件。
     *
     * <p>前端进页时 {@code sinceSeq=0} 全量重建；RUNNING 时轮询 {@code sinceSeq=latestSeq}。</p>
     *
     * @param sessionId 消息段 ID，不能为 null
     * @param sinceSeq  已消费的最大序号，小于 0 时按 0 处理
     * @return 回放响应；session 不存在时 {@code runStatus=COMPLETED} 且 events 为空
     */
    public AgentStreamEventsResponse replay(String sessionId, int sinceSeq) {
        MessageSession session = messageSessionService.getById(sessionId);
        if (session == null) {
            return AgentStreamEventsResponse.builder()
                    .sessionId(sessionId)
                    .runStatus(AgentSessionRunStatus.COMPLETED.code())
                    .latestSeq(0)
                    .events(new ArrayList<>())
                    .build();
        }

        List<AgentStreamEvent> rows = agentStreamEventService.listSinceSeq(sessionId, sinceSeq);
        List<GptProcessResult> events = new ArrayList<>(rows.size());
        for (AgentStreamEvent row : rows) {
            try {
                events.add(JSON.parseObject(row.getPayloadJson(), GptProcessResult.class));
            } catch (Exception e) {
                log.warn("[AgentStream] replay parse failed sessionId={} seq={}: {}",
                        sessionId, row.getSeq(), e.getMessage());
            }
        }

        int latestSeq = agentStreamEventService.latestSeq(sessionId);
        String runStatus = session.getRunStatus() != null
                ? session.getRunStatus()
                : AgentSessionRunStatus.COMPLETED.code();

        return AgentStreamEventsResponse.builder()
                .sessionId(sessionId)
                .requestId(session.getRequestId())
                .runStatus(runStatus)
                .latestSeq(latestSeq)
                .events(events)
                .build();
    }
}
