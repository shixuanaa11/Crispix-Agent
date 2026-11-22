package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.ConversationTaskState;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 会话任务进度快照 Mapper。
 */
public interface ConversationTaskStateMapper extends BaseMapper<ConversationTaskState> {

    @Select("SELECT * FROM conversation_task_state WHERE conversation_id = #{conversationId} LIMIT 1")
    ConversationTaskState selectByConversationId(@Param("conversationId") String conversationId);
}
