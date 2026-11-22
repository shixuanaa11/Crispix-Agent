package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.AgentStreamEvent;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Agent SSE 流式事件回放表映射层。
 *
 * @author axuan
 * @since 1.0.0
 */
public interface AgentStreamEventMapper extends BaseMapper<AgentStreamEvent> {

    /**
     * 查询 seq 大于 sinceSeq 的回放行，按 seq 升序。
     *
     * @param sessionId 消息段 ID
     * @param sinceSeq  已消费的最大序号
     * @return 增量回放行
     */
    List<AgentStreamEvent> listSinceSeq(@Param("sessionId") String sessionId,
                                        @Param("sinceSeq") int sinceSeq);

    /**
     * 查询 session 当前最大 seq。
     *
     * @param sessionId 消息段 ID
     * @return 最大 seq；无记录时返回 null
     */
    Integer selectLatestSeq(@Param("sessionId") String sessionId);
}
