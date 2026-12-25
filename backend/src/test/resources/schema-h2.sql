-- H2（MySQL 兼容模式）测试库结构：与 deploy/init.sql + migration_v2.sql 对齐，去掉 MySQL 专属语法
DROP TABLE IF EXISTS ticket_attachment;
DROP TABLE IF EXISTS ticket_operation_log;
DROP TABLE IF EXISTS ticket_comment;
DROP TABLE IF EXISTS ticket;
DROP TABLE IF EXISTS notification;
DROP TABLE IF EXISTS audit_log;
DROP TABLE IF EXISTS chat_message;
DROP TABLE IF EXISTS chat_session;
DROP TABLE IF EXISTS kb_document;
DROP TABLE IF EXISTS ai_invocation_log;
DROP TABLE IF EXISTS ticket_sla_policy;
DROP TABLE IF EXISTS sys_role_permission;
DROP TABLE IF EXISTS sys_permission;
DROP TABLE IF EXISTS sys_role;
DROP TABLE IF EXISTS department;
DROP TABLE IF EXISTS `user`;

CREATE TABLE `user` (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    username    VARCHAR(50)  NOT NULL,
    password    VARCHAR(100) NOT NULL,
    role        TINYINT      NOT NULL DEFAULT 3,
    dept_id     BIGINT,
    nickname    VARCHAR(64),
    enabled     TINYINT      NOT NULL DEFAULT 1,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_username UNIQUE (username)
);

CREATE TABLE department (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(64)  NOT NULL,
    description VARCHAR(255),
    leader_id   BIGINT,
    enabled     TINYINT      NOT NULL DEFAULT 1,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_dept_name UNIQUE (name)
);

CREATE TABLE sys_role (
    code        VARCHAR(32) PRIMARY KEY,
    name        VARCHAR(32) NOT NULL,
    description VARCHAR(255),
    sort        INT         NOT NULL DEFAULT 0
);

CREATE TABLE sys_permission (
    code        VARCHAR(64) PRIMARY KEY,
    name        VARCHAR(64) NOT NULL,
    module      VARCHAR(32) NOT NULL,
    description VARCHAR(255)
);

CREATE TABLE sys_role_permission (
    role_code VARCHAR(32) NOT NULL,
    perm_code VARCHAR(64) NOT NULL,
    PRIMARY KEY (role_code, perm_code)
);

