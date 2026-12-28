#!/bin/bash
# Milestone 19: runs ON the Kafka server (sent there by 6-kafka-check.ps1).
# Prints "CHECK RESULT: PASS" only if a message written in THIS run is read back.
# Never prints secrets: this server holds none.
K=/opt/kafka/bin
T="timeout 40"   # no single step may hang for more than 40 seconds

show_problem() {
  echo "== Container state (status, restarts, killed for lack of memory?):"
  docker inspect -f '{{.State.Status}}, restarts: {{.RestartCount}}, out of memory: {{.State.OOMKilled}}' kafka 2>&1
  echo "== Last 30 Kafka log lines:"
  docker logs --tail 30 kafka 2>&1
  echo "== Memory on the server (MB):"
  free -m
}

echo "== 1. Kafka container:"
if ! docker ps -a --filter name=^kafka$ --format '{{.Names}}' 2>/dev/null | grep -q kafka; then
  echo "No Kafka container yet. The server is probably still installing. Last lines of the install log:"
  tail -n 15 /var/log/cloud-init-output.log 2>&1
  echo "CHECK RESULT: NOT READY"
  exit 0
fi
docker ps -a --filter name=^kafka$ --format '{{.Names}}: {{.Status}}'

echo "== 2. Waiting for Kafka to answer on port 9092 (up to 2 minutes):"
ready=0
for i in $(seq 1 24); do
  if (exec 3<>/dev/tcp/127.0.0.1/9092) 2>/dev/null && $T docker exec kafka $K/kafka-topics.sh --bootstrap-server localhost:9092 --list >/dev/null 2>&1; then
    ready=1; break
  fi
  sleep 5
done
if [ $ready -ne 1 ]; then
  echo "Kafka did not answer within 2 minutes."
  show_problem
  echo "CHECK RESULT: NOT READY"
  exit 0
fi
echo "Kafka answers."

echo "== 3. Test topic setup-check:"
$T docker exec kafka $K/kafka-topics.sh --bootstrap-server localhost:9092 --create --if-not-exists \
  --topic setup-check --partitions 1 --replication-factor 1 2>&1 | grep -v WARN
echo "(it exists)"

MSG="hello from milestone 19, $(date -u '+%Y-%m-%d %H:%M:%S') UTC, check $RANDOM$RANDOM"
echo "== 4. Writing: $MSG"
echo "$MSG" | $T docker exec -i kafka $K/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic setup-check 2>&1 | grep -v WARN

echo "== 5. Reading back everything in setup-check:"
OUT=$($T docker exec kafka $K/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic setup-check \
  --from-beginning --timeout-ms 15000 2>/dev/null)
echo "$OUT"

echo "== 6. All topics:"
$T docker exec kafka $K/kafka-topics.sh --bootstrap-server localhost:9092 --list 2>/dev/null

if echo "$OUT" | grep -qF "$MSG"; then
  echo "CHECK RESULT: PASS"
else
  echo "The message written in step 4 did not come back."
  show_problem
  echo "CHECK RESULT: FAIL"
fi
