package com.jd.genie.data.mapper;

import com.jd.genie.data.entity.ConversationContextMetric;
import com.mybatisflex.core.BaseMapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 上下文窗口用量监控 Mapper。
 * <p>基础 CRUD（含 {@code insert}）由 {@link BaseMapper} 提供；此处补充按会话查询的便捷方法。
 */
public interface ConversationContextMetricMapper extends BaseMapper<ConversationContextMetric> {

    /**
     * 查询某会话最新一条窗口计量快照（供重进会话页回显当前分层占比）。
     */
    @Select("SELECT * FROM conversation_context_metric WHERE conversation_id = #{conversationId} ORDER BY id DESC LIMIT 1")
    ConversationContextMetric selectLatestByConversationId(@Param("conversationId") String conversationId);

    /**
     * 查询某会话的窗口计量时序（按时间升序），供绘制增长曲线。
     */
    @Select("SELECT * FROM conversation_context_metric WHERE conversation_id = #{conversationId} ORDER BY id ASC")
    List<ConversationContextMetric> selectSeriesByConversationId(@Param("conversationId") String conversationId);
}
