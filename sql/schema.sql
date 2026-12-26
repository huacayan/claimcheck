-- =============================================================
-- ClaimCheck 声明核验 · 建库脚本（MySQL 8.0+ / 9.x）
-- 执行顺序：schema.sql 之后可选 data.sql（示例项目种子）
-- 执行前请确认没有同名库，本脚本会 DROP DATABASE。
-- =============================================================

DROP DATABASE IF EXISTS claimcheck;
CREATE DATABASE claimcheck DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE claimcheck;

-- 1. 核验项目：一个本地仓库 + 一份用于对账的文档
CREATE TABLE project (
  project_id     BIGINT PRIMARY KEY AUTO_INCREMENT,
  name           VARCHAR(64)  NOT NULL COMMENT '项目展示名',
  repo_path      VARCHAR(512) NOT NULL COMMENT '本地仓库绝对路径',
  doc_path       VARCHAR(512) NOT NULL DEFAULT 'README.md' COMMENT '文档相对路径（多文档时逗号分隔）',
  db_url         VARCHAR(512)          COMMENT '可选：被核验项目自己的数据库连接（用于核对记录数）',
  db_user        VARCHAR(64),
  db_password    VARCHAR(128),
  baseline_run_id BIGINT               COMMENT '当前锁定的基线核验记录',
  created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
) COMMENT '核验项目';

-- 2. 一次核验运行
CREATE TABLE check_run (
  run_id       BIGINT PRIMARY KEY AUTO_INCREMENT,
  project_id   BIGINT      NOT NULL,
  doc_path     VARCHAR(1024) NOT NULL,
  doc_sha256   CHAR(64)             COMMENT '文档内容的 SHA-256，用来判断文档是否变过',
  doc_chars    INT         NOT NULL DEFAULT 0,
  total        INT         NOT NULL DEFAULT 0,
  confirmed    INT         NOT NULL DEFAULT 0,
  refuted      INT         NOT NULL DEFAULT 0,
  unsure       INT         NOT NULL DEFAULT 0,
  duration_ms  INT         NOT NULL DEFAULT 0,
  created_at   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_run_project (project_id),
  CONSTRAINT fk_run_project FOREIGN KEY (project_id) REFERENCES project(project_id) ON DELETE CASCADE
) COMMENT '一次核验运行（声明抽取 + 探针执行）';

-- 3. 单条声明及核验结论
CREATE TABLE claim (
  claim_id      BIGINT PRIMARY KEY AUTO_INCREMENT,
  run_id        BIGINT       NOT NULL,
  claim_key     VARCHAR(255) NOT NULL COMMENT '跨运行比对用的键（同键才算同一条声明）',
  rule_id       VARCHAR(32)  NOT NULL COMMENT 'FILE / JAR_COUNT / TABLE_COUNT / ENDPOINT_COUNT / DATA_COUNT / NPM_SCRIPT / ROLE / TECH / TREE / CONFLICT / GITIGNORE / SECRET_SCAN',
  claim_text    VARCHAR(600) NOT NULL COMMENT '声明所在原文行',
  doc_line      INT                   COMMENT '文档行号',
  doc_path      VARCHAR(255)          COMMENT '来自哪份文档（多文档核验时用）',
  expected      VARCHAR(255)          COMMENT '文档声称的值',
  actual        VARCHAR(255)          COMMENT '探针查到的实际值',
  verdict       VARCHAR(16)  NOT NULL COMMENT 'CONFIRMED / REFUTED / UNSURE',
  evidence_json TEXT                  COMMENT '证据列表（文件路径:行号 / 探针说明）',
  created_at    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_claim_run (run_id),
  KEY idx_claim_key (claim_key),
  CONSTRAINT fk_claim_run FOREIGN KEY (run_id) REFERENCES check_run(run_id) ON DELETE CASCADE
) COMMENT '一条声明及核验结论';

-- 4. 人工裁决：证伪/存疑之后怎么办
CREATE TABLE adjudication (
  adj_id     BIGINT PRIMARY KEY AUTO_INCREMENT,
  claim_id   BIGINT       NOT NULL,
  decision   VARCHAR(16)  NOT NULL COMMENT 'FIX_DOC 改文档 / FIX_CODE 补代码 / ACCEPT 接受现状 / CONFIRM 确认为真',
  note       VARCHAR(500),
  created_at DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_adj_claim (claim_id),
  CONSTRAINT fk_adj_claim FOREIGN KEY (claim_id) REFERENCES claim(claim_id) ON DELETE CASCADE
) COMMENT '人工裁决记录';
