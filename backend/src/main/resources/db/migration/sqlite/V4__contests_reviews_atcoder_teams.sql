CREATE TABLE IF NOT EXISTS review_schedules (
    user_id BIGINT NOT NULL,
    problem_id VARCHAR(64) NOT NULL,
    stage INT NOT NULL DEFAULT 1,
    interval_days INT NOT NULL DEFAULT 1,
    due_at VARCHAR(40) NOT NULL,
    last_outcome VARCHAR(32) NOT NULL,
    causes TEXT,
    note TEXT,
    review_count INT NOT NULL DEFAULT 0,
    status VARCHAR(24) NOT NULL DEFAULT 'active',
    last_reviewed_at VARCHAR(40),
    updated_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (user_id, problem_id)
);

CREATE TABLE IF NOT EXISTS virtual_contests (
    id VARCHAR(64) PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(160) NOT NULL,
    category VARCHAR(64) NOT NULL,
    duration_minutes INT NOT NULL,
    started_at BIGINT NOT NULL,
    ends_at BIGINT NOT NULL,
    finished_at BIGINT,
    status VARCHAR(24) NOT NULL,
    payload TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS atcoder_accounts (
    user_id BIGINT PRIMARY KEY,
    handle VARCHAR(64) NOT NULL,
    synced_at VARCHAR(40),
    submission_count INT NOT NULL DEFAULT 0,
    solved_count INT NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS atcoder_submissions (
    user_id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    problem_id VARCHAR(64) NOT NULL,
    contest_id VARCHAR(64) NOT NULL,
    title VARCHAR(200) NOT NULL,
    verdict VARCHAR(32) NOT NULL,
    submitted_at BIGINT NOT NULL,
    difficulty INT,
    url VARCHAR(255) NOT NULL,
    PRIMARY KEY (user_id, submission_id)
);

CREATE TABLE IF NOT EXISTS teams (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    invite_code VARCHAR(24) NOT NULL UNIQUE,
    coach_user_id BIGINT NOT NULL,
    description VARCHAR(300),
    created_at VARCHAR(40) NOT NULL
);

CREATE TABLE IF NOT EXISTS team_members (
    team_id VARCHAR(64) NOT NULL,
    user_id BIGINT NOT NULL,
    role VARCHAR(24) NOT NULL,
    joined_at VARCHAR(40) NOT NULL,
    PRIMARY KEY (team_id, user_id)
);

CREATE TABLE IF NOT EXISTS team_assignments (
    id VARCHAR(64) PRIMARY KEY,
    team_id VARCHAR(64) NOT NULL,
    title VARCHAR(120) NOT NULL,
    description VARCHAR(500),
    problem_ids TEXT NOT NULL,
    due_date VARCHAR(24),
    created_at VARCHAR(40) NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_review_schedules_user_status_due ON review_schedules (user_id, status, due_at);

CREATE INDEX IF NOT EXISTS idx_virtual_contests_user_started ON virtual_contests (user_id, started_at);

CREATE INDEX IF NOT EXISTS idx_atcoder_submissions_user_verdict_time ON atcoder_submissions (user_id, verdict, submitted_at);

CREATE INDEX IF NOT EXISTS idx_atcoder_submissions_user_problem_verdict_time ON atcoder_submissions (user_id, problem_id, verdict, submitted_at);

CREATE INDEX IF NOT EXISTS idx_team_members_user ON team_members (user_id);

CREATE INDEX IF NOT EXISTS idx_team_assignments_team ON team_assignments (team_id);

CREATE INDEX IF NOT EXISTS idx_teams_coach ON teams (coach_user_id);
