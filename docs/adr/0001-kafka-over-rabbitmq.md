# Kafka instead of RabbitMQ

Pull-request work is partitioned by `repo#pr` and by `run_id`. Kafka keeps that ordering inside a partition, retains events for a week, and gives each agent its own topic so workers scale with partition count. RabbitMQ would need a separate delayed-message or consistent-hash plugin for the same shape. The team already needed a log of review events for replay after a worker crash, which is the Kafka log.
