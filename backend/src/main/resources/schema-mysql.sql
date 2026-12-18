-- MySQL 版本结构，与 schema.sql 等价。切换时设置：
-- DB_URL=jdbc:mysql://127.0.0.1:3306/xunlian?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
-- DB_DRIVER=com.mysql.cj.jdbc.Driver  DB_SCHEMA=classpath:schema-mysql.sql
CREATE TABLE IF NOT EXISTS accounts (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(40) NOT NULL UNIQUE,
    password_hash VARCHAR(200) NOT NULL,
    demo BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS workspaces (
    user_id BIGINT PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 0,
    payload LONGTEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES accounts(id)
);
-- Keep generated questions and answer keys outside the browser-visible workspace.
CREATE TABLE IF NOT EXISTS diagnostic_sheets (
    user_id BIGINT NOT NULL,
    id VARCHAR(40) NOT NULL,
    route VARCHAR(16) NOT NULL,
    created_at BIGINT NOT NULL,
    payload LONGTEXT NOT NULL,
    PRIMARY KEY (user_id, id),
    FOREIGN KEY (user_id) REFERENCES accounts(id) ON DELETE CASCADE,
    INDEX idx_diagnostic_sheets_recent (user_id, route, created_at)
);
CREATE TABLE IF NOT EXISTS problems (
    id VARCHAR(40) PRIMARY KEY,
    payload LONGTEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS cf_submissions (
    user_id BIGINT NOT NULL,
    handle VARCHAR(40) NOT NULL,
    submission_id BIGINT NOT NULL,
    problem_id VARCHAR(40) NOT NULL,
    verdict VARCHAR(60) NOT NULL,
    submitted_at BIGINT NOT NULL,
    PRIMARY KEY (user_id, submission_id),
    INDEX idx_submissions_solved (user_id, problem_id, verdict)
);
CREATE TABLE IF NOT EXISTS observations (
    id VARCHAR(40) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    kind VARCHAR(40) NOT NULL,
    statement VARCHAR(400) NOT NULL,
    detail VARCHAR(1000),
    source_type VARCHAR(40) NOT NULL,
    source_id VARCHAR(60),
    weight DOUBLE NOT NULL DEFAULT 1,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at VARCHAR(40) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    UNIQUE KEY idx_observations_key (user_id, kind, statement),
    INDEX idx_observations_user (user_id, active, updated_at)
);
CREATE TABLE IF NOT EXISTS training_events (
    id VARCHAR(40) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    type VARCHAR(40) NOT NULL,
    summary VARCHAR(400) NOT NULL,
    payload LONGTEXT,
    created_at VARCHAR(40) NOT NULL,
    INDEX idx_events_user (user_id, created_at)
);
CREATE TABLE IF NOT EXISTS code_reviews (
    id VARCHAR(40) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    task_id VARCHAR(40),
    problem_id VARCHAR(40),
    engine VARCHAR(20) NOT NULL,
    files LONGTEXT NOT NULL,
    findings LONGTEXT NOT NULL,
    created_at VARCHAR(40) NOT NULL,
    INDEX idx_reviews_user (user_id, created_at)
);

CREATE TABLE IF NOT EXISTS code_workspaces (
    user_id BIGINT PRIMARY KEY,
    id VARCHAR(40) NOT NULL,
    revision BIGINT NOT NULL,
    payload LONGTEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES accounts(id)
);

CREATE TABLE IF NOT EXISTS plan_templates (
    id VARCHAR(40) PRIMARY KEY,
    author_id BIGINT NOT NULL,
    author VARCHAR(100) NOT NULL,
    title VARCHAR(100) NOT NULL,
    description VARCHAR(1000),
    topics LONGTEXT,
    level INT,
    plan LONGTEXT NOT NULL,
    use_count INT NOT NULL DEFAULT 0,
    created_at VARCHAR(40) NOT NULL,
    FOREIGN KEY (author_id) REFERENCES accounts(id),
    INDEX idx_plan_templates_created (created_at DESC)
);

-- Private first-attempt and counterexample evidence; never copied to plan templates.
CREATE TABLE IF NOT EXISTS transfer_study (
  user_id BIGINT PRIMARY KEY,
  revision BIGINT NOT NULL,
  payload TEXT NOT NULL,
  FOREIGN KEY (user_id) REFERENCES accounts(id) ON DELETE CASCADE
);

-- Stable claim identities survive wording edits. Evidence links, rather than saves, count as practice.
CREATE TABLE IF NOT EXISTS memory_imports (
    user_id BIGINT PRIMARY KEY,
    imported_at VARCHAR(40) NOT NULL
);
CREATE TABLE IF NOT EXISTS coach_claims (
    observation_id VARCHAR(40) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    claim_key VARCHAR(180) NOT NULL,
    topic VARCHAR(80) NOT NULL,
    cause VARCHAR(80) NOT NULL,
    UNIQUE(user_id, claim_key),
    FOREIGN KEY(observation_id) REFERENCES observations(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS coach_evidence (
    user_id BIGINT NOT NULL,
    observation_id VARCHAR(40) NOT NULL,
    feedback_id VARCHAR(60) NOT NULL,
    problem_id VARCHAR(80) NOT NULL,
    code VARCHAR(80) NOT NULL,
    occurred_at VARCHAR(40) NOT NULL,
    evidence_role VARCHAR(30) NOT NULL,
    detail VARCHAR(420) NOT NULL,
    PRIMARY KEY(user_id, feedback_id, observation_id),
    FOREIGN KEY(observation_id) REFERENCES observations(id) ON DELETE CASCADE
);
-- One first answer per local day. Sources are observation IDs or diagnostic question IDs.
CREATE TABLE IF NOT EXISTS recall_attempts (
    user_id BIGINT NOT NULL,
    item_key VARCHAR(100) NOT NULL,
    attempt_day VARCHAR(10) NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY(user_id, item_key, attempt_day),
    FOREIGN KEY(user_id) REFERENCES accounts(id) ON DELETE CASCADE
);
-- Only the learner can confirm an example. Do not copy its payload into plans or model prompts.
CREATE TABLE IF NOT EXISTS recall_examples (
    user_id BIGINT NOT NULL,
    observation_id VARCHAR(40) NOT NULL,
    id VARCHAR(40) NOT NULL,
    feedback_id VARCHAR(60) NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY(user_id, observation_id),
    UNIQUE(user_id, id),
    FOREIGN KEY(observation_id) REFERENCES observations(id) ON DELETE CASCADE
);
CREATE TABLE IF NOT EXISTS recall_preferences (
    user_id BIGINT NOT NULL,
    item_key VARCHAR(100) NOT NULL,
    cue VARCHAR(120) NOT NULL,
    paused INTEGER NOT NULL,
    PRIMARY KEY(user_id, item_key),
    FOREIGN KEY(user_id) REFERENCES accounts(id) ON DELETE CASCADE
);
-- Short, structured debugging observations only. Independent of the plan revision.
CREATE TABLE IF NOT EXISTS practice_signals (
    user_id BIGINT NOT NULL,
    scope_key VARCHAR(100) NOT NULL,
    problem_id VARCHAR(100) NOT NULL,
    updated_at BIGINT NOT NULL,
    revision BIGINT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY(user_id, scope_key),
    INDEX idx_practice_updates (user_id, updated_at),
    FOREIGN KEY(user_id) REFERENCES accounts(id)
);

CREATE TABLE IF NOT EXISTS coaching_help (
    user_id BIGINT NOT NULL,
    task_id VARCHAR(60) NOT NULL,
    problem_id VARCHAR(80) NOT NULL,
    channel VARCHAR(30) NOT NULL,
    first_at BIGINT NOT NULL,
    PRIMARY KEY(user_id, task_id, problem_id, channel)
);

-- One inventory for the webpage and Electron. Its version is independent of the timetable revision.
CREATE TABLE IF NOT EXISTS pet_accounts (
    user_id BIGINT PRIMARY KEY,
    revision BIGINT NOT NULL,
    payload LONGTEXT NOT NULL,
    FOREIGN KEY(user_id) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS pet_receipts (
    user_id BIGINT NOT NULL,
    request_id VARCHAR(80) NOT NULL,
    item VARCHAR(20) NOT NULL,
    quantity INTEGER NOT NULL,
    result_json LONGTEXT NOT NULL,
    PRIMARY KEY(user_id, request_id)
);

-- The token column contains a versioned SHA-256 digest, never the cookie value.
CREATE TABLE IF NOT EXISTS auth_tokens (
  token VARCHAR(80) PRIMARY KEY,
  user_id BIGINT NOT NULL,
  expires_at BIGINT NOT NULL,
  created_at BIGINT NOT NULL,
  INDEX idx_auth_tokens_expiry (expires_at),
  FOREIGN KEY (user_id) REFERENCES accounts(id) ON DELETE CASCADE
);
