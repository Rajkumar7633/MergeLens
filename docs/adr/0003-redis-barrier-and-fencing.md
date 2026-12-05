# Redis barrier with a database fence

The orchestrator keeps a Redis set of pending task ids so a run can notice completion without scanning on every event. Redis can drop that set. The decision to aggregate is the count of `agent_tasks` rows that are still `PENDING` or `RUNNING`.

Posting uses a fencing token on `review_runs`. The token increases on every human decision. The poster updates the draft only when its token still matches and `github_review_id` is null. An older worker cannot overwrite a newer decision.

Leases follow the same rule. Redis may hold `lease:{task}`, but the `UPDATE ... WHERE lease_until < now()` statement is what grants the lease.
