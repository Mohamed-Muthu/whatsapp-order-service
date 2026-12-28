#!/bin/bash
# Milestone 19: runs ONCE, the first time the Kafka server starts.
# It installs Docker and starts the same apache/kafka image as compose.yaml.
# Docker restarts Kafka by itself whenever the server is started again.
set -euxo pipefail

dnf install -y docker
systemctl enable --now docker

# Kafka keeps its data here, on the server's disk. The disk survives
# "stop" and "start", so topics and unread events are kept.
mkdir -p /var/lib/kafka-data
chown 1000:1000 /var/lib/kafka-data      # the user that Kafka runs as inside the image

# The server's private address in the VPC. It stays the same after stop/start.
TOKEN=$(curl -sX PUT http://169.254.169.254/latest/api/token -H "X-aws-ec2-metadata-token-ttl-seconds: 300")
IP=$(curl -s -H "X-aws-ec2-metadata-token: $TOKEN" http://169.254.169.254/latest/meta-data/local-ipv4)

docker run -d --name kafka --restart unless-stopped --network host \
  -v /var/lib/kafka-data:/var/lib/kafka/data \
  -e KAFKA_NODE_ID=1 \
  -e KAFKA_PROCESS_ROLES=broker,controller \
  -e KAFKA_LISTENERS=PLAINTEXT://:9092,CONTROLLER://localhost:9093 \
  -e KAFKA_ADVERTISED_LISTENERS=PLAINTEXT://$IP:9092 \
  -e KAFKA_CONTROLLER_LISTENER_NAMES=CONTROLLER \
  -e KAFKA_LISTENER_SECURITY_PROTOCOL_MAP=CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT \
  -e KAFKA_CONTROLLER_QUORUM_VOTERS=1@localhost:9093 \
  -e KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR=1 \
  -e KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR=1 \
  -e KAFKA_TRANSACTION_STATE_LOG_MIN_ISR=1 \
  -e KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS=0 \
  -e KAFKA_LOG_DIRS=/var/lib/kafka/data \
  -e KAFKA_LOG_RETENTION_HOURS=168 \
  -e KAFKA_HEAP_OPTS="-Xms512m -Xmx512m" \
  apache/kafka:4.1.1

echo "KAFKA SETUP DONE on $IP:9092"
