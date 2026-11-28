#!/bin/sh
# Generates test data: SEED_PRODUCTS products in 50 categories (category sizes are skewed:
# cat_00 is the biggest, cat_49 the smallest) and one idempotency key per product,
# spread over the last 30 days.
set -e
echo "Seeding ${SEED_PRODUCTS:-2000000} products..."
psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v rows="${SEED_PRODUCTS:-2000000}" <<'SQL'
INSERT INTO products (id, name, description, category, price_cents, stock)
SELECT gen_random_uuid(),
       'Product ' || substr(md5(i::text), 1, 10),
       'High quality item for everyday use. Free delivery and 2 years warranty.',
       'cat_' || lpad(floor(power(random(), 2) * 50)::int::text, 2, '0'),
       500 + floor(random() * 100000)::bigint,
       floor(random() * 500)::int
FROM generate_series(1, :rows) AS i;

INSERT INTO idempotency_keys (idempotency_key, request, product_id, created_at)
SELECT gen_random_uuid(), 'seed', id, now() - random() * interval '30 days'
FROM products;

ANALYZE;
SQL
echo "Seeding done"
