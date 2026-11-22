package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.AgentStreamEventService;
import com.jd.genie.data.entity.AgentStreamEvent;
import com.jd.genie.data.mapper.AgentStreamEventMapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;

@Slf4j
@Service
public class AgentStreamEventServiceImpl extends ServiceImpl<AgentStreamEventMapper, AgentStreamEvent>
        implements AgentStreamEventService {

    @Override
    public void append(String sessionId, String requestId, int seq, String payloadJson) {
        if (sessionId == null || sessionId.isEmpty() || requestId == null || payloadJson == null) {
            return;
        }
        AgentStreamEvent row = AgentStreamEvent.builder()
                .sessionId(sessionId)
                .requestId(requestId)
                .seq(seq)
                .payloadJson(payloadJson)
                .createdAt(LocalDateTime.now())
                .build();
        save(row);
    }

    @Override
    public List<AgentStreamEvent> listSinceSeq(String sessionId, int sinceSeq) {
        if (sessionId == null || sessionId.isEmpty()) {
            return Collections.emptyList();
        }
        List<AgentStreamEvent> rows = getMapper().listSinceSeq(sessionId, Math.max(0, sinceSeq));
        return rows != null ? rows : Collections.emptyList();
    }

    @Override
    public int latestSeq(String sessionId) {
        if (sessionId == null || sessionId.isEmpty()) {
            return 0;
        }
        Integer latest = getMapper().selectLatestSeq(sessionId);
        return latest != null ? latest : 0;
    }
}
