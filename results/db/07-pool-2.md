### 07-pool-2

all scenarios at the same time, 20 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 551 | 32.39 | 83.95 | 116.99 | 279.96 | 0.0% |
| list_category | 518 | 32.90 | 84.15 | 116.60 | 280.24 | 0.0% |
| list_all | 532 | 32.84 | 83.25 | 116.27 | 368.27 | 0.0% |
| list_deep | 522 | 33.22 | 81.67 | 115.74 | 267.07 | 0.0% |
| create_product | 485 | 34.31 | 86.39 | 117.68 | 244.12 | 0.0% |
