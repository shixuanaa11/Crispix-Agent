-- ============================================================
-- Crispix Agent 记忆系统 v2 数据库迁移脚本
-- 用途：新增 3 张表 + 废弃标记 conversation_context_memory
-- 执行顺序：从上到下依次执行
-- 回滚方式：见末尾注释
-- ============================================================

-- ------------------------------------------------------------
-- 1. user_persona — 跨会话用户长期偏好（user 级唯一）
-- 替代：ContextMemory.UserPreferences（JSON blob 内嵌，单 conversation 作用域）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS user_persona (
    user_id        VARCHAR(64) NOT NULL,
    image_style    VARCHAR(256)         COMMENT '图片风格偏好，如"现代简约/中国风/赛博朋克"',
    language       VARCHAR(64)          COMMENT '语言偏好，如"zh-CN/回答用中文"',
    output_format  VARCHAR(256)         COMMENT '输出格式偏好，如"优先导出PNG/用表格展示"',
    domain_context TEXT                  COMMENT '用户领域背景，如"电商设计师/品牌方/运营"',
    custom_rules   TEXT                  COMMENT 'JSON 数组，用户自定义泛化规则，如["不要用英文术语","每次先确认方案再动手"]',
    persona_text   TEXT                  COMMENT 'L3 叙事型画像（含 Scene Navigation，由 PersonaGenerator 写入）',
    version        INT          DEFAULT 0,
    updated_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='跨会话用户长期偏好，user 级唯一，新 session 启动时加载注入';

-- ------------------------------------------------------------
-- 2. fact_card — 事实型记忆卡（原样注入，永不压缩，可追溯来源）
-- 替代：ContextMemory.Summary（JSON blob 内嵌，无追溯能力）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS fact_card (
    fact_id         VARCHAR(64) NOT NULL,
    conversation_id VARCHAR(64) NOT NULL,
    type            VARCHAR(32) NOT NULL COMMENT '事实类型：spec(平台规格) / brand(品牌色·字体·logo) / product(产品卖点·参数) / competitor(竞品名·链接·结论) / constraint(必含/禁止元素) / asset(参考图/已产出图引用) / preference(用户长期偏好)',
    fact_key        VARCHAR(256) NOT NULL COMMENT '事实键，如"天猫主图尺寸"/"品牌主色"/"必含卖点"',
    fact_value      TEXT         NOT NULL COMMENT '精确原文，绝不摘要，如"800x800px JPG ≤3MB"/"#E60012 正红"',
    source_ref      VARCHAR(256)          COMMENT '来源 node_id 或事件 seq，可追溯到具体对话轮次',
    pinned          TINYINT(1)   DEFAULT 0 COMMENT '1=强制常驻受保护核心，永不参与压缩',
    version         INT          DEFAULT 0,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (fact_id),
    INDEX idx_fact_conversation (conversation_id),
    INDEX idx_fact_type (type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='事实型记忆卡，原样注入永不压缩，可追溯来源杜绝幻觉';

-- ------------------------------------------------------------
-- 3. agent_file_metadata — Agent 产出文件元数据（file_id 全局唯一）
-- 替代：ContextMemory.artifacts（JSON blob 内嵌，无独立查询能力）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS agent_file_metadata (
    file_id       VARCHAR(64)  NOT NULL,
    session_id    VARCHAR(64)  NOT NULL  COMMENT '所属 session',
    user_id       VARCHAR(64)  NOT NULL  COMMENT '所属用户',
    file_path     VARCHAR(512) NOT NULL  COMMENT '沙箱路径，如 /workspace/output/banner_v3.png',
    cos_key       VARCHAR(512) NOT NULL  COMMENT 'COS 对象存储 key，用于持久化下载',
    file_name     VARCHAR(256)           COMMENT '原始文件名',
    content_type  VARCHAR(128)           COMMENT 'MIME 类型，如 image/png',
    file_size     BIGINT                 COMMENT '字节数',
    version       INT          DEFAULT 1,
    acl           VARCHAR(32)  DEFAULT 'private' COMMENT '权限：private(默认) / shared / public',
    ttl_hours     INT                    COMMENT '过期时间（小时），NULL=不过期',
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (file_id),
    INDEX idx_afm_session (session_id),
    INDEX idx_afm_user (user_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='Agent 产出文件元数据，file_id 全局唯一，支持跨轮次引用';

-- ============================================================
-- 废弃标记（Phase 3 执行，当前阶段仅记录，不执行）
-- ============================================================

-- Phase 3 迁移完成后执行：
-- DROP TABLE IF EXISTS conversation_context_memory;

-- 如需回滚整个迁移：
-- DROP TABLE IF EXISTS user_persona;
-- DROP TABLE IF EXISTS fact_card;
-- DROP TABLE IF EXISTS agent_file_metadata;