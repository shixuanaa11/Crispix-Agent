-- 2026-12-05: 补齐 message_session 运行态字段与缺失表（幂等迁移脚本）
-- 解决线上库缺少 request_id / run_status / completed_at 及 agent_stream_event 等表导致的 50000 异常

-- 1. message_session 新增运行态字段（若已存在请跳过对应 ALTER）
ALTER TABLE message_session
    ADD COLUMN request_id   varchar(128) null comment 'AgentRequest.requestId / traceId' AFTER agent_type,
    ADD COLUMN run_status   varchar(16)  not null default 'COMPLETED' comment 'RUNNING|COMPLETED|FAILED' AFTER request_id,
    ADD COLUMN completed_at datetime     null comment '运行结束时间' AFTER run_status;

CREATE INDEX idx_message_session_run_status
    ON message_session (conversation_id, run_status);

-- 2. Agent SSE 流式事件回放表
CREATE TABLE IF NOT EXISTS agent_stream_event
(
    id           bigint auto_increment primary key,
    session_id   varchar(64)  not null comment 'message_session.session_id',
    request_id   varchar(128) not null comment 'AgentRequest.requestId',
    seq          int          not null comment '单 session 内单调递增序号',
    payload_json mediumtext   not null comment 'GptProcessResult JSON',
    created_at   datetime     not null default CURRENT_TIMESTAMP,
    constraint uk_agent_stream_session_seq unique (session_id, seq),
    key idx_agent_stream_request (request_id),
    key idx_agent_stream_session_created (session_id, created_at)
) comment 'Agent SSE 流式事件回放日志' collate = utf8mb4_unicode_ci;

-- 3. 会话任务进度快照
CREATE TABLE IF NOT EXISTS conversation_task_state
(
    conversation_id varchar(64)                           not null comment '所属会话 ID'
        primary key,
    task_state      mediumtext                            not null comment '任务进度文本（通常为 Mermaid 图）',
    updated_at      datetime(3) default CURRENT_TIMESTAMP(3) not null on update CURRENT_TIMESTAMP(3) comment '最后更新时间'
) comment '会话任务进度快照' collate = utf8mb4_unicode_ci;

-- 4. 会话工具结果摘要
CREATE TABLE IF NOT EXISTS conversation_tool_summary
(
    id               bigint auto_increment comment '自增主键'
        primary key,
    conversation_id  varchar(64)                           not null comment '所属会话 ID',
    node_id          varchar(64)                           not null comment '工具调用节点 ID',
    tool_name        varchar(128) default ''               not null comment '工具名称',
    summary          varchar(512)                          not null comment 'LLM 摘要或截断预览',
    score            tinyint                               null comment '可替代性评分 1-10',
    status           varchar(16)  default 'pending'        not null comment 'pending / summarized',
    created_at       datetime(3) default CURRENT_TIMESTAMP(3) not null comment '创建时间',
    updated_at       datetime(3) default CURRENT_TIMESTAMP(3) not null on update CURRENT_TIMESTAMP(3) comment '最后更新时间',
    constraint uk_conv_node unique (conversation_id, node_id),
    key idx_conv_updated (conversation_id, updated_at desc)
) comment '会话工具结果摘要' collate = utf8mb4_unicode_ci;

-- 5. 提示词模板表
CREATE TABLE IF NOT EXISTS prompt_template
(
    `id`              BIGINT       NOT NULL AUTO_INCREMENT COMMENT '唯一主键',
    `title`           VARCHAR(200) NOT NULL COMMENT '模板标题',
    `type`            VARCHAR(50)  NOT NULL COMMENT '模板类型（如：人物、风景、产品、海报等）',
    `description`     TEXT COMMENT '模板详细描述与适用场景',
    `prompt`          TEXT         NOT NULL COMMENT '提示词（支持中英文混合）',
    `image_model`     VARCHAR(50) COMMENT '图片模型（如：seeddream4.0, nano-banana）',
    `model_type`      VARCHAR(20)  NOT NULL COMMENT '模型类型：txt2img（文生图）, img2img（图生图）',
    `resolution`      VARCHAR(20) COMMENT '默认分辨率（如：1080p, 2K, 4K, 760p）',
    `reference_image` VARCHAR(500) COMMENT '参考图URL（图生图模板使用，文生图模板为空）',
    `result_image`    VARCHAR(500) COMMENT '结果示例图URL',
    `additional_info` TEXT COMMENT '附带信息：补充说明、参数设置、使用技巧等',
    `is_delete`       TINYINT      DEFAULT 0 COMMENT '是否删除：0-正常，1-删除',
    `sort_weight`     INT          DEFAULT 0 COMMENT '排序权重（越大越靠前）',
    `created_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_at`      DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    INDEX `idx_type` (`type`),
    INDEX `idx_image_model` (`image_model`),
    INDEX `idx_model_type` (`model_type`),
    INDEX `idx_is_delete_weight` (`is_delete`, `sort_weight` DESC),
    INDEX `idx_created` (`created_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='提示词模板表';
