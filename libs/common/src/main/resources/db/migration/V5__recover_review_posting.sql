ALTER TABLE review_drafts
    ADD COLUMN posting_marker UUID,
    ADD COLUMN posting_lease_until TIMESTAMPTZ,
    ADD COLUMN posting_next_attempt_at TIMESTAMPTZ,
    ADD COLUMN posting_attempts INTEGER NOT NULL DEFAULT 0;

-- The previous poster could have sent the review without saving a recoverable identifier.
UPDATE review_drafts
SET status = 'POST_FAILED',
    post_error = 'An earlier worker may have submitted this review. Check GitHub before reposting.',
    posting_owner = NULL,
    updated_at = now()
WHERE status = 'APPROVED' AND posting_owner IS NOT NULL AND github_review_id IS NULL;

CREATE INDEX idx_review_drafts_approved_posting
    ON review_drafts (created_at, id) WHERE status = 'APPROVED';
