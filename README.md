# Task Processor

Async task processing with Java 21 / Spring Boot, SQS, and DynamoDB. Two services communicate via two SQS queues; state is stored in DynamoDB.

POST /tasks → task-manager → SQS (tasks-queue)
→ task-worker → SQS (results-queue)
→ task-manager → DynamoDB
---

## Prerequisites

- Java 21, Maven 3.9+
- Docker
- Terraform 1.5+

---

## Running Locally

**1. Start LocalStack**
```bash
cd infra && docker compose up -d
```

**2. Provision infrastructure**
```bash
cd infra
terraform init
terraform apply -auto-approve
```
Creates: `tasks-queue`, `results-queue` (SQS), `tasks` table (DynamoDB).

**3. Build**
```bash
mvn clean package -DskipTests
```

**4. Run (two terminals)**
```bash
java -jar task-manager-service/target/task-manager-service-*.jar
java -jar task-worker/target/task-worker-*.jar
```

---

## API & Examples

**Submit a task — POST /tasks → 202**
```bash
# Calculate interest
curl -X POST http://localhost:8080/tasks \
  -H "Content-Type: application/json" \
  -d '{"type":"calculate_interest","payload":{"principal":1000,"annualRate":0.015,"days":90}}'

# Convert currency
curl -X POST http://localhost:8080/tasks \
  -H "Content-Type: application/json" \
  -d '{"type":"convert_currency","payload":{"amount":150,"fromCurrency":"EUR","toCurrency":"USD"}}'
```
```json
{ "taskId": "3f2a1b4c-...", "status": "PENDING" }
```

**Check result — GET /tasks/{taskId} → 200**
```bash
curl http://localhost:8080/tasks/3f2a1b4c-...
```
```json
{
  "taskId": "3f2a1b4c-...",
  "type": "CALCULATE_INTEREST",
  "status": "COMPLETED",
  "result": { "interest": 3.698630 }
}
```

Supported currency pairs: `EUR↔USD`, `EUR↔GBP`.

---

## Tests

```bash
cd task-manager-service && ./mvnw test
cd task-worker && ./mvnw test
```

---

## Why Java / Spring Boot

Java 21 + Spring Boot for a few deliberate reasons: the AWS SDK v2 has first-class support for SQS and DynamoDB with async clients, credential chain, and endpoint override — no extra glue needed for LocalStack. Spring Boot's dependency injection makes the `TaskHandler` interface a clean extension point; adding a new task type is one class, open/closed by default. Java 21 also gives us virtual threads as a zero-config improvement for the I/O-heavy polling loops if throughput becomes a concern. Kotlin was considered but the team familiarity and tooling around Java + Spring made it the safer choice for a time-boxed task.

---

## Scalability & Reliability

- Workers scale horizontally — SQS ensures each message is processed by exactly one consumer
- Stateless REST service scales behind a load balancer
- DynamoDB on `PAY_PER_REQUEST` scales automatically
- Visibility timeout (30 s) retries tasks if a worker crashes before completion
- Messages are only deleted after the result is published

**Concerns:**
- No DLQ — a poison-pill message retries forever; fix with `maxReceiveCount=3` + DLQ
- SQS is at-least-once, so duplicate processing is possible under network failures
- Result polling is pull-based (2 s interval); latency could be reduced with SNS push

---

## Security

- No authentication on the API — would add API Gateway + JWT
- Input validation is minimal — would add `@DecimalMin`, payload schema validation per task type

---

## What I'd Centralise (Application Framework perspective)

1. **AWS client config** — `AwsClientConfig` is duplicated in both services. A shared Spring Boot starter handles this once.
2. **SQS polling lifecycle** — poll → deserialise → process → publish → delete is the same pattern everywhere. A `SqsMessageProcessor<T>` abstraction lets teams only write `process()`.
3. **Observability** — structured logging, OpenTelemetry tracing, and MDC correlation IDs should come from the framework, not each service.
4. **Task lifecycle** — `PENDING→COMPLETED/FAILED` with DynamoDB is reusable. A `task-framework` library could own the plumbing; teams implement `TaskHandler<I,O>`.

---

## Assumptions

- LocalStack replaces real AWS — no AWS account needed
- FX rates are hardcoded (4 pairs); a real service would call a live rates API
- Task type names are case-insensitive (`convert-currency` = `CONVERT_CURRENCY`)

---

## With More Time

- Add a DLQ for both queues
- Rate limiting — throttle the POST /tasks endpoint (e.g. per-client API key) to prevent abuse
- Idempotency — allow clients to retry POST /tasks with the same idempotency key without creating duplicate tasks
- Integration tests with Testcontainers + LocalStack
- OpenAPI / Swagger UI
- Live FX rates with a short-lived cache
