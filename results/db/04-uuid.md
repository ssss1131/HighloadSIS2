### 04-uuid

20 virtual users, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 16818 | 0.77 | 2.27 | 7.49 | 38.16 | 0.0% |
| list_category | 6666 | 1.37 | 5.45 | 50.03 | 80.16 | 0.0% |
| list_all | 7307 | 1.30 | 5.33 | 46.10 | 77.03 | 0.0% |
| list_deep | 4690 | 1.70 | 9.03 | 57.70 | 78.12 | 0.0% |
| create_product | 2594 | 3.64 | 44.77 | 57.64 | 166.99 | 0.0% |
