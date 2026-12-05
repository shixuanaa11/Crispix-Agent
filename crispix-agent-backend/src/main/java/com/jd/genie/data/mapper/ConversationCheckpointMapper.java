package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.ConversationCheckpoint;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/**
 * Agent 短期记忆 checkpoint 表 Mapper（LangGraph checkpointer 对齐）。
 *
 * <p>主键 {@code conversation_id}，与产品 {@code message_*} 表分离。</p>
 */
public interface ConversationCheckpointMapper extends BaseMapper<ConversationCheckpoint> {

    /**
     * 按 conversationId 查询 checkpoint 行。
     * 使用 MyBatis-Flex 内置 {@code selectOneById}，走实体下划线↔驼峰映射，避免原生 {@code @Select("SELECT *")} 映射为空。
     */
    default ConversationCheckpoint selectByConversationId(String conversationId) {
        return selectOneById(conversationId);
    }

    /**
     * 原子 UPSERT（INSERT ... ON DUPLICATE KEY UPDATE），彻底消除并发或读空导致的 PRIMARY 主键冲突。
     */
    @Insert("INSERT INTO conversation_checkpoint "
            + "(conversation_id, messages_json, message_count, last_session_id, turn_count, created_at, updated_at) "
            + "VALUES (#{conversationId}, #{messagesJson}, #{messageCount}, #{lastSessionId}, #{turnCount}, #{createdAt}, #{updatedAt}) "
            + "ON DUPLICATE KEY UPDATE "
            + "messages_json = VALUES(messages_json), "
            + "message_count = VALUES(message_count), "
            + "last_session_id = VALUES(last_session_id), "
            + "turn_count = VALUES(turn_count), "
            + "updated_at = VALUES(updated_at)")
    int upsert(ConversationCheckpoint row);

    /** 物理删除 checkpoint（会话逻辑删除时联动调用）。 */
    @Delete("DELETE FROM conversation_checkpoint WHERE conversation_id = #{conversationId}")
    int deleteByConversationId(@Param("conversationId") String conversationId);
}
