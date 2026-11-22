package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.Conversation;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户对话会话表 映射层。
 *
 * @author axuan
 */
public interface ConversationMapper extends BaseMapper<Conversation> {

    int addLlmTokens(@Param("conversationId") String conversationId,
                     @Param("inputDelta") int inputDelta,
                     @Param("outputDelta") int outputDelta,
                     @Param("totalDelta") int totalDelta,
                     @Param("updatedAt") LocalDateTime updatedAt);

    int updateContextUsagePercent(@Param("conversationId") String conversationId,
                                  @Param("percent") BigDecimal percent,
                                  @Param("updatedAt") LocalDateTime updatedAt);
}
