package com.ssss.catalog.server.repository;

import com.ssss.catalog.server.exception.ConflictException;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.Product;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ProductRepository {
    private static final String UNIQUE_VIOLATION = "23505";

    public record CreateResult(Product product, boolean created) {
    }

    private final DataSource dataSource;     // primary: writes and reads that must see the latest data
    private final DataSource readDataSource; // read replica: may be a few ms behind the primary

    public ProductRepository(DataSource dataSource, DataSource readDataSource) {
        this.dataSource = dataSource;
        this.readDataSource = readDataSource;
    }

    /** For the Kubernetes readiness probe: can we reach the primary DB? */
    public boolean ping() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.isValid(1);
        } catch (SQLException e) {
            return false;
        }
    }

    public Optional<Product> findById(String id) {
        return findById(id, readDataSource);
    }

    /** For read-your-writes: a product created a moment ago may not be on the replica yet. */
    public Optional<Product> findByIdOnPrimary(String id) {
        return findById(id, dataSource);
    }

    private Optional<Product> findById(String id, DataSource source) {
        Optional<UUID> uuid = parseUuid(id);
        if (uuid.isEmpty()) {
            return Optional.empty(); // not a uuid -> such product can't exist
        }
        String sql = "SELECT * FROM products WHERE id = ?";
        try (Connection connection = source.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, uuid.get());
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    /** Old OFFSET pagination: postgres reads and throws away page * pageSize rows. */
    public List<Product> findByCategory(String category, int page, int pageSize) {
        boolean all = category.isEmpty();
        String sql = all
                ? "SELECT * FROM products ORDER BY name, id LIMIT ? OFFSET ?"
                : "SELECT * FROM products WHERE category = ? ORDER BY name, id LIMIT ? OFFSET ?";
        return query(sql, statement -> {
            int i = 1;
            if (!all) {
                statement.setString(i++, category);
            }
            statement.setInt(i++, pageSize);
            statement.setInt(i, page * pageSize);
        });
    }

    /** Keyset pagination: jumps in the index right after the last row of the previous page. */
    public List<Product> findByCategoryAfter(String category, PageToken after, int pageSize) {
        boolean all = category.isEmpty();
        String sql = all
                ? "SELECT * FROM products WHERE (name, id) > (?, ?) ORDER BY name, id LIMIT ?"
                : "SELECT * FROM products WHERE category = ? AND (name, id) > (?, ?) ORDER BY name, id LIMIT ?";
        return query(sql, statement -> {
            int i = 1;
            if (!all) {
                statement.setString(i++, category);
            }
            statement.setString(i++, after.name());
            statement.setObject(i++, after.id());
            statement.setInt(i, pageSize);
        });
    }

    private interface Params {
        void set(PreparedStatement statement) throws SQLException;
    }

    private List<Product> query(String sql, Params params) {
        try (Connection connection = readDataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            params.set(statement);
            List<Product> result = new ArrayList<>();
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    result.add(mapRow(rs));
                }
            }
            return result;
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public CreateResult createIdempotent(String idempotencyKey, String request, NewProduct newProduct) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                // The primary key is (idempotency_key, created_at) because of partitioning, so two parallel
                // requests with the same key would not hit a unique violation. This lock (held until commit)
                // makes requests with the same key wait for each other.
                lockKey(connection, idempotencyKey);
                Optional<Product> alreadyCreated = findByIdempotencyKey(connection, idempotencyKey, request);
                if (alreadyCreated.isPresent()) {
                    connection.commit();
                    return new CreateResult(alreadyCreated.get(), false);
                }

                Product product = insertProduct(connection, newProduct);
                insertIdempotencyKey(connection, idempotencyKey, request, product.id());
                connection.commit();
                return new CreateResult(product, true);

            } catch (SQLException e) {
                connection.rollback();
                if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                    return new CreateResult(findByIdempotencyKey(connection, idempotencyKey, request).orElseThrow(), false);
                }
                throw e;
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    private static void lockKey(Connection connection, String key) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
            statement.setString(1, key);
            statement.execute();
        }
    }

    private Optional<Product> findByIdempotencyKey(Connection connection, String key, String request) throws SQLException {
        // No JOIN with products here: planning a JOIN over a partitioned table costs ~1 ms of CPU on every call.
        // Almost always the key is new and nothing is found, so the product is read only for a real retry.
        // Only keys from the last 24 hours are checked, so postgres skips older day partitions.
        // The time is computed in SQL (not passed as a parameter): then the plan does not depend on parameters,
        // postgres caches it once and skips the partitions at execution time ("Subplans Removed" in EXPLAIN).
        // With the time as a parameter it re-planned the query on every call, which cost ~40% of create RPS.
        String sql = """
                SELECT request, product_id FROM idempotency_keys
                WHERE idempotency_key = ? AND created_at >= (now() AT TIME ZONE 'UTC') - interval '24 hours'
                """;
        UUID productId;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                if (!rs.getString("request").equals(request)) {
                    throw new ConflictException("Idempotency key '" + key + "' was already used with a different request");
                }
                productId = rs.getObject("product_id", UUID.class);
            }
        }
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM products WHERE id = ?")) {
            statement.setObject(1, productId);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return Optional.of(mapRow(rs));
            }
        }
    }

    private Product insertProduct(Connection connection, NewProduct p) throws SQLException {
        UUID id = UUID.randomUUID();
        Product product = new Product(id.toString(), p.name(), p.description(),
                p.category(), p.priceCents(), p.stock());
        String sql = "INSERT INTO products (id, name, description, category, price_cents, stock) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            statement.setString(2, product.name());
            statement.setString(3, product.description());
            statement.setString(4, product.category());
            statement.setLong(5, product.priceCents());
            statement.setInt(6, product.stock());
            statement.executeUpdate();
        }
        return product;
    }

    private void insertIdempotencyKey(Connection connection, String key, String request, String productId) throws SQLException {
        String sql = "INSERT INTO idempotency_keys (idempotency_key, request, product_id) VALUES (?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            statement.setString(2, request);
            statement.setObject(3, UUID.fromString(productId));
            statement.executeUpdate();
        }
    }

    private static Optional<UUID> parseUuid(String value) {
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Product mapRow(ResultSet rs) throws SQLException {
        return new Product(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("description"),
                rs.getString("category"),
                rs.getLong("price_cents"),
                rs.getInt("stock"));
    }
}
