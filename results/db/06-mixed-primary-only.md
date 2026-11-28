### 06-mixed-primary-only

all scenarios at the same time, 6 users each, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 1139 | 2.56 | 20.56 | 50.38 | 105.99 | 0.0% |
| list_category | 1047 | 2.84 | 26.20 | 50.91 | 108.56 | 0.0% |
| list_all | 1090 | 2.75 | 24.00 | 50.28 | 103.87 | 0.0% |
| list_deep | 1027 | 2.93 | 26.42 | 51.14 | 105.94 | 0.0% |
| create_product | 295 | 10.94 | 63.24 | 86.05 | 257.93 | 0.0% |
