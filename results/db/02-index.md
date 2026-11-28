### 02-index

20 virtual users, 20s per scenario

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 15135 | 0.83 | 2.66 | 9.20 | 42.79 | 0.0% |
| list_category | 6421 | 1.40 | 6.35 | 49.82 | 72.07 | 0.0% |
| list_all | 7592 | 1.23 | 5.01 | 44.90 | 73.53 | 0.0% |
| list_deep | 16 | 2006.37 | 2199.96 | 2297.52 | 2405.77 | 96.3% |
| create_product | 2725 | 3.53 | 41.87 | 56.38 | 131.33 | 0.0% |
