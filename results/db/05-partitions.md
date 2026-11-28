### 05-partitions

20 virtual users, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 14292 | 0.92 | 2.80 | 8.54 | 35.32 | 0.0% |
| list_category | 5855 | 1.62 | 6.36 | 49.90 | 79.67 | 0.0% |
| list_all | 7319 | 1.44 | 5.06 | 42.39 | 61.20 | 0.0% |
| list_deep | 4965 | 1.79 | 7.94 | 54.92 | 77.27 | 0.0% |
| create_product | 1949 | 4.95 | 54.28 | 61.58 | 237.23 | 0.0% |
