# SIS #3 – Database tuning

The same Catalog service from SIS #1 / SIS #2, now with a realistic amount of data and a tuned PostgreSQL:
schema and indexes, query plans (`EXPLAIN ANALYZE`), partitioning, a read replica and connection pooling.
Each optimisation is a separate commit (`index`, `keyset`, `uuid`, `partition`, `replica`, `pool`),
measured before and after.

## Setup

| | |
|---|---|
| Data | 2 000 000 products in 50 categories of different size (`cat_00` ≈ 283k rows, the smallest ≈ 20k), 2 000 000 idempotency keys over the last 30 days. Generated in SQL (`db/init/02-seed.sh`), ~1 GB |
| Database | PostgreSQL 16, **limited to 2 CPUs** (`cpus: "2"`) as if it had its own small machine. The replica gets the same |
| Cache | Redis is turned off for the benchmark (`CACHE_ENABLED=false`), so every request reaches PostgreSQL |
| Load | k6 over REST (`load-tests/k6/db.js`), 20 virtual users, 20 s per scenario. The protocol doesn't matter here: gRPC and REST call the same repository |
| Query plans | `db/explain.sql` runs the server's SQL with `EXPLAIN (ANALYZE, BUFFERS)` → `results/db/explain/<step>.txt` |

Scenarios:

| Scenario | Request | SQL |
|---|---|---|
| get_product | product by id | lookup by primary key |
| list_category | first page of a category | `WHERE category = ? ORDER BY name, id LIMIT 20` |
| list_all | first page of all products | `ORDER BY name, id LIMIT 20` |
| list_deep | row 50 000 of a big category | `OFFSET 50000` → keyset cursor |
| create_product | create with idempotency key | lookup key + 2 inserts in one transaction |

## Summary: before → after

Isolated scenarios (one after another), `01-baseline.md` → `08-final.md`:

| Scenario | RPS before | RPS after | p95 before | p95 after | p99 before | p99 after | errors before → after |
|---|---:|---:|---:|---:|---:|---:|---:|
| list_all | 10 | **7 297** | 2 203 ms | **4.9 ms** | 2 293 ms | **43 ms** | 99% → 0% |
| list_deep | 17 | **4 653** | 2 196 ms | **10.1 ms** | 2 283 ms | **55 ms** | 94% → 0% |
| list_category | 5 909 | 5 762 | 6.7 ms | 6.6 ms | 52 ms | 51 ms | 0% |
| get_product | 16 156 | 13 382 | 2.3 ms | 3.1 ms | 9.1 ms | 8.8 ms | 0% |
| create_product | 2 859 | 1 741 | 40 ms | 54 ms | 54 ms | 62 ms | 0% |

Mixed load (all scenarios at the same time, 30 users), one database → primary + read replica
(`06-mixed-primary-only.md` → `06-mixed-with-replica.md`):

| Scenario | RPS before | RPS after | p95 before | p95 after | p99 before | p99 after |
|---|---:|---:|---:|---:|---:|---:|
| create_product | 295 | **729** | 63 ms | **18 ms** | 86 ms | **31 ms** |
| get_product | 1 139 | 1 180 | 21 ms | 13 ms | 50 ms | 37 ms |
| list_all | 1 090 | 1 142 | 24 ms | 14 ms | 50 ms | 37 ms |

Many app connections, one database: pool 80 direct → through PgBouncer (`07-pool-80-direct.md` → `07-pool-80-pgbouncer.md`):

| | PostgreSQL connections | create RPS | create p99 | reads p99 |
|---|---:|---:|---:|---:|
| direct | 82 | 248 | 288 ms | 98 ms |
| PgBouncer | **21** | **452** | **113 ms** | **69 ms** |

## Step by step: what changed and why it helped

### 1. Baseline (commit `baseline`)
Two scenarios don't work at all: they hit the 2 s `statement_timeout` from SIS #2.
- `list_all`: no index on `name` → **Parallel Seq Scan** of 2M rows + sort to get 20 rows (155 ms each; 20 of them in parallel on 2 CPUs → > 2 s).
- `list_deep`: `OFFSET 50000` reads 50 020 index entries and throws away 50 000, plus an **Incremental Sort** because the index `(category, name)` has no `id`.

