# Benchmarks (TEMPLATE: replace with your measured results)

No numbers are included on purpose. Run the test, record what you measure, and only quote that.

## Method
- Environment: (instance types, DB size, region, local vs AWS)
- Script: `load-tests/order-flow.js` (ramping arrival rate; 10% duplicate retries; polls to terminal state)
- Config: consumer threads, Hikari pool size, outbox poll interval, payment decline/transient rates

## Results
| Scenario | Target rate | p50 | p95 | p99 | Error % | End-to-end p95 (accepted→terminal) |
|---|---|---|---|---|---|---|
| Baseline | | | | | | |
| 2x consumers | | | | | | |
| Chaos: 30% transient payment errors | | | | | | |
| Kill one app task mid-test | | | | | | |

## Findings
- Bottleneck identified (evidence: which metric/trace):
- Change made and measured improvement:
- Invariant checks after the run (no oversell, no duplicate orders, outbox drained, DLQ empty):
