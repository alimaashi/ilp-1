#!/usr/bin/env bash
# Runs the system tests (S1-S3) against the Docker image, started the same way
# as the auto-marker: SERVER_PORT / ORDER_STORAGE_FILE env vars and a dynamic
# host port. Run from the project root (where the Dockerfile and pom.xml are).
set -euo pipefail

NAME=ilp-system-test
IMAGE=ilp:cw1

echo "== Building jar and image"
mvn -q clean package -DskipTests
docker build -q -t "$IMAGE" .

echo "== Starting container"
docker rm -f "$NAME" >/dev/null 2>&1 || true
docker run -d --name "$NAME" \
  -e SERVER_PORT=8080 \
  -e ORDER_STORAGE_FILE=/app/data/orders.json \
  -p 0:8080 "$IMAGE" >/dev/null
trap 'docker rm -f "$NAME" >/dev/null 2>&1 || true' EXIT

HOST_PORT=$(docker port "$NAME" 8080 | head -n 1 | awk -F: '{print $NF}')
BASE="http://localhost:$HOST_PORT"
echo "   service under test: $BASE"

echo "== Waiting for /actuator/health"
for _ in $(seq 1 60); do
  if curl -s "$BASE/actuator/health" | grep -q '"status":"UP"'; then
    echo "   service is UP"
    break
  fi
  sleep 1
done
curl -s "$BASE/actuator/health" | grep -q '"status":"UP"' || {
  echo "Service did not become healthy. Container log:"; docker logs "$NAME"; exit 1;
}

echo "== Running system tests"
SYSTEM_TEST_BASE_URL="$BASE" \
SYSTEM_TEST_CONTAINER="$NAME" \
SYSTEM_TEST_STORE_FILE=/app/data/orders.json \
  mvn test -Dtest=SystemTest
