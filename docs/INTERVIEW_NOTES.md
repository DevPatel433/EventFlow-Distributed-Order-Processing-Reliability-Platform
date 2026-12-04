# Questions you should be able to answer about this project
1. What happens if the app crashes right after committing the order but before publishing to SQS? *(outbox)*
2. What if SQS accepts the message but the relay crashes before marking it published? *(duplicate → idempotent consumer)*
3. Two identical requests arrive at the same millisecond. Walk through it. *(unique constraint, catch + re-read)*
4. Why optimistic locking, and when would you switch to pessimistic? *(ADR-3)*
5. Why do events carry IDs instead of full payloads? *(stale data, state guards)*
6. Exactly-once vs at-least-once: what are you actually guaranteeing? *(at-least-once delivery + idempotent effects)*
7. Why a DLQ, and why not redrive immediately? *(poison messages; fix cause first)*
8. How would you scale this 100x? *(partition hot SKUs, split relay/consumers into separate services, FIFO or per-order keys, read replicas, CDC instead of polling)*
9. What would you change before production? *(limitations section of ARCHITECTURE.md)*
10. How did you verify AI-generated code? *(docs/AI_USAGE.md, with concrete bugs you found)*

Amazon-style stories this supports: **Ownership** (runbook, alarms), **Dive Deep** (outbox/idempotency
reasoning, a real bug you debugged), **Insist on the Highest Standards** (tests that prove guarantees),
**Bias for Action** (shipping a 21-day scoped MVP and listing the cuts honestly).
