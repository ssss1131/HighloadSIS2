### 07-pool-80-pgbouncer

all scenarios at the same time, 20 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 882 | 15.59 | 52.18 | 68.42 | 212.47 | 0.0% |
| list_category | 858 | 16.11 | 52.61 | 69.34 | 211.22 | 0.0% |
| list_all | 865 | 15.88 | 52.52 | 69.01 | 213.77 | 0.0% |
| list_deep | 856 | 16.39 | 53.21 | 68.30 | 204.76 | 0.0% |
| create_product | 452 | 36.64 | 80.11 | 113.34 | 284.59 | 0.0% |
