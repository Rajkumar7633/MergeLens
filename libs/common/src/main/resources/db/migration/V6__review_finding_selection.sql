ALTER TABLE review_drafts ADD COLUMN finding_snapshot TEXT;
ALTER TABLE decisions ADD COLUMN finding_feedback TEXT;
CREATE INDEX idx_feedback_decision ON feedback (decision_id);
