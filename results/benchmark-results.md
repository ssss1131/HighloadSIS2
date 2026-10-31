# gRPC vs REST/JSON

Calls per operation: 3000 (after 1000 warm-up calls). Server, Postgres and Redis in Docker, client on the host machine.

| Operation | Protocol | avg ms | p50 ms | p95 ms | p99 ms | request bytes | response bytes |
|---|---|---:|---:|---:|---:|---:|---:|
| GetProduct | REST/JSON | 1.001 | 0.911 | 1.570 | 2.091 | 36 | 205 |
| GetProduct | gRPC | 1.137 | 1.014 | 2.002 | 2.555 | 38 | 139 |
| ListProducts | REST/JSON | 1.061 | 0.955 | 1.719 | 2.261 | 30 | 4116 |
| ListProducts | gRPC | 1.107 | 0.988 | 1.821 | 2.362 | 10 | 2835 |
| CreateProduct | REST/JSON | 1.882 | 1.719 | 2.724 | 3.783 | 152 | 160 |
| CreateProduct | gRPC | 1.762 | 1.600 | 2.568 | 3.462 | 94 | 94 |
