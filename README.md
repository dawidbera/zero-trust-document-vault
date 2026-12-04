# Zero-Trust Document Vault

A Zero-Trust Spring Boot service that eliminates static database passwords and static AWS credentials from application configuration. Instead, `document-vault` assumes a least-privilege IAM role via AWS STS and bootstraps PostgreSQL credentials at startup directly from AWS Secrets Manager (emulated locally with LocalStack and provisioned via Terraform).

![Zero-Trust Document Vault Demo](docs/assets/demo.gif)

## Architecture Overview

- **Zero Static Credentials:** [application.yml](backend/src/main/resources/application.yml) defines `spring.application.name=document-vault` and `spring.config.import=aws-secretsmanager:${spring.application.name}` without any `spring.datasource.password` property.
- **Infrastructure as Code:** Terraform ([secrets.tf](infra/secrets.tf), [iam.tf](infra/iam.tf)) provisions the `document-vault` secret in Secrets Manager, an IAM workload role (`document-vault-app-role`), and a least-privilege IAM policy (`document-vault-secrets-read-policy`) scoped strictly to that secret ARN.
- **Short-Lived Identity:** At runtime, the service authenticates using temporary STS `AssumeRole` credentials (`AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`) resolved through the AWS SDK v2 default credentials chain.
- **Redacted Startup Audit:** [SecretsBootstrapLogger](backend/src/main/java/com/vault/documentvault/config/SecretsBootstrapLogger.java) verifies that `spring.datasource.username` and `spring.datasource.password` originated from an AWS Secrets Manager property source and logs a redacted confirmation without exposing secret values.

```mermaid
flowchart LR
    TF[Terraform CLI] -->|Provisions secret & IAM| LS_SM[LocalStack Secrets Manager]
    TF -->|Creates role & scoped policy| LS_IAM[LocalStack IAM / STS]

    Runner[Operator / Workload Runner] -->|1. sts:AssumeRole| LS_STS[LocalStack STS]
    LS_STS -->|2. Temporary credentials| App[Spring Boot: document-vault]

    App -->|3. ConfigData import| SCAWS[Spring Cloud AWS Secrets Manager]
    SCAWS -->|4. GetSecretValue| LS_SM
    LS_SM -->|5. DB username & password| App

    App -->|6. JDBC / HikariCP| PG[(PostgreSQL: document_vault)]
    Client[HTTP Client] -->|REST & Actuator| App
```

## Startup & Request Lifecycle

```mermaid
sequenceDiagram
    autonumber
    participant TF as Terraform
    participant STS as LocalStack STS / IAM
    participant SM as LocalStack Secrets Manager
    participant Boot as Spring Boot (ConfigData + JPA)
    participant DB as PostgreSQL

    TF->>SM: Create secret "document-vault" + version JSON
    TF->>STS: Create IAM role + least-privilege policy (GetSecretValue, DescribeSecret)
    Boot->>STS: Request temporary session credentials (AssumeRole)
    STS-->>Boot: AccessKeyId, SecretAccessKey, SessionToken
    Boot->>SM: GetSecretValue(SecretId="document-vault")
    SM-->>Boot: JSON payload (spring.datasource.username, spring.datasource.password)
    Boot->>DB: Initialize HikariPool & JPA EntityManagerFactory
    DB-->>Boot: Connection verified (schema "documents" ready)
    Boot->>Boot: SecretsBootstrapLogger logs resolvedFromSecretsManager=true (values=REDACTED)
```

## Database Schema

```mermaid
erDiagram
    DOCUMENTS {
        uuid id PK
        varchar title "NOT NULL, max 200"
        varchar classification "NOT NULL, max 50"
        varchar content_hash "NOT NULL, max 128"
        timestamptz created_at "NOT NULL, immutable"
    }
```

## API Contracts

### `GET /actuator/health`

Verifies application and PostgreSQL datasource connectivity.

- **Response (`200 OK`):**

```json
{
  "status": "UP",
  "components": {
    "db": {
      "status": "UP"
    }
  }
}
```

### `POST /api/documents`

Registers a new document metadata record in PostgreSQL.

- **Request Body (`application/json`):**

```json
{
  "title": "Zero-Trust Architecture Blueprint",
  "classification": "CONFIDENTIAL",
  "contentHash": "sha256:9f86d081884c7d659a2feaa0c55ad015"
}
```

- **Response (`201 Created`):** Returns `Location: /api/documents/{id}` header and JSON body matching `DocumentResponse`:

