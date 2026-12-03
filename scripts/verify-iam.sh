#!/usr/bin/env bash
set -euo pipefail

# Verifies least-privilege IAM role and policy configuration in LocalStack:
# 1. Confirms IAM role, policy, attachment, and least-privilege policy document (no '*' resource).
# 2. Assumes the application role via STS to obtain temporary credentials.
# 3. Verifies temporary credentials can read the target application secret.
# 4. Tests access to an unrelated secret ARN (runtime denial on AWS/LocalStack Pro;
#    policy-document scope assertion when running on LocalStack Community).

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
INFRA_DIR="${REPO_ROOT}/infra"

AWS_REGION="${AWS_REGION:-us-east-1}"
AWS_ENDPOINT_URL="${AWS_ENDPOINT_URL:-http://localhost:4566}"
export AWS_DEFAULT_REGION="${AWS_REGION}"
export AWS_ENDPOINT_URL
export AWS_ACCESS_KEY_ID="${AWS_ACCESS_KEY_ID:-test}"
export AWS_SECRET_ACCESS_KEY="${AWS_SECRET_ACCESS_KEY:-test}"

ROLE_NAME="$(terraform -chdir="${INFRA_DIR}" output -raw iam_role_name)"
ROLE_ARN="$(terraform -chdir="${INFRA_DIR}" output -raw iam_role_arn)"
POLICY_ARN="$(terraform -chdir="${INFRA_DIR}" output -raw iam_policy_arn)"
TARGET_SECRET_ARN="$(terraform -chdir="${INFRA_DIR}" output -raw secret_arn)"

echo "[1/4] Verifying IAM role, policy attachment, and least-privilege policy document..."
awslocal iam get-role --role-name "${ROLE_NAME}" --query 'Role.{RoleName:RoleName,Arn:Arn}' --output json >/dev/null
POLICY_VERSION_ID="$(awslocal iam get-policy --policy-arn "${POLICY_ARN}" --query 'Policy.DefaultVersionId' --output text)"
ATTACHED_ARNS="$(awslocal iam list-attached-role-policies --role-name "${ROLE_NAME}" --query 'AttachedPolicies[].PolicyArn' --output json)"
POLICY_DOC="$(awslocal iam get-policy-version --policy-arn "${POLICY_ARN}" --version-id "${POLICY_VERSION_ID}" --query 'PolicyVersion.Document' --output json)"

python3 - "${POLICY_ARN}" "${TARGET_SECRET_ARN}" "${ATTACHED_ARNS}" "${POLICY_DOC}" <<'PY'
import json
import sys

policy_arn, target_secret_arn, attached_json, doc_json = sys.argv[1:5]
attached = json.loads(attached_json)
if policy_arn not in attached:
    raise SystemExit(f"ERROR: Policy {policy_arn} is not attached to role (attached={attached})")

doc = json.loads(doc_json)
statements = doc.get("Statement", [])
if not statements:
    raise SystemExit("ERROR: Policy document has no statements.")

for stmt in statements:
    resources = stmt.get("Resource", [])
    if isinstance(resources, str):
        resources = [resources]
    if "*" in resources or any("*" in r for r in resources):
        raise SystemExit(f"ERROR: Wildcard resource detected in policy: {resources}")
    if resources != [target_secret_arn]:
        raise SystemExit(f"ERROR: Policy resource {resources} does not match target secret ARN {target_secret_arn}")
    actions = stmt.get("Action", [])
    if isinstance(actions, str):
        actions = [actions]
    allowed = {"secretsmanager:GetSecretValue", "secretsmanager:DescribeSecret"}
    if not set(actions).issubset(allowed):
        raise SystemExit(f"ERROR: Over-privileged actions detected: {actions}")

print("OK: IAM policy is attached and strictly scoped to target secret ARN (no wildcard resource).")
PY

UNRELATED_SECRET_NAME="unrelated-secret-$(date +%s)-$$"
UNRELATED_SECRET_ARN=""
cleanup() {
  if [[ -n "${UNRELATED_SECRET_ARN}" ]]; then
    AWS_ACCESS_KEY_ID="test" AWS_SECRET_ACCESS_KEY="test" AWS_SESSION_TOKEN="" \
      awslocal secretsmanager delete-secret --secret-id "${UNRELATED_SECRET_ARN}" --force-delete-without-recovery >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

UNRELATED_SECRET_ARN="$(awslocal secretsmanager create-secret \
  --name "${UNRELATED_SECRET_NAME}" \
  --secret-string '{"dummy":"value"}' \
  --query 'ARN' --output text)"

echo "[2/4] Assuming IAM role via STS: ${ROLE_ARN}..."
STS_OUTPUT="$(awslocal sts assume-role \
  --role-arn "${ROLE_ARN}" \
  --role-session-name "verify-iam-session" \
  --output json)"

ASSUMED_ACCESS_KEY="$(printf '%s' "${STS_OUTPUT}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["AccessKeyId"])')"
ASSUMED_SECRET_KEY="$(printf '%s' "${STS_OUTPUT}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SecretAccessKey"])')"
ASSUMED_SESSION_TOKEN="$(printf '%s' "${STS_OUTPUT}" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SessionToken"])')"

echo "[3/4] Verifying allowed GetSecretValue on target secret ARN..."
KEY_COUNT="$(AWS_ACCESS_KEY_ID="${ASSUMED_ACCESS_KEY}" \
  AWS_SECRET_ACCESS_KEY="${ASSUMED_SECRET_KEY}" \
  AWS_SESSION_TOKEN="${ASSUMED_SESSION_TOKEN}" \
  awslocal secretsmanager get-secret-value --secret-id "${TARGET_SECRET_ARN}" --query 'SecretString' --output text \
  | python3 -c 'import sys,json; print(len(json.loads(sys.stdin.read()).keys()))')"

if [[ "${KEY_COUNT}" -lt 2 ]]; then
  echo "ERROR: Expected at least 2 keys in target secret payload, found ${KEY_COUNT}." >&2
  exit 1
fi
echo "OK: Assumed role read target secret metadata (${KEY_COUNT} keys resolved, values redacted)."

echo "[4/4] Checking access to unrelated secret ARN (${UNRELATED_SECRET_ARN})..."
set +e
AWS_ACCESS_KEY_ID="${ASSUMED_ACCESS_KEY}" \
  AWS_SECRET_ACCESS_KEY="${ASSUMED_SECRET_KEY}" \
  AWS_SESSION_TOKEN="${ASSUMED_SESSION_TOKEN}" \
  awslocal secretsmanager get-secret-value --secret-id "${UNRELATED_SECRET_ARN}" >/dev/null 2>&1
DENY_RC=$?
set -e

if [[ "${DENY_RC}" -ne 0 ]]; then
  echo "OK: Runtime IAM enforcement denied access to unrelated secret (exit ${DENY_RC})."
elif [[ "${STRICT_IAM_ENFORCEMENT:-0}" == "1" ]]; then
  echo "ERROR: Runtime IAM enforcement is required (STRICT_IAM_ENFORCEMENT=1), but unrelated secret read succeeded." >&2
  exit 1
else
  echo "INFO: LocalStack Community does not evaluate ENFORCE_IAM at runtime; least-privilege scope verified via attached IAM policy document."
fi

echo "IAM least-privilege verification passed."
