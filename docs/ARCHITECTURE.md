# Architecture decisions

## ADR-1: Transactional outbox instead of "save, then publish"
**Problem:** saving the order to Postgres then publishing to SQS is a dual write. A crash between the two
loses the event (order stuck forever), and publishing first risks events for orders that never committed.
**Decision:** write the event to an `outbox_events` table in the *same transaction* as the state change.
A relay (`OutboxRelay`) polls `FOR UPDATE SKIP LOCKED` and publishes to SQS, then marks the row published.
**Consequence:** at-least-once delivery (crash after SQS accepts, before commit, re-sends). Accepted because
consumers are idempotent (ADR-2). **Trade-offs:** polling latency (~poll interval); SQS call inside a DB
transaction holds a row lock briefly. Alternatives: CDC/Debezium (more infra), publish-after-commit hooks (still lossy).

## ADR-2: Idempotency at both ends
- **Producer side:** `Idempotency-Key` per customer, enforced by a unique constraint so concurrent duplicates
  race safely in the database. Same key with a different body returns 422 (hash of canonicalised items).
- **Consumer side:** `processed_events(consumer, event_id)` primary key, inserted in the same transaction as the
  business change. Rollback un-marks it, so retries still work. Handlers are also **state-guarded** (act only if
  the order is in the expected status), so a stale or replayed event cannot regress state.

## ADR-3: Optimistic locking for inventory
Reservations are short and conflicts are rare relative to reads, so `@Version` beats holding row locks.
Losers retry (bounded, jittered) against fresh data; exhausting retries throws, and SQS redelivers with backoff.
`CHECK (available >= 0)` guarantees overselling is impossible even if application logic is wrong.
**Trade-off:** a single extremely hot SKU will see retry storms; at that point use `SELECT ... FOR UPDATE` or a
dedicated per-SKU serialiser.

## ADR-4: Choreography with state in Postgres
Workers react to events and each commits `state change + next event` atomically. Events carry only IDs;
workers read current state, so delayed messages cannot overwrite newer data. Payment failure triggers a
**compensating** event (release stock) rather than a distributed transaction.

## ADR-5: Retry, backoff, DLQ, recovery
- Handler throws → consumer extends the message's visibility by `min(max, base·2^(n-1))` with jitter.
- After `maxReceiveCount` deliveries SQS moves it to the DLQ (redrive policy, set by Terraform).
- `DlqService` + admin API inspect/redrive after the root cause is fixed (safe: idempotent consumers).
- `StuckOrderRecovery` is a safety net for orders that stopped progressing (lost/purged message): it re-enqueues
  the current stage's event. Alarm if it ever fires: it means something else failed.

## ADR-6: Redis is an optimisation, never a dependency
Status reads are cached 30s and evicted after commit. All Redis errors fall back to Postgres.

## Graceful shutdown
`server.shutdown=graceful`; `ConsumerManager` is a `SmartLifecycle` that stops polling and drains in-flight
messages before the DB pool closes; ECS `stopTimeout` (60s) exceeds the Spring window (40s).

## Known limitations (deliberate scope cuts)
- Basic auth with in-memory users: a stand-in for OIDC/JWT.
- Standard (not FIFO) queues: no ordering guarantee; correctness relies on state guards, not order.
- Payment is a simulator; a real gateway needs its own idempotency key per charge. The `payments(order_id)`
  unique constraint covers our side only.
- Outbox is never pruned; add a retention job for published rows.
- Single region, default VPC, HTTP-only ALB in the Terraform example.
- Status cache can serve up to 30s-stale data if a read races an eviction.
- Notification is a table write, not a real email/SMS provider.
