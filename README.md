# SIS #2–#4 – Catalog Service: gRPC, PostgreSQL tuning, scale-out

This is the Product Catalog service from SIS #1, implemented in Java with **gRPC**.

> **SIS #3 (database tuning)** is on top of this: 2M products, indexes checked with `EXPLAIN ANALYZE`,
> keyset pagination, partitioning, a read replica, connection pooling and PgBouncer,
> with before/after p95/p99 for every step. Full report: **[results/db-tuning.md](results/db-tuning.md)**.

> **SIS #4 (scale-out and resilience)**: list cache in Redis, Kafka events, circuit breakers + bulkhead,
> Kubernetes with HPA (`k8s/`), load test and bottleneck analysis. Report: **[results/sis4/report.md](results/sis4/report.md)**.

SIS #2 part:

Requirements covered:
- **idempotency** for writes
- **timeouts**
- **retries**
- latency and payload measurements against a **REST/JSON** baseline

I didn't build the whole SIS #1 architecture. Kafka, Elasticsearch and the CDN are left out because they're not related to the protocol part. The service uses **PostgreSQL** (storage; a read replica and PgBouncer were added in SIS #3) and **Redis** (cache), all running in Docker.

## Project structure

```
catalog-api/      catalog.proto – the contract shared by server and client
catalog-server/   the service itself (gRPC on :9090 + REST on :8080), runs in Docker
catalog-client/   gRPC/REST clients with timeouts + retries, demo, benchmark, tests
load-tests/k6/    load tests with k6 (db.js – database benchmark for SIS #3)
db/init/          schema, test data (2M products), indexes – run by postgres on first start
db/replica/       start script of the read replica
db/explain.sql    EXPLAIN ANALYZE of the server's queries
results/          benchmark results (results/db/ – SIS #3)
docker-compose.yml
```

The server and the client are separate apps. The client talks to the server only over the network, and the only thing they share is the `.proto` file.

## How it works

```mermaid
flowchart LR
    C["catalog-client / k6"] -- "gRPC (HTTP/2 + Protobuf) :9090" --> G[gRPC API]
    C -- "REST (HTTP/1.1 + JSON) :8080" --> R[REST API]
    subgraph docker[docker compose]
        G --> S[CatalogService]
        R --> S
        S -- "1. check cache" --> RD[(Redis)]
        S -- "2. cache miss / write" --> PG[(PostgreSQL)]
    end
```

Both APIs call the same `CatalogService`, so the benchmark compares only the protocols, not the business logic.

| Operation | gRPC | REST |
|---|---|---|
| Get product | `GetProduct` | `GET /api/products/{id}` |
| List by category | `ListProducts` | `GET /api/products?category=cat_00&size=20&pageToken=...` |
| Create product | `CreateProduct` | `POST /api/products` |

The Java classes for gRPC are **generated** from `catalog-api/src/main/proto/catalog.proto` during `mvn package` (they end up in `catalog-api/target/generated-sources`). That's why you won't find them in `src`.

## Idempotency

Every `CreateProduct` call needs an idempotency key. In gRPC it's a field in the request, in REST it's the `Idempotency-Key` header.

The client generates the key **once** and sends the **same key on every retry**. The server saves the product and the key in **one DB transaction**. If the key already exists, it returns the product created the first time instead of inserting a new one. Reusing a key with a different request body returns an error (`FAILED_PRECONDITION` / `409`).

```mermaid
sequenceDiagram
    participant C as Client
    participant S as Server
    participant DB as PostgreSQL
    C->>S: CreateProduct(key=K1)
    S->>DB: insert product + key K1 (commit)
    S--xC: response lost (UNAVAILABLE / 503)
    Note over C: retry with the SAME key K1
    C->>S: CreateProduct(key=K1)
    S->>DB: K1 already exists -> return saved product
    S-->>C: same product, no duplicate
```

## Timeouts and retries

**Timeouts:**
- client: every attempt has a timeout (gRPC deadline / HTTP request timeout)
- server: DB pool wait 2 s, SQL `statement_timeout` 2 s, Redis 500 ms

**Retries:** up to 3 attempts with exponential backoff (100 → 200 → 400 ms) plus random jitter. Only temporary errors are retried:

| Retried | Not retried |
|---|---|
| gRPC `UNAVAILABLE`, `DEADLINE_EXCEEDED` | `NOT_FOUND`, `INVALID_ARGUMENT`, `FAILED_PRECONDITION` |
| HTTP `503`, `504`, timeouts, connection errors | `404`, `400`, `409` |

To show this in the demo, the client can ask the server to "break" with the `x-simulate-fault` header:
- `delay=700`: the server is slow, so the client hits its timeout
- `fail-after-commit`: the product is saved, but the client gets an error, as if the response was lost

This only works when the server runs with `CHAOS_ENABLED=true`, which is set in docker-compose.

## How to run

You need **JDK 21+**, **Maven** and **Docker Desktop** running.

```bash
# 1. build everything (generates gRPC classes from proto, builds both jars)
mvn clean package

# 2. start postgres (generates 2M products, ~1.5 min) + replica + pgbouncer + redis + server
docker compose up -d --build --wait

# 3. demo: idempotency, timeouts, retries
java -jar catalog-client/target/catalog-client.jar demo

# 4. benchmark gRPC vs REST -> results/benchmark-results.md
java -jar catalog-client/target/catalog-client.jar bench

# 5. load tests with k6 (no install needed, runs in Docker) -> results/k6-*.html
docker compose run --rm k6 run --out "web-dashboard=export=results/k6-rest.html" load-tests/k6/rest.js
docker compose run --rm k6 run --out "web-dashboard=export=results/k6-grpc.html" load-tests/k6/grpc.js

# integration tests against the running server
mvn -pl catalog-client -am test

# stop everything
docker compose down
```

If k6 is installed locally, use `k6 run ...` instead of `docker compose run --rm k6 run ...`.

Quick manual check:
```bash
curl "http://localhost:8080/api/products?category=cat_00&size=2"
```
For gRPC you can use Postman (New → gRPC → `localhost:9090` → server reflection) or `grpcurl`.

## Results

### Demo output (short)

```
1) Response lost after commit
  [grpc] CreateProduct attempt 1 failed: UNAVAILABLE: simulated failure after commit -> retry in 72 ms
   products in category: 1 (expected 1)

2) Server is slower (700 ms) than client timeout (500 ms)
  [grpc] CreateProduct attempt 1 failed: DEADLINE_EXCEEDED ... -> retry in 60 ms
  [grpc] CreateProduct attempt 2 failed: DEADLINE_EXCEEDED ... -> retry in 127 ms
   client gave up: DEADLINE_EXCEEDED
   products in category: 1 (3 attempts reached the server, but only 1 product)

3) Not found error is not retried
   NOT_FOUND: Product no-such-id not found, retries: 0
```

The REST client shows the same behaviour.

### Benchmark: latency and payload (`bench`, 3000 calls per operation, 1 thread)

| Operation | Protocol | p50 ms | p95 ms | p99 ms | request bytes | response bytes |
|---|---|---:|---:|---:|---:|---:|
| GetProduct | REST | 0.91 | 1.57 | 2.09 | 36 | 205 |
| GetProduct | gRPC | 1.01 | 2.00 | 2.56 | 38 | **139** |
| ListProducts (20 items) | REST | 0.96 | 1.72 | 2.26 | 30 | 4116 |
| ListProducts (20 items) | gRPC | 0.99 | 1.82 | 2.36 | **10** | **2835** |
| CreateProduct | REST | 1.72 | 2.72 | 3.78 | 152 | 160 |
| CreateProduct | gRPC | **1.60** | **2.57** | **3.46** | **94** | **94** |

Payload size = protobuf message size for gRPC vs JSON body size for REST (HTTP headers not counted).

### Load test: k6 (10 virtual users, 20 s per scenario, 0% errors)

| Scenario | REST p50 | gRPC p50 | REST p95 | gRPC p95 |
|---|---:|---:|---:|---:|
| get_product | 0.30 ms | 0.38 ms | 0.61 ms | 0.79 ms |
| list_products | 0.50 ms | 0.72 ms | 0.95 ms | 1.62 ms |
| create_product | 1.75 ms | 1.80 ms | 2.57 ms | 2.59 ms |

The full HTML reports with graphs are in `results/k6-rest.html` and `results/k6-grpc.html`.

### Conclusions

- **gRPC payloads are 30–40% smaller** than JSON. Protobuf is binary and doesn't send field names. This was the most consistent result.
- **Latency is about the same.** Everything runs on one machine, so most of the time goes to Docker networking, Redis and Postgres, not to the protocol. In a real network, smaller payloads and HTTP/2 multiplexing should make the difference bigger.
- In k6, gRPC looks a bit slower. That's k6's own overhead: it converts JS objects to protobuf on every call. So I use k6 to show the service handles load without errors, and the Java benchmark (native clients) to compare the protocols.
- Something I found along the way: REST was first stuck at ~50 ms per small request. The cause was Nagle's algorithm + delayed ACK, because the JDK HTTP server sends headers and body separately. Turning on `TCP_NODELAY` fixed it (see `RestServer`). gRPC/Netty enables it by default.
