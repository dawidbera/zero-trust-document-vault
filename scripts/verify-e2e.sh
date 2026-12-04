#!/usr/bin/env bash
set -euo pipefail

# End-to-end Zero-Trust smoke test:
# Docker Compose (LocalStack + PostgreSQL) -> Terraform -> IAM check -> STS AssumeRole
# -> Spring Boot startup (no static DB password) -> /actuator/health & /api/documents.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
COMPOSE_FILE="${REPO_ROOT}/docker-compose.yml"
INFRA_DIR="${REPO_ROOT}/infra"
BACKEND_DIR="${REPO_ROOT}/backend"

pick_free_port() {
  local start_port="$1"
  python3 - "$start_port" <<'PY'
import socket
import sys

port = int(sys.argv[1])
for candidate in range(port, port + 50):
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        try:
            s.bind(("0.0.0.0", candidate))
            print(candidate)
            sys.exit(0)
        except OSError:
            continue
raise SystemExit(f"No free port found starting from {port}")
PY
}

# Tear down any stale compose containers from this repo before allocating free host ports.
docker compose -f "${COMPOSE_FILE}" down -v >/dev/null 2>&1 || true

LOCALSTACK_PORT="${LOCALSTACK_PORT:-$(pick_free_port 4566)}"
POSTGRES_PORT="${POSTGRES_PORT:-$(pick_free_port 5432)}"
SERVER_PORT="${SERVER_PORT:-$(pick_free_port 8080)}"
AWS_REGION="${AWS_REGION:-us-east-1}"
POSTGRES_DB="${POSTGRES_DB:-document_vault}"
POSTGRES_USER="${POSTGRES_USER:-vault_app}"
POSTGRES_PASSWORD="$(openssl rand -hex 16)"

export LOCALSTACK_PORT POSTGRES_PORT SERVER_PORT AWS_REGION POSTGRES_DB POSTGRES_USER POSTGRES_PASSWORD
export AWS_DEFAULT_REGION="${AWS_REGION}"
export AWS_ENDPOINT_URL="http://localhost:${LOCALSTACK_PORT}"
export AWS_ACCESS_KEY_ID="${AWS_ACCESS_KEY_ID:-test}"
export AWS_SECRET_ACCESS_KEY="${AWS_SECRET_ACCESS_KEY:-test}"

APP_LOG="$(mktemp)"
APP_PID=""
cleanup() {
  if [[ -n "${APP_PID}" ]] && kill -0 "${APP_PID}" 2>/dev/null; then
    kill "${APP_PID}" >/dev/null 2>&1 || true
    wait "${APP_PID}" >/dev/null 2>&1 || true
  fi
  rm -f "${APP_LOG}"
  if [[ "${E2E_KEEP_STACK:-0}" != "1" ]]; then
    docker compose -f "${COMPOSE_FILE}" down -v >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

echo "[1/7] Starting LocalStack (port ${LOCALSTACK_PORT}) and PostgreSQL (port ${POSTGRES_PORT})..."
docker compose -f "${COMPOSE_FILE}" up -d --wait

echo "[2/7] Provisioning AWS Secrets Manager and IAM resources via Terraform..."
terraform -chdir="${INFRA_DIR}" init -input=false >/dev/null
TF_VAR_aws_region="${AWS_REGION}" \
TF_VAR_localstack_endpoint="${AWS_ENDPOINT_URL}" \
TF_VAR_db_host="localhost" \
TF_VAR_db_port="${POSTGRES_PORT}" \
TF_VAR_db_name="${POSTGRES_DB}" \
TF_VAR_db_username="${POSTGRES_USER}" \
TF_VAR_db_password="${POSTGRES_PASSWORD}" \
  terraform -chdir="${INFRA_DIR}" apply -auto-approve -input=false >/dev/null

echo "[3/7] Verifying least-privilege IAM role and policy..."
"${SCRIPT_DIR}/verify-iam.sh"

echo "[4/7] Building Spring Boot application JAR..."
mvn -f "${BACKEND_DIR}/pom.xml" -B -q package -DskipTests
JAR_PATH="$(find "${BACKEND_DIR}/target" -maxdepth 1 -name 'document-vault-*.jar' ! -name '*.original' | head -n 1)"
if [[ -z "${JAR_PATH}" ]]; then
  echo "ERROR: Packaged Spring Boot JAR not found under ${BACKEND_DIR}/target." >&2
  exit 1
fi

echo "[5/7] Assuming IAM role via STS and starting Spring Boot on port ${SERVER_PORT}..."
ROLE_ARN="$(terraform -chdir="${INFRA_DIR}" output -raw iam_role_arn)"
STS_JSON="$(awslocal sts assume-role --role-arn "${ROLE_ARN}" --role-session-name "e2e-runtime" --output json)"
ASSUMED_KEY="$(printf '%s' "${STS_JSON}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["AccessKeyId"])')"
ASSUMED_SECRET="$(printf '%s' "${STS_JSON}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SecretAccessKey"])')"
ASSUMED_TOKEN="$(printf '%s' "${STS_JSON}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SessionToken"])')"

