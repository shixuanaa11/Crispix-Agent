package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.ConversationCheckpoint;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * Agent 短期记忆 checkpoint 表 Mapper（LangGraph checkpointer 对齐）。
 *
 * <p>主键 {@code conversation_id}，与产品 {@code message_*} 表分离。</p>
 */
public interface ConversationCheckpointMapper extends BaseMapper<ConversationCheckpoint> {

    /** 按 conversationId 查询 checkpoint 行。 */
    @Select("SELECT * FROM conversation_checkpoint WHERE conversation_id = #{conversationId}")
    ConversationCheckpoint selectByConversationId(@Param("conversationId") String conversationId);

    /** 物理删除 checkpoint（会话逻辑删除时联动调用）。 */
    @org.apache.ibatis.annotations.Delete("DELETE FROM conversation_checkpoint WHERE conversation_id = #{conversationId}")
    int deleteByConversationId(@Param("conversationId") String conversationId);
}
