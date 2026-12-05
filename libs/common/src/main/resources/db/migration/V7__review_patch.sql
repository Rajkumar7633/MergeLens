CREATE TABLE review_run_patches (
    run_id UUID PRIMARY KEY REFERENCES review_runs (id) ON DELETE CASCADE,
    patch TEXT NOT NULL
);