CREATE TABLE ticket (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    title               VARCHAR(200) NOT NULL,
    description         TEXT         NOT NULL,
    priority            TINYINT      NOT NULL DEFAULT 1,
    status              TINYINT      NOT NULL DEFAULT 0,
    category            VARCHAR(50),
    creator_id          BIGINT       NOT NULL,
    handler_id          BIGINT,
    group_id            BIGINT,
    sla_policy_id       BIGINT,
    due_time            DATETIME,
    first_response_time DATETIME,
    resolved_time       DATETIME,
    sla_status          TINYINT      NOT NULL DEFAULT 0,
    satisfaction        TINYINT,
    satisfaction_tags   VARCHAR(255),
    reopen_count        INT          NOT NULL DEFAULT 0,
    source              VARCHAR(16)  NOT NULL DEFAULT 'WEB',
    ai_summary          VARCHAR(500),
    ai_suggested_group  BIGINT,
    category_confidence DECIMAL(4, 2),
    create_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_status_create_time ON ticket (status, create_time);
CREATE INDEX idx_creator ON ticket (creator_id, create_time);
CREATE INDEX idx_handler ON ticket (handler_id, status);
CREATE INDEX idx_group ON ticket (group_id, status);

CREATE TABLE ticket_operation_log (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id   BIGINT       NOT NULL,
    operator_id BIGINT       NOT NULL,
    operation   VARCHAR(50)  NOT NULL,
    remark      VARCHAR(500),
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_op_ticket ON ticket_operation_log (ticket_id, create_time);

CREATE TABLE ticket_comment (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id   BIGINT        NOT NULL,
    user_id     BIGINT        NOT NULL,
    `internal`  TINYINT       NOT NULL DEFAULT 0,
    content     VARCHAR(2000) NOT NULL,
    create_time DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_comment_ticket ON ticket_comment (ticket_id, create_time);

CREATE TABLE ticket_attachment (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id   BIGINT       NOT NULL,
    file_name   VARCHAR(200) NOT NULL,
    file_url    VARCHAR(500) NOT NULL,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_attachment_ticket ON ticket_attachment (ticket_id);

CREATE TABLE ticket_sla_policy (
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    name             VARCHAR(64) NOT NULL,
    priority         INT         NOT NULL,
    response_minutes INT         NOT NULL,
    resolve_minutes  INT         NOT NULL,
    enabled          TINYINT     NOT NULL DEFAULT 1,
    create_time      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time      DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE notification (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    type        VARCHAR(32)  NOT NULL,
    title       VARCHAR(128) NOT NULL,
    content     VARCHAR(500),
    ref_type    VARCHAR(32),
    ref_id      BIGINT,
    read_flag   TINYINT      NOT NULL DEFAULT 0,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX idx_notif_user ON notification (user_id, read_flag, create_time);

CREATE TABLE audit_log (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    operator_id   BIGINT,
    operator_name VARCHAR(64),
    action        VARCHAR(64) NOT NULL,
    target_type   VARCHAR(32),
    target_id     VARCHAR(64),
    detail        VARCHAR(1000),
    ip            VARCHAR(64),
    create_time   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE chat_session (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    title       VARCHAR(128) NOT NULL DEFAULT '新会话',
    deleted     TINYINT      NOT NULL DEFAULT 0,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE chat_message (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    session_id   BIGINT      NOT NULL,
    role         VARCHAR(16) NOT NULL,
    content      CLOB        NOT NULL,
    sources_json CLOB,
    feedback     TINYINT     NOT NULL DEFAULT 0,
    model        VARCHAR(64),
    latency_ms   INT,
    total_tokens INT,
    create_time  DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE kb_document (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    doc_name    VARCHAR(200) NOT NULL,
    category    VARCHAR(64)  DEFAULT '未分类',
    status      TINYINT      NOT NULL DEFAULT 1,
    version     INT          NOT NULL DEFAULT 1,
    chunk_count INT          NOT NULL DEFAULT 0,
    uploader_id BIGINT,
    content     CLOB,
    create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_kb_doc_name UNIQUE (doc_name)
);

CREATE TABLE ai_invocation_log (
    id                BIGINT AUTO_INCREMENT PRIMARY KEY,
    scene             VARCHAR(32) NOT NULL,
    model             VARCHAR(64),
    prompt_tokens     INT,
    completion_tokens INT,
    total_tokens      INT,
    latency_ms        INT,
    success           TINYINT     NOT NULL DEFAULT 1,
    error_msg         VARCHAR(500),
    ref_id            VARCHAR(64),
    create_time       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- ===================== v3.0 业务扩展 =====================
ALTER TABLE ticket ADD COLUMN catalog_id BIGINT;
ALTER TABLE ticket ADD COLUMN form_data CLOB;
ALTER TABLE ticket ADD COLUMN parent_id BIGINT;
ALTER TABLE ticket ADD COLUMN merge_into_id BIGINT;
ALTER TABLE ticket ADD COLUMN alert_key VARCHAR(200);
ALTER TABLE ticket ADD COLUMN approval_status TINYINT NOT NULL DEFAULT 0;
ALTER TABLE ticket ADD COLUMN approval_instance_id BIGINT;
ALTER TABLE kb_document ADD COLUMN review_status TINYINT NOT NULL DEFAULT 1;
ALTER TABLE kb_document ADD COLUMN source_type VARCHAR(32) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE kb_document ADD COLUMN source_id BIGINT;
ALTER TABLE kb_document ADD COLUMN reviewer_id BIGINT;
ALTER TABLE kb_document ADD COLUMN review_remark VARCHAR(500);

CREATE TABLE problem (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(32) NOT NULL,
    title VARCHAR(200) NOT NULL,
    description CLOB NOT NULL,
    priority TINYINT NOT NULL DEFAULT 1,
    category VARCHAR(50),
    status TINYINT NOT NULL DEFAULT 0,
    root_cause CLOB,
    workaround CLOB,
    is_known_error TINYINT NOT NULL DEFAULT 0,
    assignee_id BIGINT,
    creator_id BIGINT NOT NULL,
    resolved_time DATETIME,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_problem_code UNIQUE (code)
);

CREATE TABLE problem_ticket (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    problem_id BIGINT NOT NULL,
    ticket_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_pt UNIQUE (problem_id, ticket_id)
);

CREATE TABLE approval_template (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    biz_type VARCHAR(32) NOT NULL,
    description VARCHAR(255),
    enabled TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE approval_template_node (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    template_id BIGINT NOT NULL,
    node_no INT NOT NULL,
    node_name VARCHAR(64) NOT NULL,
    approver_type VARCHAR(16) NOT NULL,
    approver_value VARCHAR(64),
    timeout_minutes INT,
    timeout_action VARCHAR(16) NOT NULL DEFAULT 'REMIND',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_atn UNIQUE (template_id, node_no)
);

CREATE TABLE approval_instance (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    template_id BIGINT NOT NULL,
    biz_type VARCHAR(32) NOT NULL,
    biz_id BIGINT NOT NULL,
    title VARCHAR(200) NOT NULL,
    status TINYINT NOT NULL DEFAULT 0,
    current_node_no INT NOT NULL DEFAULT 1,
    applicant_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE approval_task (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    instance_id BIGINT NOT NULL,
    node_no INT NOT NULL,
    node_name VARCHAR(64) NOT NULL,
    approver_id BIGINT NOT NULL,
    status TINYINT NOT NULL DEFAULT 0,
    comment VARCHAR(500),
    handled_time DATETIME,
    deadline DATETIME,
    reminded TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE approval_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    instance_id BIGINT NOT NULL,
    task_id BIGINT,
    approver_id BIGINT,
    approver_name VARCHAR(64),
    action VARCHAR(16) NOT NULL,
    comment VARCHAR(500),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE change_request (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    code VARCHAR(32) NOT NULL,
    title VARCHAR(200) NOT NULL,
    description CLOB NOT NULL,
    change_type TINYINT NOT NULL DEFAULT 1,
    risk_level TINYINT NOT NULL DEFAULT 1,
    status TINYINT NOT NULL DEFAULT 0,
    plan CLOB,
    rollback_plan CLOB,
    window_start DATETIME,
    window_end DATETIME,
    applicant_id BIGINT NOT NULL,
    implementer_id BIGINT,
    approval_instance_id BIGINT,
    result_remark VARCHAR(500),
    finish_time DATETIME,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_change_code UNIQUE (code)
);

CREATE TABLE ci_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ci_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    ci_type VARCHAR(16) NOT NULL,
    env TINYINT NOT NULL DEFAULT 0,
    status TINYINT NOT NULL DEFAULT 0,
    owner_id BIGINT,
    dept_id BIGINT,
    location VARCHAR(128),
    ip VARCHAR(64),
    spec VARCHAR(255),
    description VARCHAR(500),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ci_code UNIQUE (ci_code)
);

CREATE TABLE ci_relation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    source_ci_id BIGINT NOT NULL,
    target_ci_id BIGINT NOT NULL,
    relation_type TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ci_rel UNIQUE (source_ci_id, target_ci_id, relation_type)
);

CREATE TABLE ci_link (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ci_id BIGINT NOT NULL,
    biz_type VARCHAR(16) NOT NULL,
    biz_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ci_link UNIQUE (ci_id, biz_type, biz_id)
);

CREATE TABLE service_catalog (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    category VARCHAR(32) NOT NULL DEFAULT '其他',
    description VARCHAR(255),
    form_schema CLOB,
    default_priority TINYINT NOT NULL DEFAULT 1,
    default_group_id BIGINT,
    approval_template_id BIGINT,
    enabled TINYINT NOT NULL DEFAULT 1,
    sort INT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE automation_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(255),
    trigger_event VARCHAR(32) NOT NULL,
    conditions CLOB,
    actions CLOB,
    priority INT NOT NULL DEFAULT 100,
    enabled TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE automation_log (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    rule_id BIGINT NOT NULL,
    rule_name VARCHAR(100),
    ticket_id BIGINT NOT NULL,
    trigger_event VARCHAR(32) NOT NULL,
    matched TINYINT NOT NULL DEFAULT 1,
    action_result VARCHAR(500),
    success TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_auto_log UNIQUE (rule_id, ticket_id, trigger_event)
);

CREATE TABLE user_skill (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    skill_code VARCHAR(32) NOT NULL,
    skill_name VARCHAR(64),
    level TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_user_skill UNIQUE (user_id, skill_code)
);

CREATE TABLE oncall_schedule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    dept_id BIGINT NOT NULL,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    primary_user_id BIGINT NOT NULL,
    backup_user_id BIGINT,
    remark VARCHAR(255),
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE category_skill (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    category VARCHAR(50) NOT NULL,
    skill_code VARCHAR(32) NOT NULL,
    CONSTRAINT uk_category_skill UNIQUE (category, skill_code)
);

CREATE TABLE ticket_relation (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    ticket_id BIGINT NOT NULL,
    related_ticket_id BIGINT NOT NULL,
    relation_type TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_ticket_rel UNIQUE (ticket_id, related_ticket_id, relation_type)
);

CREATE TABLE kb_gap (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    question VARCHAR(500) NOT NULL,
    score DECIMAL(6,4) NOT NULL DEFAULT 0,
    user_id BIGINT,
    resolved TINYINT NOT NULL DEFAULT 0,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
