package com.jd.genie.data.Service;

import com.jd.genie.data.entity.ChatMessage;
import com.jd.genie.data.vo.AppDetailVo;
import com.jd.genie.data.vo.MessageDetailVo;
import com.mybatisflex.core.service.IService;

import java.util.List;


/**
 * 物理表 {@code message} 服务层。
 *
 * @author axuan
 */
public interface ChatMessageService extends IService<ChatMessage> {

    /**
     * 根据 conversationId 查询该项目下的所有消息（带载荷，扁平列表）
     *
     * @param conversationId 会话ID（项目ID）
     * @return 消息详情列表
     */
    List<MessageDetailVo> queryByConversationId(String conversationId);

    /**
     * 根据 conversationId 查询该项目下的消息段（message_session）列表。
     * 每段内 messages 为该 session 的 agent 消息（MessageDetailVo，包含对应 payload）。
     * 用于 /app/detail（按“消息段”回放）。
     */
    List<AppDetailVo.MessageSegments> querySegmentsByConversationId(String conversationId);

    /**
     * 根据 sessionId 查询一段对话的所有消息（带载荷）
     */
    List<MessageDetailVo> queryBySessionId(String sessionId);

    /**
     * 根据 messageId 查询单条消息详情（带载荷）
     */
    MessageDetailVo queryByMessageId(String messageId);

}
