-- Agent SSE 断线续看：message_session 运行态 + 流式事件回放表
-- 执行前请备份；已有 message_session 行默认 run_status=COMPLETED

ALTER TABLE message_session
    ADD COLUMN request_id   VARCHAR(128) NULL COMMENT 'AgentRequest.requestId / traceId' AFTER agent_type,
    ADD COLUMN run_status   VARCHAR(16)  NOT NULL DEFAULT 'COMPLETED' COMMENT 'RUNNING|COMPLETED|FAILED' AFTER request_id,
    ADD COLUMN completed_at DATETIME     NULL COMMENT '运行结束时间' AFTER run_status;

CREATE INDEX idx_message_session_run_status ON message_session (conversation_id, run_status);

CREATE TABLE agent_stream_event
(
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id   VARCHAR(64)  NOT NULL COMMENT 'message_session.session_id',
    request_id   VARCHAR(128) NOT NULL COMMENT 'AgentRequest.requestId',
    seq          INT          NOT NULL COMMENT '单 session 内单调递增序号',
    payload_json MEDIUMTEXT   NOT NULL COMMENT 'GptProcessResult JSON',
    created_at   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_agent_stream_session_seq UNIQUE (session_id, seq),
    KEY idx_agent_stream_request (request_id),
    KEY idx_agent_stream_session_created (session_id, created_at)
) COMMENT 'Agent SSE 流式事件回放日志（断线续看）' COLLATE = utf8mb4_unicode_ci;
