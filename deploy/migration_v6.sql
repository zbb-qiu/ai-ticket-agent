-- =============================================================
-- v3.3 知识缺口记录：AI 检索未命中/低置信度问题时落库，后台据此补充知识库
-- 说明：幂等脚本，可重复执行
-- 执行：docker exec -i ticket-mysql mysql -uroot -pticket123 ticket_agent < deploy/migration_v6.sql
-- 注意：Compose 首次初始化按 01-init → 02-v2 → 03-v3 → 04 审批超时 → 05 目录审批 → 06 知识缺口 顺序执行
-- =============================================================
SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS kb_gap (
  id BIGINT AUTO_INCREMENT PRIMARY KEY,
  question VARCHAR(500) NOT NULL COMMENT '用户问题（检索未命中/低置信度）',
  score DECIMAL(6,4) NOT NULL DEFAULT 0 COMMENT '上报时最高检索相关度，0 表示完全未命中',
  user_id BIGINT DEFAULT NULL COMMENT '提问用户ID（可为空，如系统内部调用）',
  resolved TINYINT NOT NULL DEFAULT 0 COMMENT '0未处理 1已补充知识',
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_kb_gap_time (create_time),
  KEY idx_kb_gap_resolved (resolved)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 知识缺口记录';
