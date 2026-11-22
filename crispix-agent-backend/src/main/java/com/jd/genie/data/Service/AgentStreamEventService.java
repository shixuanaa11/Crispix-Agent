package com.jd.genie.data.Service;

import com.jd.genie.data.entity.AgentStreamEvent;
import com.mybatisflex.core.service.IService;

import java.util.List;

/**
 * Agent SSE 流式事件回放表服务层。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface AgentStreamEventService extends IService<AgentStreamEvent> {

    /**
     * 追加一条回放事件。
     *
     * @param sessionId   消息段 ID
     * @param requestId   Agent 请求 ID
     * @param seq         单 session 内序号
     * @param payloadJson GptProcessResult JSON
     */
    void append(String sessionId, String requestId, int seq, String payloadJson);

    /**
     * 查询序号大于 sinceSeq 的回放事件，按 seq 升序。
     *
     * @param sessionId 消息段 ID
     * @param sinceSeq  已消费的最大序号
     * @return 增量事件列表；无数据时返回空列表
     */
    List<AgentStreamEvent> listSinceSeq(String sessionId, int sinceSeq);

    /**
     * 查询 session 当前最大 seq。
     *
     * @param sessionId 消息段 ID
     * @return 最大 seq；尚无事件时返回 0
     */
    int latestSeq(String sessionId);
}
