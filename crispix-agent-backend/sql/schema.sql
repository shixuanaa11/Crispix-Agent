-- =====================================================================
-- Crispix Agent — Unified MySQL Schema (Single Source of Truth)
-- Includes: Agent, Memory/Checkpoint, Skills, Image Tools, Auth/Member
-- =====================================================================
-- Crispix Agent MySQL 全量建表（本地开发）
-- 新库一次性执行本文件；生产环境见 sql/deploy/create_table.sql
-- 记忆体系：conversation_checkpoint = hydrate 真源；message_* = 产品 UI

CREATE TABLE if not exists prompt_template (
                                 `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '唯一主键',
                                 `title` VARCHAR(200) NOT NULL COMMENT '模板标题',
                                 `type` VARCHAR(50) NOT NULL COMMENT '模板类型（如：人物、风景、产品、海报等）',
                                 `description` TEXT COMMENT '模板详细描述与适用场景',
                                 `prompt` TEXT NOT NULL COMMENT '提示词（支持中英文混合）',
    -- 模型相关字段
                                 `image_model` VARCHAR(50) COMMENT '图片模型（如：seeddream4.0, nano-banana）',
                                 `model_type` VARCHAR(20) NOT NULL COMMENT '模型类型：txt2img（文生图）, img2img（图生图）',
                                 `resolution` VARCHAR(20) COMMENT '默认分辨率（如：1080p, 2K, 4K, 760p）',
    -- 图片相关字段
                                 `reference_image` VARCHAR(500) COMMENT '参考图URL（图生图模板使用，文生图模板为空）',
                                 `result_image` VARCHAR(500) COMMENT '结果示例图URL',
    -- 新增：附带信息和注意事项
                                 `additional_info` TEXT COMMENT '附带信息：补充说明、参数设置、使用技巧等',
    -- 状态管理
                                 `is_delete` TINYINT DEFAULT 0 COMMENT '是否删除：0-正常，1-删除',
                                 `sort_weight` INT DEFAULT 0 COMMENT '排序权重（越大越靠前）',
    -- 时间戳
                                 `created_at` DATETIME DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
                                 `updated_at` DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
                                 PRIMARY KEY (`id`),
                                 INDEX `idx_type` (`type`),
                                 INDEX `idx_image_model` (`image_model`),
                                 INDEX `idx_model_type` (`model_type`),
                                 INDEX `idx_is_delete_weight` (`is_delete`, `sort_weight` DESC),
                                 INDEX `idx_created` (`created_at` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='提示词模板表';

create table if not exists picture
(
    id            bigint auto_increment comment 'id'
        primary key,
    url           varchar(512)                       not null comment '图片 url',
    name          varchar(128)                       not null comment '图片名称',
    picSize       bigint                             null comment '图片体积',
    picWidth      int                                null comment '图片宽度',
    picHeight     int                                null comment '图片高度',
    picScale      double                             null comment '图片宽高比例',
    picFormat     varchar(32)                        null comment '图片格式',
    userId        bigint                             not null comment '创建用户 id',
    createTime    datetime default CURRENT_TIMESTAMP not null comment '创建时间',
    updateTime    datetime default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '更新时间',
    picColor      varchar(16)                        null comment '图片主色调',
    isDelete      tinyint  default 0                 not null comment '是否删除'
)
    comment '图片' collate = utf8mb4_unicode_ci;

create index idx_name on picture (name);
create index idx_userId on picture (userId);

-- 会话主表
create table if not exists conversation
(
    conversation_id varchar(64)                            not null comment '会话ID，使用UUID或类似机制生成，主键'
        primary key,
    user_id         varchar(128)                           not null comment '用户唯一标识 (如 ERP)',
    title           varchar(255) default '新对话'          not null comment '会话标题，可由首轮对话生成',
    initial_query   text                                   null comment '用户初始提问内容',
    initial_images  json                                   null comment '用户上传图片列表（JSON数组：URL或对象）',
    initial_deepthink int        default 0                 not null comment '用户初始模式：0-react 1-plan',
    initial_tool_ids json                                  null comment '创建项目时勾选的工具 ID 列表 JSON',
    initial_skill   json                                   null comment '创建项目时勾选的 skill_key 列表 JSON',
    agent_id        varchar(128)                           null comment '本次会话绑定的主Agent ID',
    input_tokens    int      default 0                 not null comment '项目会话累计 LLM 输入 token',
    output_tokens   int      default 0                 not null comment '累计输出 token',
    total_tokens    int      default 0                 not null comment '累计总 token',
    context_usage_percent decimal(5, 2)                  null comment '上下文占用百分比快照 0-100，列表页概览',
    created_at      datetime     default CURRENT_TIMESTAMP not null comment '创建时间',
    updated_at      datetime     default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '最后更新时间',
    isDelete        tinyint      default 0                 not null comment '是否删除: 0-未删除, 1-已删除'
)
    comment '用户对话会话表' collate = utf8mb4_unicode_ci;

create index idx_created_at
    on conversation (created_at);

create index idx_user_id
    on conversation (user_id);

-- 用户消息段表（与实体 MessageSession / 表 message_session 一致）
create table if not exists message_session
(
    session_id      varchar(64)                        not null comment '消息段ID，使用UUID生成，主键'
        primary key,
    conversation_id varchar(64)                        not null comment '所属会话ID，关联 conversation',
    user_id         varchar(128)                       not null comment '用户唯一标识 (如 ERP)',
    user_query      text                               null comment '用户发送的消息内容',
    attachments     json                               null comment '附件 fileId 等 JSON',
    skill           varchar(512)                       null comment '本条消息勾选的 skill key JSON 数组',
    agent_type      tinyint  default 3                 not null comment '使用的Agent类型: 3-PLAN_SOLVE, 5-REACT',
    request_id      varchar(128)                       null comment 'AgentRequest.requestId / traceId',
    run_status      varchar(16)                        not null default 'COMPLETED' comment 'RUNNING|COMPLETED|FAILED',
    completed_at    datetime                           null comment '运行结束时间',
    input_tokens    int      default 0                 not null comment '本消息段累计 LLM 输入 token',
    output_tokens   int      default 0                 not null comment '本消息段累计输出 token',
    total_tokens    int      default 0                 not null comment '本消息段累计总 token',
    context_breakdown_json mediumtext                   null comment '轮次上下文窗口快照（ContextBreakdown JSON）',
    created_at      datetime default CURRENT_TIMESTAMP not null comment '创建时间',
    updated_at      datetime default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '最后更新时间',
    isDelete        tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除'
)
    comment '用户消息段表（每次用户发送消息创建一条记录）' collate = utf8mb4_unicode_ci;

create index idx_conversation_id
    on message_session (conversation_id);

create index idx_user_id
    on message_session (user_id);

create index idx_created_at
    on message_session (created_at);

create index idx_message_session_run_status
    on message_session (conversation_id, run_status);

-- Agent SSE 流式事件回放（断线续看）
create table if not exists agent_stream_event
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

-- 会话消息表（物理表名 message）
create table if not exists `message`
(
    message_id      varchar(64)                        not null comment '每条消息的唯一id，主键'
        primary key,
    conversation_id varchar(64)                        null comment '会话id(项目id)',
    session_id      varchar(64)                        not null comment '每一段消息的id',
    session_order   int                                not null comment '会话内顺序，从1开始，按SSE增量递增',
    role            varchar(20)                        not null comment '角色 (user, assistant, tool)',
    agent_type      tinyint  default 3                 not null comment '消息所属Agent类型: 3-PLAN_SOLVE, 5-REACT',
    message_type    varchar(50)                        null comment 'SSE消息类型 (plan, task, tool_result, ...)',
    input_tokens    int      default 0                 not null comment 'LLM 输入 token（usage.prompt_tokens）',
    output_tokens   int      default 0                 not null comment 'LLM 输出 token（usage.completion_tokens）',
    total_tokens    int      default 0                 not null comment 'LLM 总 token（usage.total_tokens）',
    isDelete        tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at      datetime default CURRENT_TIMESTAMP not null comment '消息创建时间'
)
    comment '对话消息与Agent思考过程记录表' collate = utf8mb4_unicode_ci;

create index idx_session_order
    on `message` (session_id, session_order);



-- ========== 追加：类型载荷表（按 messageType 切分） ==========
create table if not exists message_plan
(
    id          bigint auto_increment
        primary key,
    session_id  varchar(64)                        not null,
    message_id  varchar(64)                        not null,
    title       varchar(255)                       null,
    stages      json                               null,
    steps       json                               null,
    step_status json                               null,
    notes       json                               null,
    isDelete    tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at  datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment 'plan 消息载荷' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_plan (session_id);

create table if not exists message_plan_thought
(
    id           bigint auto_increment
        primary key,
    session_id   varchar(64)                        not null,
    message_id   varchar(64)                        not null,
    thought_text text                               null,
    isDelete     tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at   datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment 'plan_thought 思考内容' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_plan_thought (session_id);

create table if not exists message_task
(
    id         bigint auto_increment
        primary key,
    session_id varchar(64)                        not null,
    message_id varchar(64)                        not null,
    task_text  text                               null,
    isDelete   tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment 'task 消息载荷' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_task (session_id);

create table if not exists message_task_summary
(
    id             bigint auto_increment
        primary key,
    session_id     varchar(64)                        not null,
    message_id     varchar(64)                        not null,
    task_summary   text                               null,
    file_list_json json                               null comment '文件列表, 结构为 File DTO 数组',
    isDelete       tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at     datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment 'task_summary 消息载荷' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_task_summary (session_id);

create table if not exists message_tool_thought
(
    id           bigint auto_increment
        primary key,
    session_id   varchar(64)                        not null,
    message_id   varchar(64)                        not null,
    thought_text text                               null,
    isDelete     tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    created_at   datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment 'tool_thought 思考内容' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_tool_thought (session_id);
-- 统一工具类载荷表（融合 image/file/image_ocr/prompt_opt_tool/tool_result）
DROP TABLE IF EXISTS `message_tool`;
create table if not exists message_tool
(
    id               bigint auto_increment
        primary key,
    session_id       varchar(64)                        not null,
    message_id       varchar(64)                        not null,
    message_type     varchar(50)                        not null comment 'SSE类型: tool_result/file/image/image_ocr/prompt_opt_tool',
    tool_name        varchar(100)                       null comment '工具名称，如 file_tool/image_editing_tool/image_ocr_agent',
    call_id          varchar(64)                        null comment 'Function Call ID，与 tool_status 对齐',
    tool_type        varchar(50)                        null comment '前端 UI 类型：image/image_ocr/skill/file/prompt_opt_tool/tool_result',
    display_name     varchar(100)                       null comment '用户友好展示名',
    status           varchar(20)                        null default 'success' comment '执行状态：success / failed',
    error_message    text                               null comment '失败时的中转站错误原文',
    tool_param       json                               null comment '工具入参或上下文参数',
    tool_result_text text                               null comment '工具的文本输出，如 ToolResult.toolResult',
    result_map       json                               null comment '原始 resultMap 完整保留（兼容不同工具）',
    image_url        varchar(512)                       null comment '图片链接',
    isDelete         tinyint  default 0                 not null comment '是否删除: 0-未删除, 1-已删除',
    agent_type       tinyint                            null comment '冗余Agent类型，便于按工具检索',
    created_at       datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment '统一工具消息载荷（融合工具返回与文件/图片等）' collate = utf8mb4_unicode_ci;

create index idx_session_type
    on message_tool (session_id, message_type);
create table if not exists message_result
(
    id             bigint auto_increment
        primary key,
    session_id     varchar(64)                        not null,
    message_id     varchar(64)                        not null,
    result_text    text                               null comment '文本结果',
    file_list_json json                               null comment '文件列表',
    created_at     datetime default CURRENT_TIMESTAMP not null,
    constraint uk_message_id
        unique (message_id)
)
    comment '最终结果消息载荷' collate = utf8mb4_unicode_ci;

create index idx_session_id
    on message_result (session_id);


-- ============================================================
-- 记忆体系（v7 · checkpoint 短期 + 产品 UI + 监控）
--
-- hydrate 唯一真源：conversation_checkpoint（Agent 跨轮续聊）
-- 产品历史：message_* 表（仅前端 /app/detail，不参与 hydrate）
-- 长期 Core：PostgreSQL pgvector + 沙箱 FS（不在 MySQL）
-- ============================================================

-- 短期记忆 checkpoint（LangGraph checkpointer 对齐）
create table if not exists conversation_checkpoint
(
    conversation_id   varchar(64)                        not null comment '对话 ID，= appId'
        primary key,
    messages_json     json                               not null comment '序列化 Message[]，不含 ephemeral',
    message_count     int      default 0                 not null comment 'messages_json 条数',
    last_session_id   varchar(64)                        null comment '最近写入的 message_session.session_id',
    turn_count        int      default 0                 not null comment '最近 turnIndex',
    created_at        datetime default CURRENT_TIMESTAMP not null,
    updated_at        datetime default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP
)
    comment 'Agent conversation 级短期记忆 checkpoint' collate = utf8mb4_unicode_ci;

-- 上下文窗口监控时序（ContextWindowMeter）
create table if not exists conversation_context_metric
(
    id                   bigint auto_increment comment '自增主键'
        primary key,
    conversation_id      varchar(64)                        not null comment '会话 ID（= appId）',
    request_id           varchar(64)                        null comment '一次 SSE 请求 ID',
    session_id           varchar(64)                        null comment '消息段 session_id',
    agent_name           varchar(64)                        null comment 'agent 名：planning/executor/react',
    step                 int                                null comment 'think 步序号',
    max_input_tokens     int                                null comment '模型标称最大输入 token',
    effective_max_tokens int                                null comment '有效上限（runtimeBudget）',
    total_tokens         int                                null comment '当前 prompt 总 token',
    ratio                decimal(6, 3)                      null comment 'total / effective_max',
    usage_percent        decimal(5, 2)                      null comment '占用百分比 0-100',
    system_base_tokens   int                                null comment '系统提示 token',
    tool_tokens          int                                null comment '工具 schema token',
    files_tokens         int                                null comment '文件清单 token',
    skill_tokens         int                                null comment '技能注入 token',
    memory_tokens        int                                null comment 'L1-L3 记忆注入 token',
    history_tokens       int                                null comment '对话历史 token',
    breakdown_json       mediumtext                         null comment 'ContextBreakdown 完整 JSON',
    created_at           datetime(3) default CURRENT_TIMESTAMP(3) not null,
    key idx_ccm_conversation_created (conversation_id, created_at),
    key idx_ccm_session (session_id)
)
    comment '上下文窗口用量监控时序表' collate = utf8mb4_unicode_ci;

-- Skill 注册中心（静态定义，全文只存一份）
create table if not exists skill_definition
(
    id                bigint auto_increment comment '主键'
        primary key,
    skill_key         varchar(64)                        not null comment '稳定唯一标识',
    name              varchar(128)                       not null comment '展示名',
    category          varchar(32)                        not null comment 'general / image / ecommerce',
    selectable        tinyint(1) default 0               not null comment '0=基础 skill，1=用户自选',
    enabled           tinyint(1) default 1               not null comment '是否上架',
    brief             varchar(512)                       null comment '一句话描述',
    core_instructions mediumtext                         null comment '注入用精简核心指令',
    full_content      mediumtext                         null comment '完整 SKILL.md',
    base_dir          varchar(512)                       null comment 'reference 附属文件目录',
    version           int      default 1                 not null comment '内容版本，缓存失效用',
    sort_order        int      default 0                 null comment '前端展示排序',
    created_at        datetime(3)                        null,
    updated_at        datetime(3)                        null,
    constraint uk_skill_key unique (skill_key),
    key idx_category_enabled (category, enabled)
)
    comment 'Skill 注册中心' collate = utf8mb4_unicode_ci;

-- Skill 消息载荷（运行期历史，不存 SKILL 全文）
create table if not exists message_skill
(
    id            bigint auto_increment comment '主键'
        primary key,
    session_id    varchar(64)                        not null comment '消息段 ID',
    message_id    varchar(64)                        not null comment '消息 ID',
    message_type  varchar(32)                        not null comment 'skill / skill_injected 等',
    skill_key     varchar(64)                        not null comment 'skill_definition.skill_key',
    skill_version int                                null comment '当时使用的 skill 版本',
    action        varchar(32)                        not null comment 'injected / activated / read_ref',
    skill_param   text                               null comment 'skill_read_tool 入参 JSON',
    skill_ref     varchar(512)                       null comment '引用路径',
    tokens        int                                null comment 'token 估算',
    result_map    text                               null comment 'SSE resultMap 快照 JSON',
    agent_type    int                                null comment '冗余 Agent 类型',
    isDelete      tinyint  default 0                 not null comment '0-未删 1-已删',
    created_at    datetime(3) default CURRENT_TIMESTAMP(3) null,
    key idx_session_message (session_id, message_id),
    key idx_skill_key (skill_key),
    key idx_session_created (session_id, created_at)
)
    comment 'Skill 消息载荷（运行期历史）' collate = utf8mb4_unicode_ci;

-- 任务进度快照（legacy，主链路已走 Core/offload）
create table if not exists conversation_task_state
(
    conversation_id varchar(64)                        not null comment '所属会话 ID'
        primary key,
    task_state      mediumtext                         not null comment '任务进度文本（通常为 Mermaid 图）',
    updated_at      datetime(3) default CURRENT_TIMESTAMP(3) not null on update CURRENT_TIMESTAMP(3) comment '最后更新时间'
)
    comment '会话任务进度快照' collate = utf8mb4_unicode_ci;

-- 工具执行摘要（legacy，主链路已走 offload jsonl）
create table if not exists conversation_tool_summary
(
    id               bigint auto_increment comment '自增主键'
        primary key,
    conversation_id  varchar(64)                        not null comment '所属会话 ID',
    node_id          varchar(64)                        not null comment '工具调用节点 ID',
    tool_name        varchar(128) default ''            not null comment '工具名称',
    summary          varchar(512)                       not null comment 'LLM 摘要或截断预览',
    score            tinyint                            null comment '可替代性评分 1-10',
    status           varchar(16)  default 'pending'     not null comment 'pending / summarized',
    created_at       datetime(3) default CURRENT_TIMESTAMP(3) not null comment '创建时间',
    updated_at       datetime(3) default CURRENT_TIMESTAMP(3) not null on update CURRENT_TIMESTAMP(3) comment '最后更新时间',
    constraint uk_conv_node unique (conversation_id, node_id)
)
    comment '会话工具结果摘要' collate = utf8mb4_unicode_ci;

create index idx_conv_updated
    on conversation_tool_summary (conversation_id, updated_at desc);



-- =====================================================================
-- Image Toolbox, Usage Tracking & Auth/Member Tables
-- =====================================================================

-- auto-generated definition
create table if not exists tool_history
(
    id                bigint auto_increment
        primary key,
    user_id           varchar(128)                       not null comment '用户ID',
    tool_id           varchar(50)                        not null comment '工具ID',
    task_id           varchar(100)                       null comment '任务ID（如果使用异步任务）',
    status            tinyint  default 0                 null comment '状态：0-处理中，1-成功，2-失败',
    error_message     text                               null comment '错误信息（如果失败）',
    input_params      json                               not null comment '输入参数，JSON格式存储（包含fileId数组）',
    output_result     json                               null comment '输出结果，JSON格式存储（包含fileId数组）',
    input_file_count  int      default 0                 null comment '输入文件数量',
    output_file_count int      default 0                 null comment '输出文件数量',
    is_public         tinyint  default 0                 null comment '是否公开：0-否（仅本人），1-是',
    processing_time   int                                null comment '处理耗时（秒）',
    created_at        datetime default CURRENT_TIMESTAMP null comment '创建时间',
    updated_at        datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间'
)
    comment '工具历史记录表';

create index idx_created_at
    on tool_history (created_at);

create index idx_status
    on tool_history (status);

create index idx_task_id
    on tool_history (task_id);

create index idx_tool_id
    on tool_history (tool_id);

create index idx_user_id
    on tool_history (user_id);

create index idx_user_tool
    on tool_history (user_id, tool_id);

-- auto-generated definition
create table if not exists tools
(
    id          varchar(50)                        not null comment '工具ID，如 recraft-crisp-upscale, clarity-upscaler'
        primary key,
    name        varchar(100)                       not null comment '工具名称',
    description text                               null comment '工具描述',
    category    varchar(50)                        null comment '工具分类',
    icon        varchar(100)                       null comment '图标标识',
    status      tinyint  default 1                 null comment '状态：1-启用，0-禁用',
    created_at  datetime default CURRENT_TIMESTAMP null comment '创建时间',
    updated_at  datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间'
)
    comment '工具表';

create index idx_category
    on tools (category);

create index idx_status
    on tools (status);

-- auto-generated definition
create table if not exists usage_record
(
    id              bigint auto_increment
        primary key,
    user_id         varchar(128)                       not null comment '用户ID',
    source_type     tinyint  default 0                 null comment '来源类型：0-工具调用，1-智能体调用（预留）',
    tool_id         varchar(50)                        null comment '工具ID（source_type=0时使用）',
    tool_history_id bigint                             null comment '关联tool_history表的id（source_type=0时使用）',
    conversation_id varchar(64)                        null comment '会话ID（source_type=1时使用，预留）',
    session_id      varchar(64)                        null comment '消息段ID（source_type=1时使用，预留）',
    message_id      varchar(64)                        null comment '消息ID（source_type=1时使用，预留）',
    agent_type      tinyint                            null comment '智能体类型（source_type=1时使用，预留）',
    model_name      varchar(100)                       not null comment '模型名字（工具名称或智能体名称）',
    category        varchar(50)                        not null comment '分类（工具分类或智能体分类）',
    is_success      tinyint  default 0                 null comment '是否成功：0-失败，1-成功',
    usage_count     int      default 1                 null comment '用量（使用次数，默认为1）',
    usage_time      datetime                           not null comment '使用时间',
    error_message   text                               null comment '错误信息（如果失败）',
    processing_time int                                null comment '处理耗时（秒）',
    created_at      datetime default CURRENT_TIMESTAMP null comment '创建时间',
    updated_at      datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间'
)
    comment '统一使用记录表（工具和智能体）';

create index idx_category
    on usage_record (category);

create index idx_is_success
    on usage_record (is_success);

create index idx_model_name
    on usage_record (model_name);

create index idx_source_type
    on usage_record (source_type);

create index idx_tool_history_id
    on usage_record (tool_history_id);

create index idx_tool_id
    on usage_record (tool_id);

create index idx_usage_time
    on usage_record (usage_time);

create index idx_user_id
    on usage_record (user_id);

create index idx_user_source
    on usage_record (user_id, source_type);

-- auto-generated definition
create table if not exists user
(
    user_id         varchar(64)                        not null comment '用户ID，主键'
        primary key,
    phone           varchar(20)                        not null comment '手机号（唯一索引）',
    username        varchar(50)                        null comment '用户名（可选）',
    nickname        varchar(100)                       null comment '昵称',
    avatar          varchar(512)                       null comment '头像URL',
    email           varchar(100)                       null comment '邮箱',
    role            tinyint  default 0                 not null comment '角色：0-普通用户，1-管理员',
    status          tinyint  default 1                 not null comment '状态：0-禁用，1-正常',
    last_login_time datetime                           null comment '最后登录时间',
    last_login_ip   varchar(50)                        null comment '最后登录IP',
    created_at      datetime default CURRENT_TIMESTAMP null comment '创建时间',
    updated_at      datetime default CURRENT_TIMESTAMP null on update CURRENT_TIMESTAMP comment '更新时间',
    is_delete       tinyint  default 0                 null comment '是否删除：0-未删除，1-已删除',
    constraint uk_phone
        unique (phone)
)
    comment '用户表' collate = utf8mb4_unicode_ci;

create index idx_created
    on user (created_at);

create index idx_role
    on user (role);

create index idx_status
    on user (status);

-- auto-generated definition
create table if not exists user_member
(
    id               bigint auto_increment comment '主键'
        primary key,
    user_id          varchar(64)                        not null comment '用户ID，关联 user.user_id',
    member_level     tinyint  default 1                 not null comment '会员等级：1-普通会员，2-高级会员',
    invite_code      varchar(32)                        null comment '激活时使用的邀请码',
    member_expire_at datetime                           null comment '会员到期时间，NULL表示长期有效',
    created_at       datetime default CURRENT_TIMESTAMP not null comment '创建时间',
    updated_at       datetime default CURRENT_TIMESTAMP not null on update CURRENT_TIMESTAMP comment '更新时间',
    constraint uk_user_id
        unique (user_id)
)
    comment '用户会员表' collate = utf8mb4_unicode_ci;

create index idx_invite_code
    on user_member (invite_code);

create index idx_member_expire_at
    on user_member (member_expire_at);

-- auto-generated definition
create table if not exists invite_code
(
    id                   bigint auto_increment
        primary key,
    code                 varchar(32)                        not null comment '邀请码（唯一索引）',
    status               tinyint  default 0                 not null comment '状态：0-未使用，1-已使用',
    used_by_user_id      varchar(64)                        null comment '使用该邀请码的用户ID',
    used_at              datetime                           null comment '使用时间',
    created_by           varchar(64)                        null comment '创建者（管理员ID）',
    created_at           datetime default CURRENT_TIMESTAMP null comment '创建时间',
    expire_at            datetime                           null comment '过期时间（NULL表示永不过期）',
    member_duration_days int                                null comment '激活后会员有效天数，NULL表示永久会员',
    constraint uk_code
        unique (code)
)
    comment '邀请码表' collate = utf8mb4_unicode_ci;

create index idx_created_at
    on invite_code (created_at);

create index idx_status
    on invite_code (status);

create index idx_used_by
    on invite_code (used_by_user_id);



-- auto-generated definition
create table if not exists login_log
(
    id          bigint auto_increment
        primary key,
    user_id     varchar(64)                        null comment '用户ID（登录失败时可能为空）',
    phone       varchar(20)                        null comment '登录手机号',
    login_type  tinyint  default 1                 not null comment '登录方式：1-手机号验证码 2-手机号密码',
    login_ip    varchar(50)                        null comment '登录IP',
    user_agent  varchar(512)                       null comment '用户代理（浏览器信息）',
    device_type varchar(20)                        null comment '设备类型：PC、Mobile、Tablet',
    browser     varchar(50)                        null comment '浏览器',
    os          varchar(50)                        null comment '操作系统',
    status      tinyint  default 1                 not null comment '状态：0-失败，1-成功',
    fail_reason varchar(255)                       null comment '失败原因',
    login_time  datetime default CURRENT_TIMESTAMP null comment '登录时间'
)
    comment '登录日志表' collate = utf8mb4_unicode_ci;

create index idx_login_time
    on login_log (login_time);

create index idx_phone
    on login_log (phone);

create index idx_status
    on login_log (status);

create index idx_user_id
    on login_log (user_id);

