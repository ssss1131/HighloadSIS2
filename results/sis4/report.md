# SIS #4 – Scale-out and resilience

The Catalog service from SIS #1–#3, extended with caching, asynchronous processing with Kafka and
resilience patterns, deployed to Kubernetes (Docker Desktop) with a Horizontal Pod Autoscaler, load-tested with k6.

## What was added

| Area | What | Where |
|---|---|---|
| Caching | Redis cache-aside: product by id (TTL 5 min, from SIS #2) **+ first page of a category (TTL 30 s)**. Cache key contains a category version, the Kafka consumer bumps it when a product is created | `ProductCache` |
| Async processing | After `CreateProduct` the server publishes `ProductCreatedEvent` to Kafka topic `product-events` (key = category, 6 partitions). A consumer in every pod (one consumer group) invalidates the list cache and counts created products per category, outside of the user request | `events/` |
| Resilience | Circuit breakers for Redis and Kafka, bulkhead for the database (max concurrent DB calls = pool size, extra ones get 503 / UNAVAILABLE and the SIS #2 client retries), liveness/readiness probes, graceful shutdown (`preStop` + `server.stop(3)`). Timeouts, retries and idempotency are from SIS #2 | `resilience/Resilience`, `CatalogService`, `RestServer` |
| Kubernetes | Postgres, Redis, Kafka (KRaft), catalog-server Deployment + NodePort Service + HPA (1–6 pods, 60% of the 250m CPU request), metrics-server | `k8s/` |
| Monitoring | `/stats` per pod: cache hits/misses, circuit breaker states, Kafka counters and lag | `RestServer` |

## Resilience demo (`resilience-demo.txt`)

| Failure | Without the pattern | With it |
|---|---|---|
| Redis stopped | every request waits for the Redis timeout (0.5–1 s) | after 10 failed calls the breaker opens → requests go to Postgres in ~5 ms, 0 errors |
| Kafka stopped | — | products are still created (201 in ~7 ms), events are skipped, breaker OPEN; cached lists expire by TTL |

## Load test (`k6-k8s.md`, `k6-k8s.html`, `timeline.txt`)

`load-tests/k6/scale.js`: 1 min ramp-up to 50 users, 4 min at 50, 1 min ramp-down.
Mix: 60% get product, 30% first page of a category, 10% create product. k6 runs on the host and calls NodePort 30080.

**Result:** 393 579 requests, **1 086 RPS** on average, 0.48% errors (all of them 5 s client timeouts, 0 rejected by the bulkhead).

| Operation | p50 | p95 | p99 |
|---|---:|---:|---:|
| get | 3.8 ms | 22.9 ms | 54.3 ms |
| list | 5.1 ms | 29.3 ms | 63.4 ms |
| create | 7.6 ms | 35.0 ms | 76.5 ms |

**Autoscaling** (HPA, average CPU of the pods vs 60% target):

| Time | CPU / target | Pods |
|---|---:|---:|
| 12:10:05 (before the test) | 2% | 1 |
| 12:10:16 | 308% | 1 |
| 12:11:12 | 238% | **5** |
| 12:12:20 | 117% | **6** (max) |
| 12:14:14 | 53% | 6 |
| 12:15:24 (ramp-down) | 31% | 6 → scaled down to 1 after the stabilization window |

Cache and Kafka during the test (`/stats` of three pods): product cache hit rate **94–98%**,
list cache hit rate **~74%** (lower because creates invalidate category pages), Kafka consumer lag **~7 ms**.

## Bottleneck analysis

1. **One pod: CPU of the pod.** At 50 users a single pod uses 3× its CPU request. The HPA reacts in steps
   (1 → 5 → 6 pods in ~2 minutes) because the CPU metric arrives with a delay (metrics-server scrape + HPA sync).
   During that time latency is high: requests queue in the pod.
2. **The database is not the bottleneck** thanks to the cache: at peak Postgres uses ~290m CPU (of 2 CPUs)
   while serving 6 pods, because ~95% of product reads and ~75% of list reads come from Redis.
   Without the cache (SIS #3) reads were all on Postgres.
3. **At 6 pods (the HPA maximum) the pods are not saturated** (~230–380m each, below the 1 CPU limit),
   and the total RPS stays around ~1 100. The limit is now the **single machine**: k6, Docker Desktop
   port forwarding, 6 JVMs, Postgres, Kafka and Redis share the same 12 cores. Adding pods does not help any more:
   the next step is more nodes and running the load generator on another machine.
4. **Load balancing is per connection, not per request.** kube-proxy (a Service) balances TCP connections.
   Kept-alive connections opened while there was one pod stay on that pod, so new pods got almost no traffic.
   Opening a new connection for every request was not a fix: ~1 700 connections/s ran out of ports in
   Docker Desktop's port forwarding (92% "connection refused" in the first run). The test now closes
   every 20th connection. In production this is solved with an L7 load balancer (Ingress / service mesh),
   which matters even more for gRPC (one long HTTP/2 connection).
5. **Tail latency / timeouts.** 0.48% of requests hit the 5 s client timeout. They are not bulkhead rejections
   (0 × 503) and not caused by scale-down (graceful shutdown was added, no change). Most likely the
   reconnects through Docker Desktop's port forwarding; not investigated further.
6. **Database connections limit the max number of pods:** every pod has its own pool (10), so 6 pods = 60
   connections to Postgres (`max_connections` = 100). Scaling further needs PgBouncer from SIS #3 in front of Postgres.

## How to run

```bash
# Docker Desktop -> Settings -> Kubernetes -> Enable
sh k8s/deploy.sh                       # build, deploy metrics-server, infra, server, HPA
sh k8s/watch.sh 460 > results/sis4/timeline.txt &
docker compose run --rm -e REST_URL=http://host.docker.internal:30080 k6 run \
    --out "web-dashboard=export=results/sis4/k6-k8s.html" load-tests/k6/scale.js
kubectl -n catalog get hpa -w
kubectl delete namespace catalog       # clean up
```

Locally (without Kubernetes) `docker compose up -d --build --wait` runs the same service with Kafka, Redis,
Postgres + replica and PgBouncer.
