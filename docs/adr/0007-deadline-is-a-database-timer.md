# The deadline is a database timer

Kafka does not deliver a message six minutes later. `review_runs.deadline_at` is the schedule. A poller publishes `review.deadlines` when the time has passed and sets `deadline_fired` in the same transaction, so the message is sent once. The consumer marks unfinished tasks `TIMED_OUT`, sets the run to `PARTIAL`, and publishes `review.completed`. The aggregator still writes a draft from the findings that did arrive.
