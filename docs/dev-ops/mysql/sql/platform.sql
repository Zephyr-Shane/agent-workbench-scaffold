-- ============================================================
-- 平台持久化表结构：预置账号 / 会话记录 / 自定义模型配置
-- 执行方式：mysql -uroot -p < platform.sql
-- 说明：
--   1. 无注册功能，正式账号由本文件预置（按需自行追加 INSERT）。
--   2. 游客通过 admin/admin 演示登录，其会话统一归属 user_id = 'guest'。
--   3. 自定义模型配置：正式账号落库；游客仅存浏览器 localStorage 不落库。
-- ============================================================

CREATE DATABASE IF NOT EXISTS ai_agent_platform DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ai_agent_platform;

-- 1. 预置账号表
CREATE TABLE IF NOT EXISTS platform_user (
    id            BIGINT       AUTO_INCREMENT PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL COMMENT '登录名',
    password_hash VARCHAR(128) NOT NULL COMMENT 'SHA-256(密码明文) 十六进制小写',
    user_type     VARCHAR(16)  NOT NULL DEFAULT 'official' COMMENT 'guest-游客 | official-正式账号',
    display_name  VARCHAR(64)  NULL COMMENT '显示名',
    created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '平台预置账号';

-- 预置正式账号：user1 / 123456（按需自行增加，注意同步 SHA2 密码）
INSERT IGNORE INTO platform_user (username, password_hash, user_type, display_name)
VALUES ('user1', SHA2('123456', 256), 'official', '正式账号1');

-- 2. 会话记录表（游客统一归属 guest；正式账号归属对应 username）
CREATE TABLE IF NOT EXISTS platform_session (
    session_key        VARCHAR(64)  NOT NULL COMMENT '前端会话 id',
    user_id            VARCHAR(64)  NOT NULL COMMENT '归属用户：guest 或正式账号 username',
    user_type          VARCHAR(16)  NOT NULL COMMENT 'guest | official',
    agent_type         VARCHAR(16)  NOT NULL COMMENT 'drawio | ppt',
    agent_id           VARCHAR(32)  NULL COMMENT '智能体 id',
    backend_session_id VARCHAR(64)  NULL COMMENT 'ADK 后端会话 id',
    title              VARCHAR(256) NULL COMMENT '会话标题',
    messages_json      MEDIUMTEXT   NULL COMMENT '聊天记录 JSON',
    drawio_xml         LONGTEXT     NULL COMMENT 'Draw.io 图表 XML',
    manual_edited_at   BIGINT       NULL COMMENT '画布手动微调时间戳(毫秒)',
    ppt_json           MEDIUMTEXT   NULL COMMENT 'PPT 数据 JSON',
    last_modified      BIGINT       NOT NULL DEFAULT 0 COMMENT '前端最后修改时间戳(毫秒)',
    updated_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (session_key, user_id),
    KEY idx_user_type (user_id, agent_type, last_modified)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '会话记录';

-- 3. 自定义模型配置表（仅正式账号使用）
CREATE TABLE IF NOT EXISTS platform_model_config (
    id               BIGINT       AUTO_INCREMENT PRIMARY KEY,
    user_id          VARCHAR(64)  NOT NULL COMMENT '归属正式账号 username',
    config_key       VARCHAR(64)  NOT NULL COMMENT '前端自定义模型 id',
    name             VARCHAR(64)  NOT NULL COMMENT '模型显示名',
    base_url         VARCHAR(255) NULL,
    api_key          VARCHAR(255) NULL,
    completions_path VARCHAR(128) NULL,
    model            VARCHAR(64)  NULL,
    enabled          TINYINT      NOT NULL DEFAULT 1,
    selected         TINYINT      NOT NULL DEFAULT 0,
    updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uk_user_key (user_id, config_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '正式账号自定义模型配置';

-- 4. ADK 会话表（短期记忆持久化：重启后对话上下文保留）
CREATE TABLE IF NOT EXISTS adk_sessions (
    id               VARCHAR(64)  NOT NULL COMMENT 'ADK sessionId（全局唯一）',
    app_name         VARCHAR(128) NOT NULL COMMENT '应用名（智能体 appName）',
    user_id          VARCHAR(64)  NOT NULL COMMENT 'ADK 会话归属用户',
    state_json       TEXT         NULL COMMENT '会话状态 JSON',
    created_at       BIGINT       NOT NULL COMMENT '创建时间 epoch millis',
    last_update_time BIGINT       NOT NULL COMMENT '最后更新时间 epoch millis',
    PRIMARY KEY (id),
    KEY idx_adk_sessions_user (app_name, user_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'ADK 会话持久化';

-- 5. ADK 事件表（完整对话审计：用户输入/模型文本/工具调用/工具结果，整条 Event JSON 存储）
CREATE TABLE IF NOT EXISTS adk_events (
    id            BIGINT        AUTO_INCREMENT PRIMARY KEY,
    session_id    VARCHAR(64)   NOT NULL COMMENT '所属 ADK 会话 id',
    event_id      VARCHAR(64)   NOT NULL COMMENT 'ADK 事件 id',
    invocation_id VARCHAR(64)   NULL COMMENT '调用轮次 id',
    author        VARCHAR(128)  NULL COMMENT '事件作者 user/model/tool',
    `timestamp`   BIGINT        NOT NULL COMMENT '事件时间戳 epoch millis',
    event_json    MEDIUMTEXT    NOT NULL COMMENT 'ADK Event 完整 JSON',
    UNIQUE KEY uk_adk_events (session_id, event_id),
    KEY idx_adk_events_session (session_id, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'ADK 事件持久化';

-- 6. 会话资产历史表（每次 agent 生成的图表/PPT 快照，支持回看历史资产；asset_type 预留扩展）
CREATE TABLE IF NOT EXISTS platform_asset (
    id           BIGINT       AUTO_INCREMENT PRIMARY KEY,
    session_key  VARCHAR(64)  NOT NULL COMMENT '所属前端会话 key',
    user_id      VARCHAR(64)  NOT NULL COMMENT '归属用户（guest/username）',
    agent_type   VARCHAR(16)  NOT NULL COMMENT 'drawio/ppt',
    asset_type   VARCHAR(32)  NOT NULL COMMENT '资产类型：drawio_xml/ppt_json 等',
    summary      VARCHAR(128) NULL COMMENT '摘要（如 12节点/8连线、页数等）',
    content      MEDIUMTEXT   NOT NULL COMMENT '资产内容（XML/JSON）',
    created_at   BIGINT       NOT NULL COMMENT '创建时间 epoch millis',
    KEY idx_platform_asset_session (user_id, agent_type, session_key, id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '会话资产历史';
