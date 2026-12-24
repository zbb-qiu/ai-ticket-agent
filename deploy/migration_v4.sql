-- =============================================================
-- v3.2 审批超时治理：节点级审批时限 + 超时动作（催办 / 自动通过）
-- 说明：幂等脚本，可重复执行
-- 执行：docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v4.sql
-- 注意：Compose 首次初始化按 01-init → 02-migration_v2 → 03-migration_v3 → 04-migration_v4 顺序执行
-- =============================================================
SET NAMES utf8mb4;

DROP PROCEDURE IF EXISTS add_col;
DELIMITER $$
CREATE PROCEDURE add_col(IN tbl VARCHAR(64), IN col VARCHAR(64), IN ddl VARCHAR(512))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND COLUMN_NAME = col) THEN
    SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD COLUMN ', ddl);
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$
DELIMITER ;

CALL add_col('approval_template_node', 'timeout_minutes', "timeout_minutes INT NULL COMMENT '节点审批时限（分钟），NULL 表示不限时'");
CALL add_col('approval_template_node', 'timeout_action', "timeout_action VARCHAR(16) NOT NULL DEFAULT 'REMIND' COMMENT '超时动作 REMIND 催办 / AUTO_APPROVE 自动通过'");
CALL add_col('approval_task', 'deadline', "deadline DATETIME NULL COMMENT '审批截止时间（创建时按节点时限计算）'");
CALL add_col('approval_task', 'reminded', "reminded TINYINT NOT NULL DEFAULT 0 COMMENT '是否已催办（幂等标记）'");

DROP PROCEDURE IF EXISTS add_col;
