# Incident runbook

Every alert links here. Always start with: **what changed, and is the customer impact growing?**
Find a request end-to-end by its `X-Correlation-Id` (returned on every response, present in all logs and events).

## Outbox backlog
*Alert: `OutboxBacklog`, `OutboxPublishFailures`.* Events are saved but not reaching SQS; orders sit in PENDING.
1. `eventflow_outbox_publish_failures_total` rising → SQS/IAM/network problem. Check app logs for "Failed to publish outbox event".
2. Check IAM task role has `sqs:SendMessage`; check SQS service health; check security group egress.
3. Query: `select count(*), min(created_at) from outbox_events where published_at is null;`
4. No action needed once SQS recovers: the relay drains the backlog; consumers dedupe any re-sends.

## Consumer failures and DLQ growth
*Alert: `HighConsumerFailureRate`, CloudWatch `*-dlq-not-empty`.*
1. Which consumer? `eventflow_events_processed_total{result="failed"}` by `consumer`.
2. Read the exception in logs (filter by consumer name). Transient (gateway/DB) vs. poison (bug/bad data)?
3. `GET /api/v1/admin/dlq` for depths.
4. **Fix the cause first**, then `POST /api/v1/admin/dlq/{INVENTORY|PAYMENT|NOTIFICATION}/redrive?max=100`.
   Redriving before the fix just refills the DLQ.
5. Verify affected orders reach a terminal state (query below).

## Stuck orders
*Alert: `StuckOrdersRecovered`.* The recovery worker re-enqueued events, so something dropped them.
```sql
select id, status, updated_at from orders
where status in ('PENDING','INVENTORY_RESERVED') and updated_at < now() - interval '5 minutes';
```
Trigger manually: `POST /api/v1/admin/recovery/run`. Then find *why* events were lost (purged queue? DLQ ignored? outage?).

## Suspected oversell / stock mismatch
Invariant: `available + reserved + sold = initial`. Reservations are the audit trail.
```sql
select i.sku, i.available, i.reserved,
       coalesce(sum(r.quantity) filter (where r.status='RESERVED'),0) as open_reservations
from inventory i left join inventory_reservations r on r.sku = i.sku
group by i.sku, i.available, i.reserved
having i.reserved <> coalesce(sum(r.quantity) filter (where r.status='RESERVED'),0);
```
Any row returned is a bug: capture it and the related events. `available < 0` is impossible (CHECK constraint).

## Payment gateway degraded
Expect `failed` results on the `payment` consumer and growing retry delays; orders stay INVENTORY_RESERVED, not lost.
Stock is held meanwhile. If the outage is long, consider lowering `max-receive-count` impact by redriving after recovery.

## Latency / 5xx on the API
Grafana "POST /orders latency" and "HTTP 5xx ratio". Check Hikari pool saturation (`hikaricp_connections_active`),
RDS CPU/connections, then traces (OTLP) for the slow span.

## Rollback
ECS deployment circuit breaker rolls back automatically when tasks fail health checks. Manual: re-run the deploy workflow
with the previous tag. Flyway migrations must be backward compatible with the previous app version.
