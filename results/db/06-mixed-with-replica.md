### 06-mixed-with-replica

all scenarios at the same time, 6 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 1180 | 3.19 | 13.18 | 37.08 | 97.43 | 0.0% |
| list_category | 1121 | 3.43 | 14.05 | 37.03 | 78.08 | 0.0% |
| list_all | 1142 | 3.40 | 13.95 | 36.56 | 78.63 | 0.0% |
| list_deep | 1081 | 3.56 | 14.48 | 38.01 | 106.04 | 0.0% |
| create_product | 729 | 6.22 | 18.31 | 31.43 | 329.86 | 0.0% |
