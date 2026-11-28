### 07-pool-80-direct

all scenarios at the same time, 20 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 862 | 9.81 | 75.91 | 98.19 | 344.91 | 0.0% |
| list_category | 824 | 10.52 | 77.18 | 97.15 | 614.41 | 0.0% |
| list_all | 843 | 10.17 | 76.97 | 98.76 | 472.08 | 0.0% |
| list_deep | 797 | 10.69 | 78.91 | 99.86 | 468.37 | 0.0% |
| create_product | 248 | 83.41 | 184.85 | 287.78 | 741.26 | 0.0% |
