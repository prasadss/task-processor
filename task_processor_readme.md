# Task Processor

Async task processing system using **Java 21, Spring Boot, AWS SQS, and DynamoDB**.

---

## Architecture

POST /tasks → task-manager → SQS (tasks-queue)  
→ task-worker → SQS (results-queue)  
→ task-manager → DynamoDB

---

## Services

### task-manager (port 8080)
- Accepts tasks via REST
- Stores task in DynamoDB
- Sends task to SQS
- Polls results queue and updates status

### task-worker (port 8081)
- Reads tasks from SQS
- Processes tasks via handlers
- Sends results back to SQS

---

## Infrastructure
- LocalStack for local AWS
- Terraform creates:
  - `tasks-queue`
  - `results-queue`
  - `tasks` table (DynamoDB)

---

## API

### POST /tasks → 202 Accepted
```json
{ "taskId": "uuid", "status": "PENDING" }
```

### GET /tasks/{taskId}
```json
{
  "taskId": "uuid",
  "status": "COMPLETED",
  "result": { ... }
}
```

---

## Scalability
- Workers scale horizontally as SQS distributes load
- Manager is stateless and can scale easily
- DynamoDB auto-scales

---

## Reliability
- At-least-once delivery with SQS
- Retry through visibility timeout
- Failed tasks marked as `FAILED`

---

## Improvements
- Add DLQ to avoid infinite retries
- Add idempotency for duplicate handling
- Add authentication for API security
- Add observability with logs and metrics
- Use IAM / Secrets Manager instead of hardcoded credentials

---

## Why Java + Spring Boot
- Mature ecosystem
- Strong AWS SDK support
- Clean and extensible architecture
