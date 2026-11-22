package com.jd.genie.data.entity;

import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * Agent SSE 流式事件回放行，对应 {@code agent_stream_event} 表。
 *
 * <p>每条记录保存一个 {@link com.jd.genie.model.response.GptProcessResult} JSON，
 * 供断线或刷新后 Poll 重建 UI。</p>
 *
 * @author axuan
 * @since 1.0.0
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table("agent_stream_event")
public class AgentStreamEvent implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id(keyType = KeyType.Auto)
    private Long id;

    /** 消息段 ID，关联 message_session.session_id */
    private String sessionId;

    /** Agent 请求 ID，与 AgentRequest.requestId 一致 */
    private String requestId;

    /** 单 session 内单调递增序号，从 1 开始 */
    private Integer seq;

    /** GptProcessResult 序列化 JSON */
    private String payloadJson;

    private LocalDateTime createdAt;
}
