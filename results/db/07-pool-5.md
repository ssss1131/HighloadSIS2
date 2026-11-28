### 07-pool-5

all scenarios at the same time, 20 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 726 | 21.35 | 72.60 | 127.10 | 570.36 | 0.0% |
| list_category | 725 | 21.49 | 71.92 | 121.61 | 543.34 | 0.0% |
| list_all | 728 | 21.61 | 70.83 | 123.39 | 531.09 | 0.0% |
| list_deep | 707 | 22.05 | 72.61 | 126.48 | 520.46 | 0.0% |
| create_product | 613 | 24.94 | 77.64 | 140.02 | 607.69 | 0.0% |
