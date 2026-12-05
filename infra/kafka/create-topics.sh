#!/bin/sh
set -eu
BOOTSTRAP="${BOOTSTRAP:-kafka:19092}"
create() {
  /opt/kafka/bin/kafka-topics.sh --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$1" --partitions "$2" --replication-factor 1 \
    --config retention.ms=604800000
}
create pr.events 6
create review.commands 3
create review.plan 6
create review.tasks.security 6
create review.tasks.performance 6
create review.tasks.design 6
create review.tasks.test 3
create review.tasks.verifier 3
create agent.results 6
create verified.findings 6
create review.completed 6
create review.deadlines 3
create review.decisions 3
for topic in pr.events review.commands review.plan review.tasks.security review.tasks.performance review.tasks.design review.tasks.test review.tasks.verifier agent.results verified.findings review.completed review.deadlines review.decisions
do
  create "${topic}.dlq" 3
done
echo "topics ready"
