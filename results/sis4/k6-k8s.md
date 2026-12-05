### k6 in Kubernetes: up to 50 users, 362 s

Total: 393579 requests, 1086 RPS on average, errors 0.48% (timeouts: 1887, 503 from bulkhead: 0, other: 0)

| Operation | p50 ms | p95 ms | p99 ms | max ms |
|---|---:|---:|---:|---:|
| get | 3.8 | 22.9 | 54.3 | 5002.3 |
| list | 5.1 | 29.3 | 63.4 | 5003.3 |
| create | 7.6 | 35.0 | 76.5 | 5002.4 |
