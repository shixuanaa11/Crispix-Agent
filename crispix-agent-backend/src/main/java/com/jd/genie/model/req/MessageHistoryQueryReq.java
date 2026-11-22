package com.jd.genie.model.req;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;

/**
 * 消息历史查询请求对象
 *
 * @author axuan
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageHistoryQueryReq implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 会话ID（项目ID），用于查询整个项目的消息
     */
    private String conversationId;

    /**
     * 一段智能体消息的ID，用于查询某一段对话
     */
    private String sessionId;

    /**
     * 具体消息ID，用于查询单条消息详情
     */
    private String messageId;
}

