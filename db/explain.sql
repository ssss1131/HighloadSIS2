-- Query plans of the queries the server runs (same SQL as ProductRepository).
--   docker exec -i catalog-postgres psql -U catalog -d catalog < db/explain.sql > results/db/explain/<step>.txt
\echo '=== GetProduct ==='
PREPARE get_product(uuid) AS SELECT * FROM products WHERE id = $1;
SELECT id AS some_id FROM products OFFSET 1000000 LIMIT 1 \gset
EXPLAIN (ANALYZE, BUFFERS) EXECUTE get_product(:'some_id');

PREPARE list_category(text, int, int) AS
    SELECT * FROM products WHERE category = $1 ORDER BY name, id LIMIT $2 OFFSET $3;
PREPARE list_all(int, int) AS
    SELECT * FROM products ORDER BY name, id LIMIT $1 OFFSET $2;

\echo '=== list_category: category=cat_03, first page ==='
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_category('cat_03', 20, 0);

\echo '=== list_all: no category, first page ==='
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_all(20, 0);

\echo '=== list_deep: category=cat_00, page 2500 (OFFSET 50000) ==='
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_category('cat_00', 20, 50000);

\echo '=== list_deep with keyset: category=cat_00, row 50 000 ==='
PREPARE list_category_after(text, text, uuid, int) AS
    SELECT * FROM products WHERE category = $1 AND (name, id) > ($2, $3) ORDER BY name, id LIMIT $4;
SELECT name AS last_name, id AS last_id FROM products WHERE category = 'cat_00' ORDER BY name, id OFFSET 49999 LIMIT 1 \gset
EXPLAIN (ANALYZE, BUFFERS) EXECUTE list_category_after('cat_00', :'last_name', :'last_id', 20);

\echo '=== Idempotency key lookup (CreateProduct) ==='
SELECT idempotency_key AS some_key FROM idempotency_keys ORDER BY created_at DESC LIMIT 1 \gset
\echo '--- without the date filter: all partitions are checked ---'
PREPARE find_key_all(text) AS
    SELECT k.request, p.* FROM idempotency_keys k JOIN products p ON p.id = k.product_id WHERE k.idempotency_key = $1;
EXPLAIN (ANALYZE, BUFFERS) EXECUTE find_key_all(:'some_key');
\echo '--- as the server does it: only the last 24 hours ---'
PREPARE find_key(text) AS
    SELECT request, product_id FROM idempotency_keys
    WHERE idempotency_key = $1 AND created_at >= (now() AT TIME ZONE 'UTC') - interval '24 hours';
EXPLAIN (ANALYZE, BUFFERS) EXECUTE find_key(:'some_key');

\echo '=== Table and index sizes ==='
SELECT relname AS name, pg_size_pretty(pg_relation_size(oid)) AS size
FROM pg_class
WHERE relnamespace = 'public'::regnamespace AND relkind IN ('r', 'i') AND relname NOT LIKE 'idempotency_keys_2%'
ORDER BY pg_relation_size(oid) DESC;
SELECT count(*) AS key_partitions, pg_size_pretty(sum(pg_total_relation_size(inhrelid))) AS keys_total_size
FROM pg_inherits WHERE inhparent = 'idempotency_keys'::regclass;
