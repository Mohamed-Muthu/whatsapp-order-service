#!/usr/bin/env bash
# Milestone 23: puts the tested code on AWS. Run by GitHub Actions (.github/workflows/ci.yml),
# after all tests passed, with the order-github-deploy role (scripts/aws/11-github.ps1).
#
#   1. Image: build it and upload it to ECR as git-<commit>, unless it is there already.
#   2. New app version: a copy of the current task definition with only the image changed.
#   3. Switch the order-app service to it:
#        app RUNNING (after start-all)  -> ECS starts the new version, waits until it is healthy,
#                                          then this checks /api/health on the https address.
#                                          A version that keeps crashing is rolled back by ECS,
#                                          and this run FAILS so you see it.
#        app STOPPED (after stop-all)   -> only the version is switched, nothing is started and
#                                          nothing costs money. Your next start-all runs it.
#
# Needs: aws (v2), jq, docker, curl. Settings: AWS_REGION; IMAGE_TAG (default git-<short commit>).
set -euo pipefail

REPO=order-service
CLUSTER=order-cluster
SERVICE=order-app
API=order-api
TAG="${IMAGE_TAG:-git-$(git rev-parse --short=7 HEAD)}"
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"

say()  { echo "== $*"; }
note() { echo "$*"; echo "$*" >> "$SUMMARY"; }
fail() { echo "::error::$*"; echo "**FAILED:** $*" >> "$SUMMARY"; exit 1; }

ACCOUNT=$(aws sts get-caller-identity --output json | jq -r .Account)
REGISTRY="$ACCOUNT.dkr.ecr.$AWS_REGION.amazonaws.com"
IMAGE="$REGISTRY/$REPO:$TAG"

# ------------------------------------------------------------------ 1. image
say "1. Image $REPO:$TAG"
if aws ecr describe-images --repository-name "$REPO" --image-ids "imageTag=$TAG" --output json >/dev/null 2>&1; then
  echo "already in ECR (tags can't be overwritten), not built again"
else
  # The ECR password goes straight from aws to docker, through a pipe: never printed or saved in the log.
  aws ecr get-login-password | docker login --username AWS --password-stdin "$REGISTRY"
  docker build --platform linux/amd64 -t "$IMAGE" .
  docker push "$IMAGE"
  docker logout "$REGISTRY" >/dev/null
  echo "uploaded"
fi

# ------------------------------------------------------------------ 2. new app version
say "2. New app version"
SVC=$(aws ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" --output json 2>/dev/null || echo '{}')
STATUS=$(echo "$SVC" | jq -r '.services[0].status // "MISSING"')
if [ "$STATUS" != "ACTIVE" ]; then
  note "The app is not set up on AWS (no ECS service $SERVICE), so only the image was uploaded."
  note "To set it up once: \`7-app.ps1 $TAG\` on your computer."
  exit 0
fi
DESIRED=$(echo "$SVC" | jq -r '.services[0].desiredCount')
CURRENT=$(echo "$SVC" | jq -r '.services[0].taskDefinition')

# Copy everything 7-app.ps1 set (size, role, secret NAMES, logs), change only the image, and drop
# the fields AWS adds itself (it refuses them when you register).
aws ecs describe-task-definition --task-definition "$CURRENT" --output json \
  | jq --arg img "$IMAGE" '.taskDefinition
      | .containerDefinitions[0].image = $img
      | del(.taskDefinitionArn, .revision, .status, .requiresAttributes, .compatibilities,
            .registeredAt, .registeredBy, .deregisteredAt)' > taskdef.json
NEW=$(aws ecs register-task-definition --cli-input-json file://taskdef.json --output json | jq -r .taskDefinition.taskDefinitionArn)
rm -f taskdef.json
echo "registered $NEW"

# ------------------------------------------------------------------ 3. switch the service
if [ "$DESIRED" = "0" ]; then
  say "3. The app is stopped on AWS: switching the version only, starting nothing"
  aws ecs update-service --cluster "$CLUSTER" --service "$SERVICE" --task-definition "$NEW" --output json >/dev/null
  note "AWS is stopped, so nothing was started (no cost). Your next \`start-all.ps1\` runs **$TAG**."
  exit 0
fi

say "3. The app is running: starting $TAG (the old version keeps answering until it is healthy)"
aws ecs update-service --cluster "$CLUSTER" --service "$SERVICE" --task-definition "$NEW" --output json >/dev/null
echo "waiting until ECS says the new version is healthy (up to 10 minutes)..."
STATE=IN_PROGRESS
for _ in $(seq 1 60); do
  DEP=$(aws ecs describe-services --cluster "$CLUSTER" --services "$SERVICE" --output json \
        | jq -c --arg td "$NEW" '[.services[0].deployments[] | select(.taskDefinition == $td)][0] // {}')
  STATE=$(echo "$DEP" | jq -r '.rolloutState // "GONE"')
  [ "$STATE" = "IN_PROGRESS" ] || break
  sleep 10
done
case "$STATE" in
  COMPLETED) echo "ECS: $TAG is running" ;;
  FAILED|GONE) fail "$TAG did not start, so ECS went back to the old version. Its log: CloudWatch, /ecs/order-app." ;;
  *) fail "$TAG is still starting after 10 minutes. Look in the ECS console (order-cluster, order-app)." ;;
esac

URL=$(aws apigatewayv2 get-apis --output json | jq -r --arg n "$API" '.Items[] | select(.Name == $n) | .ApiEndpoint' | head -1)
[ -n "$URL" ] || fail "no https address found (API $API). Run 7-app.ps1 once."
say "4. Checking $URL/api/health"
for _ in $(seq 1 18); do
  if curl -fsS --max-time 10 "$URL/api/health" 2>/dev/null | grep -q '"UP"'; then
    note "**$TAG is live** at $URL"
    exit 0
  fi
  sleep 10
done
fail "ECS started $TAG, but $URL/api/health does not answer UP. Run 8-app-check.ps1 on your computer."