# Clear POSTGRES_PASSWORD from the Spring Boot process environment to prove DB auth
# comes solely from AWS Secrets Manager via STS temporary credentials.
env -u POSTGRES_PASSWORD \
  AWS_ACCESS_KEY_ID="${ASSUMED_KEY}" \
  AWS_SECRET_ACCESS_KEY="${ASSUMED_SECRET}" \
  AWS_SESSION_TOKEN="${ASSUMED_TOKEN}" \
  AWS_REGION="${AWS_REGION}" \
  AWS_ENDPOINT_URL="${AWS_ENDPOINT_URL}" \
  DB_HOST="localhost" \
  DB_PORT="${POSTGRES_PORT}" \
  DB_NAME="${POSTGRES_DB}" \
  SERVER_PORT="${SERVER_PORT}" \
  java -jar "${JAR_PATH}" </dev/null >"${APP_LOG}" 2>&1 &
APP_PID=$!

echo "[6/7] Waiting for /actuator/health to report UP..."
HEALTH_URL="http://localhost:${SERVER_PORT}/actuator/health"
HEALTH_READY=0
for _ in $(seq 1 40); do
  if ! kill -0 "${APP_PID}" 2>/dev/null; then
    echo "ERROR: Spring Boot exited unexpectedly. Log tail:" >&2
    tail -n 40 "${APP_LOG}" >&2
    exit 1
  fi
  if curl -fsS --max-time 3 "${HEALTH_URL}" >/dev/null 2>&1; then
    HEALTH_READY=1
    break
  fi
  sleep 1
done

if [[ "${HEALTH_READY}" -ne 1 ]]; then
  echo "ERROR: Spring Boot health endpoint did not become ready within 40s. Log tail:" >&2
  tail -n 40 "${APP_LOG}" >&2
  exit 1
fi

HEALTH_PAYLOAD="$(curl -fsS --max-time 5 "${HEALTH_URL}")"
python3 - "${HEALTH_PAYLOAD}" <<'PY'
import json
import sys

payload = json.loads(sys.argv[1])
if payload.get("status") != "UP":
    raise SystemExit(f"ERROR: Overall health status is not UP: {payload}")
db_status = payload.get("components", {}).get("db", {}).get("status")
if db_status != "UP":
    raise SystemExit(f"ERROR: Database health status is not UP: {payload}")
print("OK: /actuator/health reported overall=UP and db=UP.")
PY

echo "[7/7] Verifying /api/documents POST + GET round-trip and redacted logs..."
CREATED_JSON="$(curl -fsS -X POST "http://localhost:${SERVER_PORT}/api/documents" \
  -H "Content-Type: application/json" \
  -d '{"title":"E2E Zero-Trust Record","classification":"CONFIDENTIAL","contentHash":"sha256:e2e001"}')"
CREATED_ID="$(printf '%s' "${CREATED_JSON}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["id"])')"

LIST_JSON="$(curl -fsS "http://localhost:${SERVER_PORT}/api/documents")"
python3 - "${CREATED_ID}" "${LIST_JSON}" <<'PY'
import json
import sys

target_id = sys.argv[1]
items = json.loads(sys.argv[2])
if not any(item.get("id") == target_id for item in items):
    raise SystemExit(f"ERROR: Created document {target_id} not found in GET /api/documents response.")
print(f"OK: Document {target_id} persisted and retrieved via PostgreSQL.")
PY

if ! grep -q "resolvedFromSecretsManager=true" "${APP_LOG}"; then
  echo "ERROR: Expected SecretsBootstrapLogger confirmation not found in application logs." >&2
  exit 1
fi
if grep -qF "${POSTGRES_PASSWORD}" "${APP_LOG}"; then
  echo "ERROR: Runtime database password leaked into application logs!" >&2
  exit 1
fi

echo "OK: SecretsBootstrapLogger confirmed Zero-Trust bootstrap with zero credential leakage."
echo "End-to-end Zero-Trust verification PASSED."
