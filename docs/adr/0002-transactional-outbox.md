# Transactional outbox

A review must not be lost between the database and Kafka, and it must not be published when the database write rolls back. Each service writes the event into the `outbox` table in the same transaction as the state change. A relay publishes the row and then marks it published. Delivery is at least once. Consumers ignore a message whose id is already in `processed_messages`, and the unique keys on `review_runs(pr_id, head_sha)` and `findings(run_id, fingerprint)` make the effects idempotent.

The cost is extra latency and duplicate delivery. The duplicate is safe. Publishing directly from the request thread is not, because a crash between the commit and the send loses the event or, if the send happens first, emits an event for a rolled-back write.
