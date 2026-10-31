package com.ssss.catalog.server.repository;

import com.ssss.catalog.server.exception.ConflictException;
import com.ssss.catalog.server.model.NewProduct;
import com.ssss.catalog.server.model.Product;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class ProductRepository {
    private static final String UNIQUE_VIOLATION = "23505";

    public record CreateResult(Product product, boolean created) {
    }

    private final DataSource dataSource;

    public ProductRepository(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public void createTablesIfNotExist() {
        String sql = """
                CREATE TABLE IF NOT EXISTS products (
                    id          TEXT PRIMARY KEY,
                    name        TEXT   NOT NULL,
                    description TEXT   NOT NULL,
                    category    TEXT   NOT NULL,
                    price_cents BIGINT NOT NULL,
                    stock       INT    NOT NULL
                );
                CREATE INDEX IF NOT EXISTS idx_products_category ON products (category, name);

                CREATE TABLE IF NOT EXISTS idempotency_keys (
                    idempotency_key TEXT PRIMARY KEY,
                    request         TEXT NOT NULL,
                    product_id      TEXT NOT NULL REFERENCES products (id),
                    created_at      TIMESTAMP NOT NULL DEFAULT now()
                );
                """;
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new RuntimeException("Cannot create tables", e);
        }
    }

    public Optional<Product> findById(String id) {
        String sql = "SELECT * FROM products WHERE id = ?";
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public List<Product> findByCategory(String category, int page, int pageSize) {
        String sql = """
                SELECT * FROM products
                WHERE (? = '' OR category = ?)
                ORDER BY name, id
                LIMIT ? OFFSET ?
                """;
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, category);
            statement.setString(2, category);
            statement.setInt(3, pageSize);
            statement.setInt(4, page * pageSize);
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

    public int count() {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT count(*) FROM products")) {
            rs.next();
            return rs.getInt(1);
        } catch (SQLException e) {
            throw new RuntimeException(e);
        }
    }

    public CreateResult createIdempotent(String idempotencyKey, String request, NewProduct newProduct) {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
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

    private Optional<Product> findByIdempotencyKey(Connection connection, String key, String request) throws SQLException {
        String sql = """
                SELECT k.request, p.*
                FROM idempotency_keys k JOIN products p ON p.id = k.product_id
                WHERE k.idempotency_key = ?
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                if (!rs.getString("request").equals(request)) {
                    throw new ConflictException("Idempotency key '" + key + "' was already used with a different request");
                }
                return Optional.of(mapRow(rs));
            }
        }
    }

    private Product insertProduct(Connection connection, NewProduct p) throws SQLException {
        Product product = new Product(UUID.randomUUID().toString(), p.name(), p.description(),
                p.category(), p.priceCents(), p.stock());
        String sql = "INSERT INTO products (id, name, description, category, price_cents, stock) VALUES (?, ?, ?, ?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, product.id());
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
            statement.setString(3, productId);
            statement.executeUpdate();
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
