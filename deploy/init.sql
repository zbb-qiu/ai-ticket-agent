-- IT 运维智能工单系统 · 初始化脚本（MySQL 8.0）
-- 说明：首次启动 mysql 容器且数据卷为空时自动执行；重复执行安全（IF NOT EXISTS）
CREATE DATABASE IF NOT EXISTS ticket_agent DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE ticket_agent;

-- 用户表（role：0 管理员 / 1 工程师）
CREATE TABLE IF NOT EXISTS `user` (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '用户ID',
    username    VARCHAR(50)     NOT NULL COMMENT '用户名',
    password    VARCHAR(100)    NOT NULL COMMENT 'BCrypt 加密密码',
    role        TINYINT         NOT NULL DEFAULT 1 COMMENT '角色：0管理员 1工程师',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='用户表';

-- 工单表（priority：0低 1中 2高 3紧急；status：0待处理 1处理中 2已解决 3已关闭）
CREATE TABLE IF NOT EXISTS ticket (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '工单ID',
    title       VARCHAR(200)    NOT NULL COMMENT '标题',
    description TEXT            NOT NULL COMMENT '问题描述',
    priority    TINYINT         NOT NULL DEFAULT 1 COMMENT '优先级：0低 1中 2高 3紧急',
    status      TINYINT         NOT NULL DEFAULT 0 COMMENT '状态：0待处理 1处理中 2已解决 3已关闭',
    category    VARCHAR(50)     DEFAULT NULL COMMENT 'AI 分类标签',
    creator_id  BIGINT UNSIGNED NOT NULL COMMENT '创建人ID',
    handler_id  BIGINT UNSIGNED DEFAULT NULL COMMENT '处理人ID（抢单/指派产生）',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    -- 列表高频查询：按状态筛选 + 按创建时间倒序/游标分页
    KEY idx_status_create_time (status, create_time),
    -- 我创建的工单
    KEY idx_creator (creator_id, create_time),
    -- 我处理的工单
    KEY idx_handler (handler_id, status)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='工单表';

-- 处理记录表（时间线）
-- 唯一索引 (ticket_id, operation) 是抢单消费幂等的 DB 兜底：同一工单同一种操作只允许一条记录
-- 前提：MVP 不支持转派/重开；后续若支持，应改为 idempotent_key 唯一列
CREATE TABLE IF NOT EXISTS ticket_operation_log (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '记录ID',
    ticket_id   BIGINT UNSIGNED NOT NULL COMMENT '工单ID',
    operator_id BIGINT UNSIGNED NOT NULL COMMENT '操作人ID',
    operation   VARCHAR(50)     NOT NULL COMMENT '操作类型：CREATE/ASSIGN/GRAB/RESOLVE/CLOSE',
    remark      VARCHAR(500)    DEFAULT NULL COMMENT '备注',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '操作时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ticket_operation (ticket_id, operation)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='工单处理记录表';

-- 附件表（阶段 2 接入 MinIO 后使用）
CREATE TABLE IF NOT EXISTS ticket_attachment (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '附件ID',
    ticket_id   BIGINT UNSIGNED NOT NULL COMMENT '工单ID',
    file_name   VARCHAR(200)    NOT NULL COMMENT '原始文件名',
    file_url    VARCHAR(500)    NOT NULL COMMENT 'MinIO 对象路径（bucket/objectName）',
    create_time DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '上传时间',
    PRIMARY KEY (id),
    KEY idx_ticket (ticket_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci COMMENT ='工单附件表';

-- 默认账号（admin / admin123，engineer / engineer123）由后端启动时的 DataInitializer 用 BCrypt 生成写入，
-- 不在 SQL 里硬编码密码哈希
