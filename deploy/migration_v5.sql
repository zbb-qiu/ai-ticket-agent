-- =============================================================
-- v3.2 服务目录接入审批：目录项绑定审批模板，工单记录审批状态
-- 说明：幂等脚本，可重复执行
-- 执行：docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v5.sql
-- 注意：Compose 首次初始化按 01-init → 02-v2 → 03-v3 → 04-v3.2 审批超时 → 05-v3.2 目录审批 顺序执行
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

CALL add_col('service_catalog', 'approval_template_id', "approval_template_id BIGINT NULL COMMENT '绑定的审批模板ID（bizType=SERVICE_REQUEST），空表示无需审批'");
CALL add_col('ticket', 'approval_status', "approval_status TINYINT NOT NULL DEFAULT 0 COMMENT '服务申请审批状态：0无需审批/已通过 1审批中 2已驳回'");
CALL add_col('ticket', 'approval_instance_id', "approval_instance_id BIGINT NULL COMMENT '关联的审批实例ID'");

DROP PROCEDURE IF EXISTS add_col;
