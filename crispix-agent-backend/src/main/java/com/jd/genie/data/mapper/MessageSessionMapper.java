package com.jd.genie.data.mapper;

import com.mybatisflex.core.BaseMapper;
import com.jd.genie.data.entity.MessageSession;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 用户消息段表（每次用户发送消息创建一条记录） 映射层。
 *
 * @author axuan
 */
public interface MessageSessionMapper extends BaseMapper<MessageSession> {

    int addLlmTokens(@Param("sessionId") String sessionId,
                     @Param("inputDelta") int inputDelta,
                     @Param("outputDelta") int outputDelta,
                     @Param("totalDelta") int totalDelta,
                     @Param("updatedAt") LocalDateTime updatedAt);

    int saveContextBreakdown(@Param("sessionId") String sessionId,
                             @Param("breakdownJson") String breakdownJson,
                             @Param("updatedAt") LocalDateTime updatedAt);

    int markRunStarted(@Param("sessionId") String sessionId,
                       @Param("requestId") String requestId,
                       @Param("runStatus") String runStatus,
                       @Param("updatedAt") LocalDateTime updatedAt);

    int markRunFinished(@Param("sessionId") String sessionId,
                        @Param("runStatus") String runStatus,
                        @Param("completedAt") LocalDateTime completedAt,
                        @Param("updatedAt") LocalDateTime updatedAt);
}
