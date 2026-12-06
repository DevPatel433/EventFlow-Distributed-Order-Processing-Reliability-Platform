# EventFlow: Distributed Order Processing & Reliability Platform

A backend that accepts customer orders and processes them reliably through asynchronous workers:
inventory reservation, payment, notification. It is designed so that the failure modes of a
distributed system (duplicate requests, crashes, retries, overselling) have explicit, tested answers.

**Stack:** Java 21, Spring Boot 3.4, PostgreSQL 16, Redis, AWS SQS (+DLQ), Flyway, Docker, Terraform,
GitHub Actions, Micrometer/Prometheus/Grafana, OpenTelemetry, JUnit 5, Testcontainers, k6.

## Guarantees and how each is enforced

| Requirement | Mechanism | Proven by |
|---|---|---|
| Order never processed twice | `Idempotency-Key` header + DB unique constraint `(customer_id, idempotency_key)`; request-hash check | `duplicateSubmission_*`, `concurrentDuplicateSubmissions_*`, `sameKeyWithDifferentBody_*` |
| Inventory never oversold | Optimistic locking (`@Version`) + retry loop + DB `CHECK (available >= 0)` | `neverOversells_underConcurrentDemand` |
| Failed payment never yields a completed order | Order state machine; compensation releases reserved stock | `failedPayment_cancelsOrderAndReleasesStock`, `OrderStatusTest` |
| Temporary failures don't lose orders | Transactional outbox, SQS retries with exponential backoff + jitter, DLQ, recovery worker | `transientGatewayFailures_areRetriedUntilTheOrderCompletes` |
| Customers can check status | `GET /api/v1/orders/{id}` (Redis read-through cache, Postgres fallback) | `happyPath_*` |
| Engineers can diagnose failures | Correlation IDs in logs/events, Prometheus metrics + alerts, traces, DLQ admin API, runbook | `docs/RUNBOOK.md` |

## Architecture

```mermaid
flowchart LR
  C[Client] -->|POST /orders + Idempotency-Key| API[Order API]
  API -->|1 tx: order + outbox row| PG[(PostgreSQL)]
  PG --> R[Outbox Relay]
  R --> QI[[inventory queue]]
  QI --> IW[Inventory worker]
  IW -->|tx: reserve + outbox| PG
  R --> QP[[payment queue]]
  QP --> PW[Payment worker]
  PW -->|tx: confirm/fail + outbox| PG
  R --> QN[[notification queue]]
  QN --> NW[Notification worker]
  QI -. max receives .-> DLQ[[DLQs]]
  QP -.-> DLQ
  QN -.-> DLQ
  REC[Recovery worker] -->|re-enqueue stuck orders| PG
  API <-->|status cache| RD[(Redis)]
```

Order lifecycle: `PENDING → INVENTORY_RESERVED → CONFIRMED`, with `REJECTED` (out of stock) and
`PAYMENT_FAILED` (stock released). Design rationale and trade-offs: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

## Run it locally

```bash
docker compose up --build        # Postgres, Redis, LocalStack(SQS), app, Prometheus, Grafana
```
Dev users (override via env): `alice` / `bob` (customers), `admin`. Passwords are in `application.yml` for local use only.

```bash
# 1. admin sets stock
curl -u admin:admin-dev-password -X PUT localhost:8080/api/v1/inventory/WIDGET \
  -H 'Content-Type: application/json' -d '{"available":10,"unitPrice":"4.50"}'

# 2. customer orders (retrying with the same key never duplicates)
curl -i -u alice:alice-dev-password -X POST localhost:8080/api/v1/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-key-0001' \
  -d '{"items":[{"sku":"WIDGET","quantity":2}]}'

# 3. check status
curl -u alice:alice-dev-password localhost:8080/api/v1/orders/<id>
```
Swagger UI: http://localhost:8080/swagger-ui.html · Grafana: http://localhost:3000 (admin/admin) · Prometheus: :9090

### Failure injection (resilience demos)
```bash
# 70% of payment-gateway calls fail transiently; orders still complete via retry + backoff
curl -u admin:admin-dev-password -X PUT localhost:8080/api/v1/admin/chaos \
  -H 'Content-Type: application/json' -d '{"declineRate":0.0,"transientErrorRate":0.7}'
curl -u admin:admin-dev-password localhost:8080/api/v1/admin/dlq                      # DLQ depths
curl -u admin:admin-dev-password -X POST localhost:8080/api/v1/admin/dlq/PAYMENT/redrive
```

## Tests
```bash
mvn test       # fast unit tests (state machine, stock logic, backoff)
mvn verify     # + Testcontainers integration tests (needs Docker): Postgres, Redis, LocalStack SQS
k6 run load-tests/order-flow.js
```

## Deploy to AWS
`infra/terraform` provisions SQS+DLQs+alarms, RDS Postgres, ElastiCache, ECR, ECS Fargate, ALB, IAM (least
privilege), Secrets Manager. `.github/workflows/ci.yml` builds/tests/scans; `deploy.yml` ships via OIDC.
```bash
cd infra/terraform && terraform init && terraform apply -var image=<account>.dkr.ecr.eu-west-2.amazonaws.com/eventflow:bootstrap
```
(Push an initial image to the new ECR repo first, or apply the ECR resource alone with `-target`.)

## Project status: read this before the interview
- The pure logic (state machine, stock rules, backoff) is unit-tested and passes.
- The Spring/AWS wiring and the integration tests were written without access to Maven Central, so they were
  **not compiled or run by the author of this scaffold**. First step on your machine: `mvn verify`. Expect to fix a
  few small compile or config issues; that debugging is part of owning the project.
- `infra/terraform` has not been `terraform validate`d or applied. CI runs validate for you.
- `docs/BENCHMARKS.md` is a template. Run k6 yourself and record real numbers; don't claim any you didn't measure.
- Known limitations are listed honestly in `docs/ARCHITECTURE.md`. Knowing them is a strength in interviews.
