### 03-keyset

20 virtual users, 20s per scenario, keyset pagination for list_deep

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 15764 | 0.81 | 2.38 | 8.99 | 65.40 | 0.0% |
| list_category | 6179 | 1.45 | 6.49 | 50.54 | 80.35 | 0.0% |
| list_all | 7697 | 1.24 | 4.73 | 45.42 | 64.37 | 0.0% |
| list_deep | 5143 | 1.64 | 8.39 | 56.65 | 84.67 | 0.0% |
| create_product | 2742 | 3.57 | 40.21 | 56.51 | 144.12 | 0.0% |
