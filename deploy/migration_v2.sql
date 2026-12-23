-- =============================================================
-- v2.0 企业级升级：阶段 A（权限与组织）及后续阶段所需的表结构
-- 说明：只执行一次；通过存储过程做列存在性判断，可重复执行不报错
-- 执行：docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < migration_v2.sql
-- =============================================================
SET NAMES utf8mb4;

-- ---------- 1. 存量表扩展 ----------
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

CALL add_col('user', 'dept_id', "dept_id BIGINT NULL COMMENT '所属处理组'");
CALL add_col('user', 'nickname', "nickname VARCHAR(64) NULL COMMENT '显示名'");
CALL add_col('user', 'enabled', "enabled TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0停用'");

CALL add_col('ticket', 'group_id', "group_id BIGINT NULL COMMENT '处理组（抢单/数据权限）'");
CALL add_col('ticket', 'sla_policy_id', "sla_policy_id BIGINT NULL COMMENT 'SLA 策略'");
CALL add_col('ticket', 'due_time', "due_time DATETIME NULL COMMENT '解决截止时间'");
CALL add_col('ticket', 'first_response_time', "first_response_time DATETIME NULL COMMENT '首次响应时间'");
CALL add_col('ticket', 'resolved_time', "resolved_time DATETIME NULL COMMENT '解决时间'");
CALL add_col('ticket', 'sla_status', "sla_status TINYINT NOT NULL DEFAULT 0 COMMENT '0正常 1预警 2超时'");
CALL add_col('ticket', 'satisfaction', "satisfaction TINYINT NULL COMMENT '满意度 1~5'");
CALL add_col('ticket', 'satisfaction_tags', "satisfaction_tags VARCHAR(255) NULL COMMENT '评价标签'");
CALL add_col('ticket', 'reopen_count', "reopen_count INT NOT NULL DEFAULT 0 COMMENT '重开次数'");
CALL add_col('ticket', 'source', "source VARCHAR(16) NOT NULL DEFAULT 'WEB' COMMENT '来源 WEB/AI'");
CALL add_col('ticket', 'ai_summary', "ai_summary VARCHAR(500) NULL COMMENT 'AI 摘要'");
CALL add_col('ticket', 'ai_suggested_group', "ai_suggested_group BIGINT NULL COMMENT 'AI 建议处理组'");
CALL add_col('ticket', 'category_confidence', "category_confidence DECIMAL(4,2) NULL COMMENT '分类置信度'");
DROP PROCEDURE IF EXISTS add_col;

