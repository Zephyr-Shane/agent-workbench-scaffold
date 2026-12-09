-- ============================================================
-- P2 平台内核最小闭环
-- 与旧表（platform_session / platform_asset / adk_*）并存，不删除旧表。
-- 所有业务表都带 workspace_id，作为多租户边界。
-- ============================================================

-- 1. 租户
CREATE TABLE IF NOT EXISTS workspace (
    id         VARCHAR(36)  NOT NULL,
    name       VARCHAR(128) NOT NULL,
    owner_id   VARCHAR(64)  NOT NULL,
    plan       VARCHAR(32)  NOT NULL DEFAULT 'free',
    created_at BIGINT       NOT NULL,
    PRIMARY KEY (id),
    KEY idx_workspace_owner (owner_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '租户';

-- 2. Agent 定义（YAML 装配后的元数据）
CREATE TABLE IF NOT EXISTS agent_definition (
    id          VARCHAR(36)  NOT NULL,
    workspace_id VARCHAR(36) NOT NULL,
    agent_type  VARCHAR(32)  NOT NULL,
    version     INT          NOT NULL DEFAULT 1,
    config_hash VARCHAR(64)  NULL,
    config_json MEDIUMTEXT   NULL,
    status      VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at  BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_definition (workspace_id, agent_type, version),
    KEY idx_agent_definition_ws (workspace_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Agent 定义';

-- 3. 会话
CREATE TABLE IF NOT EXISTS conversation (
    id           VARCHAR(36)  NOT NULL,
    workspace_id VARCHAR(36)  NOT NULL,
    agent_id     VARCHAR(64)  NOT NULL,
    title        VARCHAR(256) NULL,
    status       VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    last_turn_at BIGINT       NOT NULL DEFAULT 0,
    created_at   BIGINT       NOT NULL,
    PRIMARY KEY (id),
    KEY idx_conversation_ws (workspace_id, last_turn_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '会话';

-- 4. 轮次
CREATE TABLE IF NOT EXISTS turn (
    id              VARCHAR(36)  NOT NULL,
    conversation_id VARCHAR(36)  NOT NULL,
    workspace_id    VARCHAR(36)  NOT NULL,
    seq             INT          NOT NULL,
    user_input      MEDIUMTEXT   NULL,
    status          VARCHAR(16)  NOT NULL DEFAULT 'RUNNING',
    started_at      BIGINT       NOT NULL,
    ended_at        BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_turn_seq (conversation_id, seq),
    KEY idx_turn_ws (workspace_id, conversation_id, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '轮次';

-- 5. 运行
CREATE TABLE IF NOT EXISTS run (
    id                 VARCHAR(36)  NOT NULL,
    turn_id            VARCHAR(36)  NOT NULL,
    workspace_id       VARCHAR(36)  NOT NULL,
    runtime            VARCHAR(64)  NOT NULL,
    runtime_session_id VARCHAR(128) NULL,
    status             VARCHAR(16)  NOT NULL DEFAULT 'RUNNING',
    error_code         VARCHAR(64)  NULL,
    last_seq           BIGINT       NOT NULL DEFAULT 0,
    started_at         BIGINT       NOT NULL,
    ended_at           BIGINT       NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    KEY idx_run_turn (turn_id),
    KEY idx_run_ws (workspace_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '运行';

-- 6. 事件日志（唯一真相）
CREATE TABLE IF NOT EXISTS agent_event (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    run_id       VARCHAR(36)  NOT NULL,
    workspace_id VARCHAR(36)  NOT NULL,
    seq          BIGINT       NOT NULL,
    type         VARCHAR(64)  NOT NULL,
    payload_json MEDIUMTEXT   NULL,
    created_at   BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_agent_event_seq (run_id, seq),
    KEY idx_agent_event_ws (workspace_id, run_id, seq)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT 'Agent 事件日志';

-- 7. 产物元数据（内容存 CAS blob）
CREATE TABLE IF NOT EXISTS artifact (
    id                 VARCHAR(36) NOT NULL,
    workspace_id       VARCHAR(36) NOT NULL,
    conversation_id    VARCHAR(36) NOT NULL,
    turn_id            VARCHAR(36) NULL,
    type               VARCHAR(64) NOT NULL,
    version            INT         NOT NULL DEFAULT 1,
    parent_artifact_id VARCHAR(36) NULL,
    content_hash       VARCHAR(64) NOT NULL,
    blob_key           VARCHAR(255) NOT NULL,
    size               BIGINT      NOT NULL DEFAULT 0,
    status             VARCHAR(16) NOT NULL DEFAULT 'READY',
    created_at         BIGINT      NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_artifact_version (conversation_id, type, version),
    KEY idx_artifact_ws (workspace_id, conversation_id, type),
    KEY idx_artifact_hash (content_hash)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '产物元数据';

-- 8. 长期记忆（先建表，P5 启用）
CREATE TABLE IF NOT EXISTS memory_item (
    id           VARCHAR(36)  NOT NULL,
    workspace_id VARCHAR(36)  NOT NULL,
    scope        VARCHAR(32)  NOT NULL,
    scope_id     VARCHAR(64)  NULL,
    kind         VARCHAR(32)  NOT NULL,
    content      MEDIUMTEXT   NOT NULL,
    confidence   DOUBLE       NOT NULL DEFAULT 1.0,
    embedding    MEDIUMTEXT   NULL,
    expires_at   BIGINT       NULL,
    created_at   BIGINT       NOT NULL,
    PRIMARY KEY (id),
    KEY idx_memory_scope (workspace_id, scope, scope_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '长期记忆';

-- 9. 配额用量（先建表，P5 启用）
CREATE TABLE IF NOT EXISTS quota_usage (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    workspace_id VARCHAR(36)  NOT NULL,
    user_id      VARCHAR(64)  NOT NULL,
    period       VARCHAR(16)  NOT NULL,
    tokens       BIGINT       NOT NULL DEFAULT 0,
    runs         BIGINT       NOT NULL DEFAULT 0,
    cost         DECIMAL(18, 6) NOT NULL DEFAULT 0,
    updated_at   BIGINT       NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_quota_period (workspace_id, user_id, period)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '配额用量';

-- 10. 审计日志
CREATE TABLE IF NOT EXISTS audit_log (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    workspace_id VARCHAR(36)  NOT NULL,
    actor_id     VARCHAR(64)  NOT NULL,
    action       VARCHAR(64)  NOT NULL,
    resource     VARCHAR(128) NULL,
    detail       MEDIUMTEXT   NULL,
    created_at   BIGINT       NOT NULL,
    PRIMARY KEY (id),
    KEY idx_audit_ws (workspace_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT '审计日志';
