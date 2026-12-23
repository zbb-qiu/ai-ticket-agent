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