### 2. Indexes (commit `index`)
- The list query `WHERE (? = '' OR category = ?)` is split into two plain queries, one per index.
- Index `(category, name)` → `(category, name, id)`: exactly `WHERE category = ? ORDER BY name, id`, so PostgreSQL reads the first 20 entries and stops. No sort step.
- New index `(name, id)` for the list without category.
- Indexes are built after the bulk load (`03-indexes.sql`).

`list_all`: `Seq Scan + Sort` 155 ms → `Index Scan using idx_products_name_id` **0.17 ms**. Under load: 10 → 7 592 RPS, p99 2 293 → 45 ms.
`list_deep` doesn't change: the index is used, but OFFSET still walks 50 000 entries.

### 3. Keyset pagination (commit `keyset`)
Instead of "skip N rows", the client sends a cursor with the last row it saw:
`WHERE category = ? AND (name, id) > (?, ?) ORDER BY name, id LIMIT 20`.
The B-tree jumps straight to that position, so page 10 000 costs the same as page 1.
- gRPC: `page_token` in the request, `next_page_token` in the response. REST: `?pageToken=`, the next token is in the `X-Next-Page-Token` header (the body is still a JSON array, so SIS #2 clients keep working). The old `page` (OFFSET) still works.
- The token is `base64(name + "\n" + id)`, opaque for clients.

`list_deep`: `rows=50020`, 125 ms → `rows=20`, **0.1 ms**. Under load: 16 → 5 143 RPS, p99 2 298 → 57 ms, 0 errors.

### 4. `uuid` instead of `text` ids (commit `uuid`)
A uuid as text takes 37 bytes, the `uuid` type takes 16. The id is in the table, the primary key, both secondary indexes and the foreign key.

| | text | uuid |
|---|---:|---:|
| products_pkey | 151 MB | 78 MB |
| idx_products_category_name_id | 171 MB | 134 MB |
| idx_products_name_id | 153 MB | 116 MB |
| all tables + indexes | 1 218 MB | 1 004 MB (−18%) |

Latency stays about the same: at 2M rows everything fits in memory anyway. The gain shows when data grows beyond RAM (more of each index fits in cache).

### 5. Partitioning `idempotency_keys` by day (commit `partition`)
Idempotency keys are only needed for retries, but in SIS #2 they were kept forever.
- Cleaning with `DELETE` (1.5M rows older than 7 days): **1.1 s + 1.5 s VACUUM, and the table stays 356 MB** (`05-retention-before.txt`).
- With one partition per day, old days are removed with `DROP TABLE`: **23 days in 189 ms**, the space is freed at once (`05-retention-after.txt`). The server (`PartitionMaintenance`) creates partitions 3 days ahead and drops the ones older than `KEY_RETENTION_DAYS` (7) every hour.
- Why per day: a partition should be the unit that gets deleted. Monthly partitions can't implement "keep 7 days"; hourly would mean ~170 partitions, and planning time grows with the number of partitions.

Problems found on the way:
- The primary key of a partitioned table must include the partition column → `(idempotency_key, created_at)`, so the database no longer guarantees one row per key. Fixed with `pg_advisory_xact_lock(hashtext(key))` at the start of the transaction: requests with the same key wait for each other. The SIS #2 demo (3 concurrent attempts with the same key) still creates exactly 1 product.
- At first `create_product` dropped 2× (2 594 → 1 296 RPS). `pg_stat_statements` showed the key lookup was **re-planned on every call (~1 ms CPU)**: a JOIN over a partitioned table, with the date passed as a parameter. Fixed by (1) looking up the key without the JOIN and (2) searching only the 24 h idempotency window with the time computed in SQL (`now() - 24h`). The plan no longer depends on parameters, so it is cached, and old partitions are skipped at execution time (`Subplans Removed: 6`).

Final cost of partitioning for writes: ~7–10% (A/B with `pgbench`: same transaction, plain vs partitioned table). It doesn't make writes faster; it bounds the table size and makes cleanup free.

### 6. Read replica (commit `replica`)
Streaming replication: `postgres-replica` copies the primary with `pg_basebackup` and then applies its WAL stream. Reads (`GetProduct`, `ListProducts`) use the replica pool, writes and the idempotency check use the primary.
- Replication lag under load: **4–10 ms** (`06-replication-lag.txt`).
- Read-your-writes: if a product is not found on the replica (created a few ms ago), `getProduct` asks the primary.

Under mixed load the primary no longer shares its 2 CPUs with thousands of reads: `create_product` 295 → 729 RPS, p99 86 → 31 ms; read p95 ~24 → ~14 ms. (A second run gave 1 061 create RPS; the lower one is in the table.) Reads improve less, because then the bottleneck is k6 + server + two databases on one laptop.

This is horizontal scaling of reads (twice the hardware), not a free speed-up. Writes still go to one primary.

### 7. Connection pool and PgBouncer (commit `pool`)
Hikari pool size with mixed load, 100 users, one database (`07-pool-<n>.md`, REST threads raised to 200 so the server is not the limit):

| Pool | Total RPS | reads p99 | create RPS | create p99 |
|---:|---:|---:|---:|---:|
| 2 | 2 608 | 117 ms | 485 | 118 ms |
| 5 | 3 499 | 125 ms | 613 | 140 ms |
| 10 | 3 680 | 110 ms | 607 | 125 ms |
| **20** | **4 266** | **89 ms** | 532 | 119 ms |
| 50 | 4 109 | 87 ms | 310 | 198 ms |
| 80 | 3 928 | 94 ms | 266 | 256 ms |

Too small: requests wait in the Hikari queue. Too big: 80 connections fight for 2 CPUs and the WAL lock, so **writes get 2× slower**. 20 (the default from SIS #2) is the best here and is kept (`DB_POOL_SIZE`).

**PgBouncer** (transaction mode, 20 server connections) keeps the number of real connections at that optimum no matter how many connections the app instances open: 80 app connections → 21 PostgreSQL connections, create RPS 248 → 452, p99 288 → 113 ms. Transaction mode needed two changes:
- `statement_timeout` moved from `SET` on connect to the role (`ALTER ROLE catalog SET statement_timeout = '2s'`), because a session `SET` doesn't follow the client to another server connection;
- `MAX_PREPARED_STATEMENTS` so JDBC server-side prepared statements work through PgBouncer.

The advisory lock is transaction-scoped (`xact`), so it is safe with transaction pooling. Enable with `DB_URL=jdbc:postgresql://pgbouncer:5432/catalog`.

## Why writes are slower in the isolated runs
`create_product` alone: 2 859 → 1 741 RPS. Every step that protects reads or data size adds work to an insert:
two bigger secondary indexes to update, the partitioned table + advisory lock round trip, and streaming WAL to the replica
(measured separately: ~1 900 RPS with the replica stopped vs ~1 780 with it, ≈ 7%).
This is the trade-off for a read-heavy catalog. Under the realistic mixed load writes are **2.5× faster** than before, thanks to the replica.

## Notes on the numbers
- Everything runs on one laptop (k6, server, 2 databases). Run-to-run variance is about ±10%.
- p99 of ~40–55 ms in many scenarios is **CPU throttling** from the `cpus: "2"` limit (the container is paused until the next 100 ms period when it uses up its quota). `cpu.stat` shows `nr_throttled` in hundreds of periods. It is a property of the test setup, not of the queries.

## How to reproduce

```bash
mvn clean package
# starts postgres (+ ~1.5 min seed), replica, pgbouncer, redis, server
CACHE_ENABLED=false docker compose up -d --build --wait

docker compose run --rm -e STEP=my-run k6 run load-tests/k6/db.js                        # one scenario after another
docker compose run --rm -e STEP=my-mixed -e MODE=mixed -e VUS=6 k6 run load-tests/k6/db.js # all at the same time
docker compose run --rm -e STEP=old -e PAGINATION=offset k6 run load-tests/k6/db.js        # list_deep with OFFSET
docker exec -i catalog-postgres psql -U catalog -d catalog < db/explain.sql                # query plans

# variants
DB_READ_URL= docker compose up -d --no-deps catalog-server                                  # read from the primary only
DB_URL=jdbc:postgresql://pgbouncer:5432/catalog docker compose up -d --no-deps catalog-server
DB_POOL_SIZE=80 HTTP_THREADS=200 docker compose up -d --no-deps catalog-server
```
