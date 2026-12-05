ALTER TABLE review_runs ADD COLUMN rules JSONB;

CREATE INDEX idx_agent_stats_repo ON agent_stats (repo);
