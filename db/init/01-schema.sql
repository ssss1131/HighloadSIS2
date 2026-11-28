-- Tables. Indexes are in 03-indexes.sql: they are created after the seed, bulk load is faster without them.
CREATE TABLE products (
    id          UUID PRIMARY KEY, -- 16 bytes instead of 37 for the text form
    name        TEXT   NOT NULL,
    description TEXT   NOT NULL,
    category    TEXT   NOT NULL,
    price_cents BIGINT NOT NULL,
    stock       INT    NOT NULL
);

-- One partition per day. Old keys are removed by dropping whole partitions
-- (PartitionMaintenance in the server), not by DELETE.
-- The partition column must be part of the primary key, so the key is (idempotency_key, created_at).
CREATE TABLE idempotency_keys (
    idempotency_key TEXT NOT NULL,
    request         TEXT NOT NULL,
    product_id      UUID NOT NULL REFERENCES products (id),
    created_at      TIMESTAMP NOT NULL DEFAULT now(),
    PRIMARY KEY (idempotency_key, created_at)
) PARTITION BY RANGE (created_at);

-- partitions for the seed data (last 30 days) and a few days ahead
DO $$
DECLARE
    day DATE;
BEGIN
    FOR day IN SELECT generate_series(current_date - 30, current_date + 3, interval '1 day')::date LOOP
        EXECUTE format('CREATE TABLE idempotency_keys_%s PARTITION OF idempotency_keys FOR VALUES FROM (%L) TO (%L)',
                       to_char(day, 'YYYYMMDD'), day, day + 1);
    END LOOP;
END $$;
