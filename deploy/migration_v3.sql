-- =============================================================
-- v3.0 业务扩展：ITIL 闭环（问题 / 变更 + 审批 / CMDB / 服务目录）
--              + 平台能力（自动化规则 / 值班排班 / 关联合并 / 告警接入 / 知识审核）
-- 说明：幂等脚本，可重复执行；通过存储过程做列/索引存在性判断
-- 执行：docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < migration_v3.sql
-- 注意：Compose 首次初始化时会按 01-init.sql → 02-migration_v2.sql → 03-migration_v3.sql 顺序执行
-- =============================================================
SET NAMES utf8mb4;

-- ---------- 1. 存量表扩展：ticket / kb_document ----------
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

CALL add_col('ticket', 'catalog_id', "catalog_id BIGINT NULL COMMENT '服务目录项ID（动态表单提单）'");
CALL add_col('ticket', 'form_data', "form_data TEXT NULL COMMENT '服务目录动态表单填写值（JSON）'");
CALL add_col('ticket', 'parent_id', "parent_id BIGINT NULL COMMENT '父工单ID（子任务）'");
CALL add_col('ticket', 'merge_into_id', "merge_into_id BIGINT NULL COMMENT '被合并到的工单ID（主单）'");
CALL add_col('ticket', 'alert_key', "alert_key VARCHAR(200) NULL COMMENT '告警去重键 alertname|instance'");

CALL add_col('kb_document', 'review_status', "review_status TINYINT NOT NULL DEFAULT 1 COMMENT '0待审核 1已发布 2已驳回'");
CALL add_col('kb_document', 'source_type', "source_type VARCHAR(32) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/TICKET/PROBLEM'");
CALL add_col('kb_document', 'source_id', "source_id BIGINT NULL COMMENT '来源单据ID'");
CALL add_col('kb_document', 'reviewer_id', "reviewer_id BIGINT NULL COMMENT '审核人ID'");
CALL add_col('kb_document', 'review_remark', "review_remark VARCHAR(500) NULL COMMENT '审核意见'");

DROP PROCEDURE IF EXISTS add_col;

-- ---------- 2. 新增索引（幂等） ----------
DROP PROCEDURE IF EXISTS add_idx;
DELIMITER $$
CREATE PROCEDURE add_idx(IN tbl VARCHAR(64), IN idx VARCHAR(64), IN cols VARCHAR(255))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = tbl AND INDEX_NAME = idx) THEN
    SET @s = CONCAT('ALTER TABLE `', tbl, '` ADD INDEX `', idx, '` (', cols, ')');
    PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$
DELIMITER ;

CALL add_idx('ticket', 'idx_ticket_parent', 'parent_id');
CALL add_idx('ticket', 'idx_ticket_merge', 'merge_into_id');
CALL add_idx('ticket', 'idx_ticket_alert_key', 'alert_key');
CALL add_idx('kb_document', 'idx_kb_review', 'review_status, status');

DROP PROCEDURE IF EXISTS add_idx;

