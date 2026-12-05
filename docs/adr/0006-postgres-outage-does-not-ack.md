# A database outage does not return 202

The brief asked the gateway to return 202 when PostgreSQL is down if Kafka is still up. The outbox cannot accept that event without the database. Returning 202 would drop it, because GitHub would not retry. The gateway answers 503 when the receipt or the outbox row cannot be saved. GitHub redelivers. If Kafka is down and PostgreSQL is up, the gateway still returns 202: the event is durable in the outbox and the relay retries.