-- ---------- 2. 新增表 ----------
CREATE TABLE IF NOT EXISTS department (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  description VARCHAR(255) DEFAULT NULL,
  leader_id BIGINT DEFAULT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_dept_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='处理组/部门';

CREATE TABLE IF NOT EXISTS sys_role (
  code VARCHAR(32) PRIMARY KEY,
  name VARCHAR(32) NOT NULL,
  description VARCHAR(255) DEFAULT NULL,
  sort INT NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色';

CREATE TABLE IF NOT EXISTS sys_permission (
  code VARCHAR(64) PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  module VARCHAR(32) NOT NULL,
  description VARCHAR(255) DEFAULT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限点';

CREATE TABLE IF NOT EXISTS sys_role_permission (
  role_code VARCHAR(32) NOT NULL,
  perm_code VARCHAR(64) NOT NULL,
  PRIMARY KEY (role_code, perm_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色-权限';

CREATE TABLE IF NOT EXISTS audit_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  operator_id BIGINT DEFAULT NULL,
  operator_name VARCHAR(64) DEFAULT NULL,
  action VARCHAR(64) NOT NULL,
  target_type VARCHAR(32) DEFAULT NULL,
  target_id VARCHAR(64) DEFAULT NULL,
  detail VARCHAR(1000) DEFAULT NULL,
  ip VARCHAR(64) DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_audit_time (create_time),
  KEY idx_audit_action (action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审计日志';

CREATE TABLE IF NOT EXISTS notification (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  type VARCHAR(32) NOT NULL,
  title VARCHAR(128) NOT NULL,
  content VARCHAR(500) DEFAULT NULL,
  ref_type VARCHAR(32) DEFAULT NULL,
  ref_id BIGINT DEFAULT NULL,
  read_flag TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_notif_user (user_id, read_flag, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='站内通知';

CREATE TABLE IF NOT EXISTS ticket_comment (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  ticket_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  internal TINYINT NOT NULL DEFAULT 0 COMMENT '1内部备注 仅内部可见',
  content VARCHAR(2000) NOT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_comment_ticket (ticket_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单评论/回复';

CREATE TABLE IF NOT EXISTS ticket_sla_policy (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(64) NOT NULL,
  priority INT NOT NULL COMMENT '优先级 0低 1中 2高 3紧急',
  response_minutes INT NOT NULL,
  resolve_minutes INT NOT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_sla_priority (priority)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='SLA 策略';

CREATE TABLE IF NOT EXISTS chat_session (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  title VARCHAR(128) NOT NULL DEFAULT '新会话',
  deleted TINYINT NOT NULL DEFAULT 0,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_session_user (user_id, deleted, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 会话';

CREATE TABLE IF NOT EXISTS chat_message (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  session_id BIGINT NOT NULL,
  role VARCHAR(16) NOT NULL,
  content MEDIUMTEXT NOT NULL,
  sources_json TEXT DEFAULT NULL,
  feedback TINYINT NOT NULL DEFAULT 0 COMMENT '0无 1有用 2无用',
  model VARCHAR(64) DEFAULT NULL,
  latency_ms INT DEFAULT NULL,
  total_tokens INT DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_msg_session (session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 会话消息';

CREATE TABLE IF NOT EXISTS kb_document (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  doc_name VARCHAR(200) NOT NULL,
  category VARCHAR(64) DEFAULT '未分类',
  status TINYINT NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  version INT NOT NULL DEFAULT 1,
  chunk_count INT NOT NULL DEFAULT 0,
  uploader_id BIGINT DEFAULT NULL,
  content MEDIUMTEXT DEFAULT NULL COMMENT '原始文本（重索引/启用重建用）',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_kb_doc_name (doc_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='知识库文档元数据';

CREATE TABLE IF NOT EXISTS ai_invocation_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  scene VARCHAR(32) NOT NULL,
  model VARCHAR(64) DEFAULT NULL,
  prompt_tokens INT DEFAULT NULL,
  completion_tokens INT DEFAULT NULL,
  total_tokens INT DEFAULT NULL,
  latency_ms INT DEFAULT NULL,
  success TINYINT NOT NULL DEFAULT 1,
  error_msg VARCHAR(500) DEFAULT NULL,
  ref_id VARCHAR(64) DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_ai_scene (scene, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 调用日志';

-- ---------- 3. 存量数据迁移（角色码顺延、工单状态码顺延） ----------
-- v1: 0管理员 1工程师；v2: 0管理员 1主管 2工程师 3普通员工
UPDATE `user` SET role = role + 1 WHERE role = 1;
-- v1: 0待处理 1处理中 2已解决 3已关闭；v2: 0待处理 1处理中 2待验收 3已解决 4已关闭
UPDATE ticket SET status = status + 1 WHERE status >= 2;

-- ---------- 4. 基础数据（幂等） ----------
INSERT IGNORE INTO department (id, name, description) VALUES
 (1, '服务台', '一线受理与派单、SLA 监控'),
 (2, '网络运维组', 'VPN、网络、账号权限类问题'),
 (3, '终端支持组', '电脑、打印机、办公软件类问题');

INSERT IGNORE INTO sys_role (code, name, description, sort) VALUES
 ('ADMIN', '系统管理员', '用户/角色/知识库/SLA/审计/系统配置', 1),
 ('SUPERVISOR', '服务台主管', '全部工单、派单/转派、SLA 监控、统计报表、知识库维护', 2),
 ('ENGINEER', '工程师', '抢单、处理工单、回复与内部备注、AI 助手', 3),
 ('EMPLOYEE', '普通员工', '提交工单、查看自己的工单、验收/评价/重开、AI 问答', 4);

INSERT IGNORE INTO sys_permission (code, name, module, description) VALUES
 ('ticket:create', '提交工单', 'ticket', '创建工单'),
 ('ticket:view:self', '查看本人相关工单', 'ticket', '我创建的/我处理的/我抢到的'),
 ('ticket:view:group', '查看本组工单', 'ticket', '本处理组的工单'),
 ('ticket:view:all', '查看全部工单', 'ticket', '全局数据权限'),
 ('ticket:grab', '抢单', 'ticket', '从抢单池抢本组待处理工单'),
 ('ticket:assign', '指派工单', 'ticket', '指派给工程师或处理组'),
 ('ticket:transfer', '转派工单', 'ticket', '转派给其他工程师/组'),
 ('ticket:resolve', '解决工单', 'ticket', '处理完成提交验收'),
 ('ticket:accept', '验收工单', 'ticket', '报单人验收通过/驳回'),
 ('ticket:reopen', '重开工单', 'ticket', '已解决/已关闭工单重开'),
 ('ticket:close', '关闭工单', 'ticket', '关闭已解决工单'),
 ('ticket:comment', '发表回复', 'ticket', '公开回复'),
 ('ticket:comment:internal', '内部备注', 'ticket', '仅内部人员可见的备注'),
 ('ticket:update', '编辑工单', 'ticket', '修改标题/描述/优先级'),
 ('kb:view', '查看知识库', 'kb', '查看文档列表与使用 RAG'),
 ('kb:manage', '管理知识库', 'kb', '上传/启停/重索引/删除文档'),
 ('stats:view', '查看统计', 'stats', '统计看板'),
 ('user:manage', '用户与部门管理', 'admin', '用户、部门、启停'),
 ('role:manage', '角色权限管理', 'admin', '角色权限点配置'),
 ('sla:manage', 'SLA 策略管理', 'admin', 'SLA 策略维护'),
 ('audit:view', '查看审计日志', 'admin', '关键操作审计'),
 ('notification:self', '通知中心', 'notification', '本人通知'),
 ('chat:use', 'AI 助手', 'ai', 'AI 对话与工单 AI 面板');

-- ADMIN：全部权限
INSERT IGNORE INTO sys_role_permission (role_code, perm_code)
SELECT 'ADMIN', code FROM sys_permission;

-- SUPERVISOR
INSERT IGNORE INTO sys_role_permission (role_code, perm_code) VALUES
 ('SUPERVISOR','ticket:create'),('SUPERVISOR','ticket:view:self'),('SUPERVISOR','ticket:view:group'),('SUPERVISOR','ticket:view:all'),
 ('SUPERVISOR','ticket:assign'),('SUPERVISOR','ticket:transfer'),('SUPERVISOR','ticket:resolve'),('SUPERVISOR','ticket:reopen'),
 ('SUPERVISOR','ticket:close'),('SUPERVISOR','ticket:comment'),('SUPERVISOR','ticket:comment:internal'),('SUPERVISOR','ticket:update'),
 ('SUPERVISOR','kb:view'),('SUPERVISOR','kb:manage'),('SUPERVISOR','stats:view'),('SUPERVISOR','sla:manage'),
 ('SUPERVISOR','audit:view'),('SUPERVISOR','notification:self'),('SUPERVISOR','chat:use');

-- ENGINEER
INSERT IGNORE INTO sys_role_permission (role_code, perm_code) VALUES
 ('ENGINEER','ticket:create'),('ENGINEER','ticket:view:self'),('ENGINEER','ticket:view:group'),('ENGINEER','ticket:grab'),
 ('ENGINEER','ticket:resolve'),('ENGINEER','ticket:comment'),('ENGINEER','ticket:comment:internal'),
 ('ENGINEER','kb:view'),('ENGINEER','notification:self'),('ENGINEER','chat:use');

-- EMPLOYEE
INSERT IGNORE INTO sys_role_permission (role_code, perm_code) VALUES
 ('EMPLOYEE','ticket:create'),('EMPLOYEE','ticket:view:self'),('EMPLOYEE','ticket:accept'),('EMPLOYEE','ticket:reopen'),
 ('EMPLOYEE','ticket:close'),('EMPLOYEE','ticket:comment'),('EMPLOYEE','kb:view'),('EMPLOYEE','notification:self'),('EMPLOYEE','chat:use');

-- SLA 策略（按优先级）
INSERT INTO ticket_sla_policy (name, priority, response_minutes, resolve_minutes, enabled)
SELECT * FROM (SELECT '低优先级 SLA' n, 0 p, 240 r, 2880 s, 1 e
  UNION ALL SELECT '中优先级 SLA', 1, 120, 1440, 1
  UNION ALL SELECT '高优先级 SLA', 2, 30, 480, 1
  UNION ALL SELECT '紧急 SLA', 3, 15, 240, 1) t
WHERE NOT EXISTS (SELECT 1 FROM ticket_sla_policy LIMIT 1);

-- 存量用户默认处理组：工程师进网络运维组，其余进服务台
UPDATE `user` SET dept_id = 2 WHERE role = 2 AND dept_id IS NULL;
UPDATE `user` SET dept_id = 1 WHERE role IN (0, 1) AND dept_id IS NULL;

-- ---------- 5. 增量结构修正（可重复执行） ----------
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
CALL add_col('kb_document', 'content', "content MEDIUMTEXT NULL COMMENT '原始文本（重索引/启用重建用）'");
DROP PROCEDURE IF EXISTS add_col;

-- v2 允许驳回/重开后再解决，取消 (ticket_id, operation) 唯一约束，改为普通索引
DROP PROCEDURE IF EXISTS drop_idx;
DELIMITER $$
CREATE PROCEDURE drop_idx(IN tbl VARCHAR(64), IN idx VARCHAR(64))
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND INDEX_NAME = idx) THEN
    SET @s = CONCAT('ALTER TABLE `', tbl, '` DROP INDEX `', idx, '`');
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$
DELIMITER ;
CALL drop_idx('ticket_operation_log', 'uk_ticket_operation');
DROP PROCEDURE IF EXISTS drop_idx;

SET @idx_exists = (SELECT COUNT(*) FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'ticket_operation_log' AND INDEX_NAME = 'idx_op_ticket');
SET @sql = IF(@idx_exists = 0, 'ALTER TABLE ticket_operation_log ADD INDEX idx_op_ticket (ticket_id, create_time)', 'SELECT 1');
PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
