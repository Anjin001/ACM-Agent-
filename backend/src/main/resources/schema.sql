CREATE TABLE IF NOT EXISTS accounts (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL UNIQUE,
    password_hash TEXT NOT NULL,
    demo INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS workspaces (
    user_id INTEGER PRIMARY KEY,
    revision INTEGER NOT NULL DEFAULT 0,
    payload TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES accounts(id)
);
-- Keep generated questions and answer keys outside the browser-visible workspace.
CREATE TABLE IF NOT EXISTS diagnostic_sheets (
    user_id BIGINT NOT NULL,
    id VARCHAR(40) NOT NULL,
    route VARCHAR(16) NOT NULL,
    created_at BIGINT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY (user_id, id),
    FOREIGN KEY (user_id) REFERENCES accounts(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_diagnostic_sheets_recent ON diagnostic_sheets(user_id, route, created_at);
CREATE TABLE IF NOT EXISTS problems (
    id TEXT PRIMARY KEY,
    payload TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS cf_submissions (
    user_id INTEGER NOT NULL,
    handle TEXT NOT NULL,
    submission_id INTEGER NOT NULL,
    problem_id TEXT NOT NULL,
    verdict TEXT NOT NULL,
    submitted_at INTEGER NOT NULL,
    PRIMARY KEY (user_id, submission_id)
);
CREATE INDEX IF NOT EXISTS idx_submissions_solved ON cf_submissions(user_id, problem_id, verdict);

-- 教练记忆：一条观察 = 一个有出处的判断，用户可更正或停用。
CREATE TABLE IF NOT EXISTS observations (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    kind TEXT NOT NULL,
    statement TEXT NOT NULL,
    detail TEXT,
    source_type TEXT NOT NULL,
    source_id TEXT,
    weight REAL NOT NULL DEFAULT 1,
    active INTEGER NOT NULL DEFAULT 1,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_observations_key ON observations(user_id, kind, statement);
CREATE INDEX IF NOT EXISTS idx_observations_user ON observations(user_id, active, updated_at);

-- 训练事件：计划生成、复盘、调整、代码审查等动作留痕，供成长记录回溯。
CREATE TABLE IF NOT EXISTS training_events (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    type TEXT NOT NULL,
    summary TEXT NOT NULL,
    payload TEXT,
    created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_events_user ON training_events(user_id, created_at);

-- 代码审查只保存文件名、行数与结论，不保存源码。
CREATE TABLE IF NOT EXISTS code_reviews (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    task_id TEXT,
    problem_id TEXT,
    engine TEXT NOT NULL,
    files TEXT NOT NULL,
    findings TEXT NOT NULL,
    created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_reviews_user ON code_reviews(user_id, created_at);

CREATE TABLE IF NOT EXISTS code_workspaces (
    user_id BIGINT PRIMARY KEY,
    id VARCHAR(40) NOT NULL,
    revision BIGINT NOT NULL,
    payload TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES accounts(id)
);

-- 方案库：保存一套训练安排供其他学员复用。方案本体按 JSON 保存，专题单独存一份便于筛选。
CREATE TABLE IF NOT EXISTS plan_templates (
    id TEXT PRIMARY KEY,
    author_id INTEGER NOT NULL,
    author TEXT NOT NULL,
    title TEXT NOT NULL,
    description TEXT,
    topics TEXT,
    level INTEGER,
    plan TEXT NOT NULL,
    use_count INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    FOREIGN KEY (author_id) REFERENCES accounts(id)
);
CREATE INDEX IF NOT EXISTS idx_plan_templates_created ON plan_templates(created_at DESC);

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
    FOREIGN KEY(user_id) REFERENCES accounts(id)
);

CREATE INDEX IF NOT EXISTS idx_practice_updates ON practice_signals(user_id, updated_at);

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
  token TEXT PRIMARY KEY,
  user_id INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  FOREIGN KEY (user_id) REFERENCES accounts(id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_auth_tokens_user ON auth_tokens(user_id);
CREATE INDEX IF NOT EXISTS idx_auth_tokens_expiry ON auth_tokens(expires_at);