```json
{
  "id": "a9115395-e6c8-4d3c-b0fb-06e2f15fe049",
  "title": "Zero-Trust Architecture Blueprint",
  "classification": "CONFIDENTIAL",
  "contentHash": "sha256:9f86d081884c7d659a2feaa0c55ad015",
  "createdAt": "2026-12-03T22:11:45.123456Z"
}
```

### `GET /api/documents`

Returns all persisted documents ordered by `createdAt` descending (`200 OK`, JSON array of `DocumentResponse`).

### `GET /api/documents/{id}`

Returns a single document by UUID (`200 OK`), or `404 Not Found` if missing.

### Error Payload Format (`ApiErrorResponse`)

Validation failures (`400 Bad Request`) and missing resources (`404 Not Found`) return:

```json
{
  "timestamp": "2026-12-03T22:11:46.000000Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Validation failed for document request",
  "path": "/api/documents",
  "details": [
    "title: title must not be blank"
  ]
}
```

## Local Setup & Usage

### Prerequisites

- Java 21 and Maven 3.8+
- Terraform `>= 1.6.0`
- Docker & Docker Compose
- `aws` CLI and `awslocal` (for local IAM/STS verification)

### 1. Local Environment Templates

Copy the example templates to gitignored local files if running commands manually:

```bash
cp .env.example .env
cp infra/terraform.tfvars.example infra/terraform.tfvars
```

> [!IMPORTANT]
> Never commit `.env` or `*.tfvars` files. Pass database credentials at runtime via environment variables (`POSTGRES_PASSWORD` / `TF_VAR_db_password`) or gitignored local override files only.

### 2. Provision Infrastructure (LocalStack)

```bash
make up
make tf-init
TF_VAR_db_password="<runtime-dev-password>" make tf-apply
./scripts/verify-iam.sh
```

> [!NOTE]
> `docker-compose.yml` sets `ENFORCE_IAM=1`. LocalStack Community edition does not evaluate IAM policies at runtime during Secrets Manager calls, so `scripts/verify-iam.sh` validates both STS `AssumeRole` + secret retrieval and the attached IAM policy document to assert that `Resource` is strictly scoped to the single secret ARN with no `*` wildcard.

### 3. Run Application with Assumed Role Credentials

```bash
ROLE_ARN=$(terraform -chdir=infra output -raw iam_role_arn)
STS_JSON=$(awslocal sts assume-role --role-arn "$ROLE_ARN" --role-session-name local-dev --output json)
export AWS_ACCESS_KEY_ID=$(echo "$STS_JSON" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["AccessKeyId"])')
export AWS_SECRET_ACCESS_KEY=$(echo "$STS_JSON" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SecretAccessKey"])')
export AWS_SESSION_TOKEN=$(echo "$STS_JSON" | python3 -c 'import sys,json; print(json.load(sys.stdin)["Credentials"]["SessionToken"])')
export AWS_ENDPOINT_URL=http://localhost:4566

make build
java -jar backend/target/document-vault-0.1.0-SNAPSHOT.jar
```

## Verification

| Check | Command | Scope |
| --- | --- | --- |
| Static config, Terraform & Maven suite | `make verify` | Compose config, `terraform fmt -check`, `terraform validate`, unit tests (`*Test`), and Testcontainers integration tests (`ZeroTrustSecretsBootstrapIT`) |
| Live end-to-end Zero-Trust smoke test | `make verify-e2e` | Spins up Compose stack on free ports, runs `terraform apply`, verifies IAM/STS, starts Spring Boot with STS temp credentials and no `POSTGRES_PASSWORD`, checks `/actuator/health`, `/api/documents`, and log redaction |
| IAM least-privilege verification | `./scripts/verify-iam.sh` | Verifies role, policy attachment, strict ARN scope, STS `assume-role`, and secret retrieval |

## Troubleshooting

- **Host port conflicts (`4566`, `5432`, `8080`):** Override `LOCALSTACK_PORT`, `POSTGRES_PORT`, and `SERVER_PORT` environment variables (and `AWS_ENDPOINT_URL` / `DB_PORT` for the backend). `make verify-e2e` automatically picks free host ports when defaults are occupied.
- **`ConfigDataResourceNotFoundException` on startup:** Ensure LocalStack is running, `terraform apply` has created the `document-vault` secret, and `AWS_ENDPOINT_URL` matches the running LocalStack port.
- **Testcontainers Docker API version mismatch:** `backend/pom.xml` pins `testcontainers.version` to `1.21.4` for compatibility with Docker Engine 29+.
