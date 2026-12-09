-- ============================================================
-- Flyway V2 ~ V5 失败迁移批量修复
--
-- 适用报错：
--   Detected failed migration to version 2 (run start claim)
--   Detected failed migration to version 3 (conversation state)
--   Detected failed migration to version 4 (artifact title)
--   Detected failed migration to version 5 (session manual edit)
--
-- 背景：
--   如果数据库是从已有 schema（或 dump）初始化，V2~V5 的列可能已经存在，
--   但 flyway_schema_history 没有对应记录。V1 使用 CREATE TABLE IF NOT EXISTS
--   可以重复执行，V2~V5 是普通 ALTER TABLE，就会报 Duplicate column name，
--   Flyway 随后把该版本记为 success=0。
--
-- 本脚本对每个版本分别判断：
--   1) 列已存在 + 失败记录 -> 标记 success=1
--   2) 列不存在 + 失败记录 -> 删除失败记录，交给 Flyway 重跑
--   3) 列已存在 + 无记录   -> 补写成功记录（checksum 与仓库迁移文件一致）
--   4) 列不存在 + 无记录   -> 不处理，交给 Flyway 正常执行
--
-- 用法（先备份！）：
--   推荐用应用账号（.env 里的 DB_USERNAME / DB_PASSWORD）：
--   docker exec -i -e MYSQL_PWD='密码' <mysql容器> \
--     mysql -u'用户名' <database> < flyway-repair.sql
--
--   或使用 root（密码从容器环境读取）：
--   docker exec -i -e MYSQL_PWD='root密码' <mysql容器> \
--     mysql -uroot <database> < flyway-repair.sql
--
-- 执行后重启后端即可。
-- ============================================================

-- 1. 修复前状态
SELECT 'before repair' AS section;
SELECT installed_rank, version, description, script, checksum, success, installed_on
FROM flyway_schema_history
WHERE version IN ('2', '3', '4', '5')
ORDER BY installed_rank;

-- 2. 批量修复
DROP PROCEDURE IF EXISTS repair_flyway_one;

DELIMITER $$
CREATE PROCEDURE repair_flyway_one(
  IN p_version  VARCHAR(50),
  IN p_desc     VARCHAR(200),
  IN p_script   VARCHAR(1000),
  IN p_checksum INT,
  IN p_table    VARCHAR(64),
  IN p_column   VARCHAR(64),
  IN p_prior_count INT
)
BEGIN
  DECLARE col_exists INT DEFAULT 0;
  DECLARE hist_rows INT DEFAULT 0;
  DECLARE failed_rows INT DEFAULT 0;
  DECLARE prior_ok INT DEFAULT 0;
  DECLARE next_rank INT DEFAULT 1;
  DECLARE msg VARCHAR(255);

  SELECT COUNT(*) INTO col_exists
  FROM information_schema.columns
  WHERE table_schema = DATABASE()
    AND table_name = p_table
    AND column_name = p_column;

  SELECT COUNT(*) INTO hist_rows
  FROM flyway_schema_history
  WHERE version = p_version;

  SELECT COUNT(*) INTO failed_rows
  FROM flyway_schema_history
  WHERE version = p_version AND success = 0;

  IF failed_rows > 0 AND col_exists = 1 THEN
    UPDATE flyway_schema_history SET success = 1
    WHERE version = p_version AND success = 0;
    SET msg = CONCAT('V', p_version, ': 列已存在，失败记录已标记成功');

  ELSEIF failed_rows > 0 AND col_exists = 0 THEN
    DELETE FROM flyway_schema_history
    WHERE version = p_version AND success = 0;
    SET msg = CONCAT('V', p_version, ': 列不存在，已删除失败记录，等待 Flyway 重跑');

  ELSEIF hist_rows = 0 AND col_exists = 1 THEN
    -- 只有更早的版本都已成功时才补写，避免产生 out-of-order
    SELECT COUNT(*) INTO prior_ok
    FROM flyway_schema_history
    WHERE version IN ('2', '3', '4', '5')
      AND CAST(version AS UNSIGNED) < CAST(p_version AS UNSIGNED)
      AND success = 1;

    IF prior_ok >= p_prior_count THEN
      SELECT COALESCE(MAX(installed_rank), 0) + 1 INTO next_rank
      FROM flyway_schema_history;
      INSERT INTO flyway_schema_history
        (installed_rank, version, description, type, script, checksum,
         installed_by, installed_on, execution_time, success)
      VALUES
        (next_rank, p_version, p_desc, 'SQL', p_script, p_checksum,
         'manual-repair', NOW(), 0, 1);
      SET msg = CONCAT('V', p_version, ': 列已存在且无记录，已补写成功记录');
    ELSE
      SET msg = CONCAT('V', p_version, ': 列已存在，但更早版本未成功，暂不补写，交给 Flyway 顺序执行');
    END IF;

  ELSEIF hist_rows = 0 AND col_exists = 0 THEN
    SET msg = CONCAT('V', p_version, ': 列不存在，交由 Flyway 正常执行');

  ELSE
    SET msg = CONCAT('V', p_version, ': 已是成功状态，无需处理');
  END IF;

  SELECT msg AS result;
END$$
DELIMITER ;

CALL repair_flyway_one('2', 'run start claim',      'V2__run_start_claim.sql',      846383919,  'run',              'start_claimed_at',  0);
CALL repair_flyway_one('3', 'conversation state',   'V3__conversation_state.sql',   -254909174, 'conversation',     'state_json',        1);
CALL repair_flyway_one('4', 'artifact title',       'V4__artifact_title.sql',       -1159044752,'artifact',         'title',             2);
CALL repair_flyway_one('5', 'session manual edit',  'V5__session_manual_edit.sql',  804490996,  'platform_session', 'manual_edited_at',  3);

DROP PROCEDURE repair_flyway_one;

-- 3. 修复后状态
SELECT 'after repair' AS section;
SELECT installed_rank, version, description, success
FROM flyway_schema_history
WHERE version IN ('2', '3', '4', '5')
ORDER BY installed_rank;
