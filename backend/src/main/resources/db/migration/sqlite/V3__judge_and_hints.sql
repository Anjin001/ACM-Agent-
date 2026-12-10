CREATE TABLE IF NOT EXISTS judge_runs (
    id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    mode VARCHAR(24) NOT NULL,
    problem_id VARCHAR(64),
    task_id VARCHAR(64),
    verdict VARCHAR(32) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    elapsed_ms INT NOT NULL,
    created_at VARCHAR(40) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_judge_runs_user_created ON judge_runs(user_id, created_at);

CREATE TABLE IF NOT EXISTS problem_hints (
    user_id BIGINT NOT NULL,
    problem_id VARCHAR(64) NOT NULL,
    max_level INT NOT NULL DEFAULT 0,
    hints_json TEXT NOT NULL,
    engine VARCHAR(24) NOT NULL,
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, problem_id)
);
