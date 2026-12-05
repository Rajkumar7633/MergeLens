CREATE TABLE pull_requests (
    id UUID PRIMARY KEY,
    repo VARCHAR(255) NOT NULL,
    pr_number BIGINT NOT NULL,
    head_sha VARCHAR(64) NOT NULL,
    base_sha VARCHAR(64),
    title VARCHAR(500),
    status VARCHAR(32) NOT NULL,
    installation_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_pull_requests_repo_number UNIQUE (repo, pr_number)
);

CREATE TABLE review_runs (
    id UUID PRIMARY KEY,
    pr_id UUID NOT NULL REFERENCES pull_requests (id),
    head_sha VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    plan JSONB,
    summary TEXT,
    recommendation VARCHAR(16),
    fencing_token BIGINT NOT NULL DEFAULT 0,
    trace_id VARCHAR(64),
    reduced_confidence BOOLEAN NOT NULL DEFAULT FALSE,
    deadline_at TIMESTAMPTZ,
    deadline_fired BOOLEAN NOT NULL DEFAULT FALSE,
    unfinished_agents TEXT,
    error TEXT,
    tokens_used BIGINT NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_review_runs_pr_sha UNIQUE (pr_id, head_sha)
);

CREATE TABLE agent_tasks (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES review_runs (id),
    agent VARCHAR(32) NOT NULL,
    chunk_index INT NOT NULL,
    status VARCHAR(32) NOT NULL,
    payload JSONB NOT NULL,
    checkpoint JSONB,
    lease_owner VARCHAR(128),
    lease_until TIMESTAMPTZ,
    step_count INT NOT NULL DEFAULT 0,
    attempt INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_agent_tasks_run_agent_chunk UNIQUE (run_id, agent, chunk_index)
);

CREATE INDEX idx_agent_tasks_lease ON agent_tasks (status, lease_until);

CREATE TABLE tool_calls (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES agent_tasks (id),
    run_id UUID NOT NULL,
    tool_name VARCHAR(64) NOT NULL,
    arguments JSONB,
    result JSONB,
    side_effect BOOLEAN NOT NULL DEFAULT FALSE,
    idempotency_key VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_tool_calls_task_key UNIQUE (task_id, idempotency_key)
);

CREATE TABLE findings (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES review_runs (id),
    task_id UUID REFERENCES agent_tasks (id),
    agent VARCHAR(32) NOT NULL,
    file VARCHAR(500) NOT NULL,
    line_start INT,
    line_end INT,
    severity VARCHAR(16) NOT NULL,
    category VARCHAR(64) NOT NULL,
    message TEXT NOT NULL,
    confidence DOUBLE PRECISION NOT NULL,
    fingerprint CHAR(64) NOT NULL,
    verification VARCHAR(16),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_findings_run_fingerprint UNIQUE (run_id, fingerprint)
);

CREATE INDEX idx_findings_run ON findings (run_id);

CREATE TABLE finding_evidence (
    id UUID PRIMARY KEY,
    finding_id UUID NOT NULL REFERENCES findings (id),
    kind VARCHAR(32) NOT NULL,
    snippet TEXT NOT NULL,
    file VARCHAR(500),
    line_start INT,
    line_end INT
);

CREATE TABLE review_drafts (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL UNIQUE REFERENCES review_runs (id),
    summary TEXT NOT NULL,
    recommendation VARCHAR(16) NOT NULL,
    status VARCHAR(32) NOT NULL,
    body TEXT NOT NULL,
    fencing_token BIGINT NOT NULL DEFAULT 0,
    github_review_id BIGINT,
    posting_owner VARCHAR(128),
    post_error TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE decisions (
    id UUID PRIMARY KEY,
    draft_id UUID NOT NULL REFERENCES review_drafts (id),
    run_id UUID NOT NULL,
    action VARCHAR(32) NOT NULL,
    reason TEXT,
    edited_body TEXT,
    actor VARCHAR(128) NOT NULL,
    fencing_token BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE feedback (
    id UUID PRIMARY KEY,
    finding_id UUID REFERENCES findings (id),
    decision_id UUID REFERENCES decisions (id),
    helpful BOOLEAN,
    note TEXT,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE repo_rules (
    id UUID PRIMARY KEY,
    repo VARCHAR(255) NOT NULL UNIQUE,
    rules JSONB NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE outbox (
    id UUID PRIMARY KEY,
    topic VARCHAR(128) NOT NULL,
    message_key VARCHAR(255) NOT NULL,
    payload TEXT NOT NULL,
    headers TEXT,
    status VARCHAR(16) NOT NULL,
    attempt INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL,
    published_at TIMESTAMPTZ
);

CREATE INDEX idx_outbox_pending ON outbox (status, next_attempt_at);

CREATE TABLE processed_messages (
    id BIGSERIAL PRIMARY KEY,
    consumer VARCHAR(128) NOT NULL,
    message_id VARCHAR(128) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_processed_messages UNIQUE (consumer, message_id)
);

CREATE TABLE webhook_receipts (
    delivery_id VARCHAR(128) PRIMARY KEY,
    repo VARCHAR(255),
    pr_number BIGINT,
    head_sha VARCHAR(64),
    action VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL
);

CREATE UNIQUE INDEX uq_webhook_commit_action
    ON webhook_receipts (repo, pr_number, head_sha, action)
    WHERE repo IS NOT NULL
      AND pr_number IS NOT NULL
      AND head_sha IS NOT NULL
      AND action IS NOT NULL;

CREATE TABLE agent_stats (
    id UUID PRIMARY KEY,
    repo VARCHAR(255) NOT NULL,
    agent VARCHAR(32) NOT NULL,
    category VARCHAR(64) NOT NULL,
    accepted BIGINT NOT NULL DEFAULT 0,
    dismissed BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_agent_stats UNIQUE (repo, agent, category)
);

CREATE TABLE diff_cache (
    content_hash CHAR(64) PRIMARY KEY,
    repo VARCHAR(255) NOT NULL,
    head_sha VARCHAR(64) NOT NULL,
    diff_text TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