-- ---------- 3. 问题管理（v3.0-B） ----------
CREATE TABLE IF NOT EXISTS problem (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(32) NOT NULL COMMENT '问题编号 PRB-0001',
  title VARCHAR(200) NOT NULL,
  description TEXT NOT NULL,
  priority TINYINT NOT NULL DEFAULT 1 COMMENT '0低 1中 2高 3紧急',
  category VARCHAR(50) DEFAULT NULL,
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0新建 1分析中 2已解决 3已关闭',
  root_cause TEXT DEFAULT NULL COMMENT '根因分析',
  workaround TEXT DEFAULT NULL COMMENT '临时规避方案',
  is_known_error TINYINT NOT NULL DEFAULT 0 COMMENT '是否已知错误',
  assignee_id BIGINT DEFAULT NULL COMMENT '处理人',
  creator_id BIGINT NOT NULL COMMENT '创建人',
  resolved_time DATETIME DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_problem_code (code),
  KEY idx_problem_status (status, create_time),
  KEY idx_problem_assignee (assignee_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问题单（ITIL Problem）';

CREATE TABLE IF NOT EXISTS problem_ticket (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  problem_id BIGINT NOT NULL,
  ticket_id BIGINT NOT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_pt (problem_id, ticket_id),
  KEY idx_pt_ticket (ticket_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='问题-事件工单关联';

-- ---------- 4. 审批引擎（v3.0-C） ----------
CREATE TABLE IF NOT EXISTS approval_template (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  biz_type VARCHAR(32) NOT NULL COMMENT 'CHANGE / SERVICE_REQUEST',
  description VARCHAR(255) DEFAULT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_at_biz (biz_type, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批模板';

CREATE TABLE IF NOT EXISTS approval_template_node (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  template_id BIGINT NOT NULL,
  node_no INT NOT NULL COMMENT '节点序号（串行，从1开始）',
  node_name VARCHAR(64) NOT NULL,
  approver_type VARCHAR(16) NOT NULL COMMENT 'ROLE / USER / LEADER',
  approver_value VARCHAR(64) DEFAULT NULL COMMENT '角色code / 用户id / 空表示申请人组长',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_atn (template_id, node_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批模板节点';

CREATE TABLE IF NOT EXISTS approval_instance (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  template_id BIGINT NOT NULL,
  biz_type VARCHAR(32) NOT NULL,
  biz_id BIGINT NOT NULL,
  title VARCHAR(200) NOT NULL,
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0审批中 1已通过 2已驳回 3已撤回',
  current_node_no INT NOT NULL DEFAULT 1,
  applicant_id BIGINT NOT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_ai_biz (biz_type, biz_id),
  KEY idx_ai_applicant (applicant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批实例';

CREATE TABLE IF NOT EXISTS approval_task (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  instance_id BIGINT NOT NULL,
  node_no INT NOT NULL,
  node_name VARCHAR(64) NOT NULL,
  approver_id BIGINT NOT NULL,
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0待审批 1已同意 2已驳回 3已失效',
  comment VARCHAR(500) DEFAULT NULL,
  handled_time DATETIME DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_task_approver (approver_id, status),
  KEY idx_task_instance (instance_id, node_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批待办任务';

CREATE TABLE IF NOT EXISTS approval_record (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  instance_id BIGINT NOT NULL,
  task_id BIGINT DEFAULT NULL,
  approver_id BIGINT DEFAULT NULL,
  approver_name VARCHAR(64) DEFAULT NULL,
  action VARCHAR(16) NOT NULL COMMENT 'SUBMIT/APPROVE/REJECT/WITHDRAW',
  comment VARCHAR(500) DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_record_instance (instance_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='审批留痕';

-- ---------- 5. 变更管理（v3.0-C） ----------
CREATE TABLE IF NOT EXISTS change_request (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  code VARCHAR(32) NOT NULL COMMENT '变更编号 CHG-0001',
  title VARCHAR(200) NOT NULL,
  description TEXT NOT NULL,
  change_type TINYINT NOT NULL DEFAULT 1 COMMENT '0标准 1普通 2紧急',
  risk_level TINYINT NOT NULL DEFAULT 1 COMMENT '0低 1中 2高',
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0草稿 1待审批 2已批准 3实施中 4已完成 5已驳回 6已取消',
  plan TEXT DEFAULT NULL COMMENT '实施计划',
  rollback_plan TEXT DEFAULT NULL COMMENT '回滚方案',
  window_start DATETIME DEFAULT NULL COMMENT '变更窗口开始',
  window_end DATETIME DEFAULT NULL COMMENT '变更窗口结束',
  applicant_id BIGINT NOT NULL,
  implementer_id BIGINT DEFAULT NULL,
  approval_instance_id BIGINT DEFAULT NULL,
  result_remark VARCHAR(500) DEFAULT NULL,
  finish_time DATETIME DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_change_code (code),
  KEY idx_change_status (status, create_time),
  KEY idx_change_applicant (applicant_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='变更单（ITIL Change）';

-- ---------- 6. CMDB 配置项（v3.0-D） ----------
CREATE TABLE IF NOT EXISTS ci_item (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  ci_code VARCHAR(64) NOT NULL COMMENT '配置项编号 CI-0001',
  name VARCHAR(128) NOT NULL,
  ci_type VARCHAR(16) NOT NULL COMMENT 'SERVER/NETWORK/APP/DB/ENDPOINT/OTHER',
  env TINYINT NOT NULL DEFAULT 0 COMMENT '0生产 1测试 2办公',
  status TINYINT NOT NULL DEFAULT 0 COMMENT '0在用 1维护中 2已下线',
  owner_id BIGINT DEFAULT NULL,
  dept_id BIGINT DEFAULT NULL,
  location VARCHAR(128) DEFAULT NULL,
  ip VARCHAR(64) DEFAULT NULL,
  spec VARCHAR(255) DEFAULT NULL,
  description VARCHAR(500) DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  UNIQUE KEY uk_ci_code (ci_code),
  KEY idx_ci_type (ci_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='CMDB 配置项';

CREATE TABLE IF NOT EXISTS ci_relation (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  source_ci_id BIGINT NOT NULL,
  target_ci_id BIGINT NOT NULL,
  relation_type TINYINT NOT NULL DEFAULT 0 COMMENT '0依赖 1部署于 2连接 3属于',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_ci_rel (source_ci_id, target_ci_id, relation_type),
  KEY idx_ci_rel_target (target_ci_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配置项关系';

CREATE TABLE IF NOT EXISTS ci_link (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  ci_id BIGINT NOT NULL,
  biz_type VARCHAR(16) NOT NULL COMMENT 'TICKET/CHANGE/PROBLEM',
  biz_id BIGINT NOT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_ci_link (ci_id, biz_type, biz_id),
  KEY idx_link_biz (biz_type, biz_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='单据-配置项关联';

-- ---------- 7. 服务目录（v3.0-E） ----------
CREATE TABLE IF NOT EXISTS service_catalog (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  category VARCHAR(32) NOT NULL DEFAULT '其他',
  description VARCHAR(255) DEFAULT NULL,
  form_schema TEXT DEFAULT NULL COMMENT '动态表单字段定义（JSON 数组）',
  default_priority TINYINT NOT NULL DEFAULT 1,
  default_group_id BIGINT DEFAULT NULL,
  enabled TINYINT NOT NULL DEFAULT 1,
  sort INT NOT NULL DEFAULT 0,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_catalog_enabled (enabled, sort)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='服务目录项';

-- ---------- 8. 自动化规则（v3.1-G） ----------
CREATE TABLE IF NOT EXISTS automation_rule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  name VARCHAR(100) NOT NULL,
  description VARCHAR(255) DEFAULT NULL,
  trigger_event VARCHAR(32) NOT NULL COMMENT 'TICKET_CREATED/TICKET_SLA_WARNING/TICKET_RESOLVED/TICKET_CLOSED',
  conditions TEXT DEFAULT NULL COMMENT '条件 JSON 数组 [{field,op,value}]',
  actions TEXT DEFAULT NULL COMMENT '动作 JSON 数组 [{type,params}]',
  priority INT NOT NULL DEFAULT 100,
  enabled TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_auto_enabled (enabled, trigger_event, priority)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化规则';

CREATE TABLE IF NOT EXISTS automation_log (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  rule_id BIGINT NOT NULL,
  rule_name VARCHAR(100) DEFAULT NULL,
  ticket_id BIGINT NOT NULL,
  trigger_event VARCHAR(32) NOT NULL,
  matched TINYINT NOT NULL DEFAULT 1,
  action_result VARCHAR(500) DEFAULT NULL,
  success TINYINT NOT NULL DEFAULT 1,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_auto_log (rule_id, ticket_id, trigger_event),
  KEY idx_auto_log_ticket (ticket_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='自动化规则执行日志';

-- ---------- 9. 值班排班与技能（v3.1-H） ----------
CREATE TABLE IF NOT EXISTS user_skill (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id BIGINT NOT NULL,
  skill_code VARCHAR(32) NOT NULL,
  skill_name VARCHAR(64) DEFAULT NULL,
  level TINYINT NOT NULL DEFAULT 1 COMMENT '1~3',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_skill (user_id, skill_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户技能';

CREATE TABLE IF NOT EXISTS oncall_schedule (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  dept_id BIGINT NOT NULL,
  start_date DATE NOT NULL,
  end_date DATE NOT NULL,
  primary_user_id BIGINT NOT NULL,
  backup_user_id BIGINT DEFAULT NULL,
  remark VARCHAR(255) DEFAULT NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_oncall_dept (dept_id, start_date, end_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='值班排班';

CREATE TABLE IF NOT EXISTS category_skill (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  category VARCHAR(50) NOT NULL,
  skill_code VARCHAR(32) NOT NULL,
  UNIQUE KEY uk_category_skill (category, skill_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单分类-技能映射';

-- ---------- 10. 工单关联（v3.1-I） ----------
CREATE TABLE IF NOT EXISTS ticket_relation (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  ticket_id BIGINT NOT NULL,
  related_ticket_id BIGINT NOT NULL,
  relation_type TINYINT NOT NULL DEFAULT 0 COMMENT '0关联 1重复 2被阻塞',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_ticket_rel (ticket_id, related_ticket_id, relation_type),
  KEY idx_ticket_rel_related (related_ticket_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工单关联';
