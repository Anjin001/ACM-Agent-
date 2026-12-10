CREATE TABLE IF NOT EXISTS ephemeral_demos (
    user_id BIGINT PRIMARY KEY,
    created_at BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS workspace_tasks (
    user_id BIGINT NOT NULL,
    task_id VARCHAR(64) NOT NULL,
    week_start VARCHAR(16) NOT NULL,
    problem_id VARCHAR(64) NOT NULL,
    day_index INT NOT NULL,
    minutes INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    reason TEXT,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, task_id)
);
CREATE INDEX IF NOT EXISTS idx_workspace_tasks_user_status ON workspace_tasks(user_id, status);
CREATE TABLE IF NOT EXISTS workspace_feedback (
    id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    task_id VARCHAR(64),
    problem_id VARCHAR(64) NOT NULL,
    outcome VARCHAR(32) NOT NULL,
    minutes INT NOT NULL,
    note TEXT,
    editorial_notes TEXT,
    mistake_note TEXT,
    causes TEXT,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_workspace_feedback_user ON workspace_feedback(user_id, problem_id, created_at);
CREATE TABLE IF NOT EXISTS cf_verifications (
    user_id BIGINT PRIMARY KEY,
    handle VARCHAR(64) NOT NULL,
    token VARCHAR(64) NOT NULL,
    problem_id VARCHAR(32) NOT NULL,
    verified INT NOT NULL DEFAULT 0,
    created_at BIGINT NOT NULL,
    verified_at VARCHAR(40)
);
