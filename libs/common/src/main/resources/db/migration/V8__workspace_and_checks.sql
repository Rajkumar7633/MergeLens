CREATE SEQUENCE local_review_numbers AS BIGINT;

ALTER TABLE pull_requests ADD COLUMN head_branch VARCHAR(255);

CREATE INDEX idx_webhook_receipts_repo_received ON webhook_receipts (repo, created_at DESC);

CREATE TABLE github_review_checks (
    run_id UUID PRIMARY KEY REFERENCES review_runs (id) ON DELETE CASCADE,
    github_id BIGINT,
    synced_state VARCHAR(96),
    retry_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
