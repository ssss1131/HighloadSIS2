### 01-baseline

20 virtual users, 20s per scenario

| Scenario | RPS | p50 ms | p95 ms | p99 ms | max ms | errors |
|---|---:|---:|---:|---:|---:|---:|
| get_product | 16156 | 0.78 | 2.27 | 9.06 | 34.08 | 0.0% |
| list_category | 5909 | 1.47 | 6.70 | 52.17 | 77.12 | 0.0% |
| list_all | 10 | 2087.88 | 2202.71 | 2292.69 | 2387.34 | 99.0% |
| list_deep | 17 | 2003.58 | 2196.23 | 2283.25 | 2605.93 | 93.8% |
| create_product | 2859 | 3.47 | 39.53 | 54.39 | 92.25 | 0.0% |
