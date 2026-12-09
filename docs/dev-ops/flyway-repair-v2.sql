-- ============================================================
-- Flyway V2（run start claim）失败迁移修复
--
-- 背景：
--   MySQL 的 DDL 会自动提交。V2 只执行一条
--     ALTER TABLE run ADD COLUMN start_claimed_at BIGINT NULL;
--   如果执行过程中连接中断/超时，可能出现：
--     a) 列已加上，但 flyway_schema_history 里 success=0
--     b) 列没加上，但 history 里留下 success=0
--   两种情况处理方式不同，不能无脑 delete。
--
-- 用法（先备份！）：
--   推荐用应用账号（.env 里的 DB_USERNAME / DB_PASSWORD）：
--   docker exec -i -e MYSQL_PWD='密码' <mysql容器> \
--     mysql -u'用户名' <database> < flyway-repair-v2.sql
--
--   或使用 root（密码从容器环境读取）：
--   docker exec -i -e MYSQL_PWD='root密码' <mysql容器> \
--     mysql -uroot <database> < flyway-repair-v2.sql
--
-- 执行后重启后端即可。
-- ============================================================

-- 1. 先看当前状态（只读）
SELECT 'V2 history' AS section;
SELECT installed_rank, version, description, script, checksum, success, installed_on
FROM flyway_schema_history
WHERE version = '2';

SELECT 'start_claimed_at column' AS section;
SELECT COUNT(*) AS column_exists
FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND table_name = 'run'
  AND column_name = 'start_claimed_at';

-- 2. 按实际状态修复
DROP PROCEDURE IF EXISTS repair_flyway_v2;

DELIMITER $$
CREATE PROCEDURE repair_flyway_v2()
BEGIN
  DECLARE col_exists INT DEFAULT 0;
  DECLARE hist_rows INT DEFAULT 0;
  DECLARE failed_rows INT DEFAULT 0;
  DECLARE next_rank INT DEFAULT 1;

  SELECT COUNT(*) INTO col_exists
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = 'run'
    AND column_name = 'start_claimed_at';

  SELECT COUNT(*) INTO hist_rows
  FROM flyway_schema_history
  WHERE version = '2';

  SELECT COUNT(*) INTO failed_rows
  FROM flyway_schema_history
  WHERE version = '2' AND success = 0;

  IF col_exists = 0 THEN
    -- 列没加上：删掉失败记录，让 Flyway 下次启动重新执行 V2
    DELETE FROM flyway_schema_history WHERE version = '2' AND success = 0;
    SELECT '列不存在：已删除失败记录，重启后端会重新执行 V2' AS result;

  ELSEIF failed_rows > 0 THEN
    -- 列已加上：把失败记录修正为成功，避免重复 ADD COLUMN
    UPDATE flyway_schema_history SET success = 1 WHERE version = '2' AND success = 0;
    SELECT '列已存在：已把 V2 失败记录标记为成功' AS result;

  ELSEIF hist_rows = 0 THEN
    -- 列存在但 history 没有 V2（少见）：补一条成功记录
    SELECT COALESCE(MAX(installed_rank), 0) + 1 INTO next_rank FROM flyway_schema_history;
    INSERT INTO flyway_schema_history
      (installed_rank, version, description, type, script, checksum,
       installed_by, installed_on, execution_time, success)
    VALUES
      (next_rank, '2', 'run start claim', 'SQL', 'V2__run_start_claim.sql', 846383919,
       'manual-repair', NOW(), 0, 1);
    SELECT '列已存在且无 V2 记录：已补写成功记录' AS result;

  ELSE
    SELECT 'V2 已是成功状态，无需修复' AS result;
  END IF;
END$$
DELIMITER ;

CALL repair_flyway_v2();
DROP PROCEDURE repair_flyway_v2;

-- 3. 修复后确认
SELECT 'after repair' AS section;
SELECT installed_rank, version, description, success
FROM flyway_schema_history
WHERE version = '2';
