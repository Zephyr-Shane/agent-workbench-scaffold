-- 设备级游客身份引入后，workspace_id 实际长度超过原 VARCHAR(36)。
--
-- 游客 id = `guest_<deviceId>`，workspace = `ws_guest_<deviceId>`：
--   ws_  (3) + guest_ (6) + 32 位 deviceId = 41 字符
-- 原 V1 把 workspace_id 定为 VARCHAR(36)，写入时触发
-- `Data too long for column 'workspace_id'`，内核会话创建直接 500。
--
-- 统一加宽到 VARCHAR(64)，与 user_id 列保持一致（同一批派生标识）。
-- 注意：workspace 表此前用 INSERT IGNORE 写入，超长会被静默截断，
-- 可能残留 id 被截断的孤儿行；它们不影响新数据（主键不同），
-- 但应在各环境自行清理，故此处不做破坏性删除。
ALTER TABLE workspace          MODIFY COLUMN id           VARCHAR(64) NOT NULL;
ALTER TABLE agent_definition   MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE conversation       MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE turn               MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE run                MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE agent_event        MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE artifact           MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE memory_item        MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE quota_usage        MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
ALTER TABLE audit_log          MODIFY COLUMN workspace_id VARCHAR(64) NOT NULL;
