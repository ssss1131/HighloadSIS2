-- ListProducts with a category: WHERE category = ? ORDER BY name, id
-- the index has exactly this order, so postgres reads the first 20 entries and stops (no sort)
CREATE INDEX idx_products_category_name_id ON products (category, name, id);

-- ListProducts without a category: ORDER BY name, id
CREATE INDEX idx_products_name_id ON products (name, id);

ANALYZE;

-- SQL timeout from SIS #2 (was "SET statement_timeout" when a connection is opened).
-- Set on the role, so it works through PgBouncer in transaction mode too, where one app connection
-- uses different server connections. Set at the end, so it does not stop the seed above.
ALTER ROLE catalog SET statement_timeout = '2s';
