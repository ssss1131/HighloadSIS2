### 08-final

20 virtual users, one scenario after another, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 13382 | 0.98 | 3.07 | 8.79 | 34.96 | 0.0% |
| list_category | 5762 | 1.56 | 6.61 | 50.56 | 64.84 | 0.0% |
| list_all | 7297 | 1.42 | 4.91 | 42.95 | 58.04 | 0.0% |
| list_deep | 4653 | 1.84 | 10.05 | 54.75 | 201.44 | 0.0% |
| create_product | 1741 | 5.69 | 54.28 | 61.73 | 276.82 | 0.0% |
