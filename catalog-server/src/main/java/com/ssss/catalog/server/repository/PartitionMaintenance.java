package com.ssss.catalog.server.repository;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * idempotency_keys is partitioned by day. Once an hour this job
 * - creates partitions for the next few days (an insert fails if there is no partition for it)
 * - drops partitions older than the retention period: DROP TABLE is instant, unlike DELETE of millions of rows.
 */
public class PartitionMaintenance {
    private static final String TABLE = "idempotency_keys";
    private static final int DAYS_AHEAD = 3;
    private static final DateTimeFormatter SUFFIX = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final DataSource dataSource;
    private final int retentionDays;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public PartitionMaintenance(DataSource dataSource, int retentionDays) {
        this.dataSource = dataSource;
        this.retentionDays = retentionDays;
    }

    public void start() {
        scheduler.scheduleAtFixedRate(this::runSafely, 0, 1, TimeUnit.HOURS);
    }

    public void stop() {
        scheduler.shutdownNow();
    }

    private void runSafely() {
        try {
            run();
        } catch (Exception e) {
            System.err.println("Partition maintenance failed: " + e.getMessage());
        }
    }

    void run() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            LocalDate today = currentDate(statement);

            for (int i = 0; i <= DAYS_AHEAD; i++) {
                LocalDate day = today.plusDays(i);
                statement.execute("CREATE TABLE IF NOT EXISTS %s_%s PARTITION OF %s FOR VALUES FROM ('%s') TO ('%s')"
                        .formatted(TABLE, day.format(SUFFIX), TABLE, day, day.plusDays(1)));
            }

            LocalDate oldestToKeep = today.minusDays(retentionDays);
            for (String partition : partitions(statement)) {
                LocalDate day = LocalDate.parse(partition.substring(TABLE.length() + 1), SUFFIX);
                if (day.isBefore(oldestToKeep)) {
                    long start = System.nanoTime();
                    statement.execute("DROP TABLE " + partition);
                    System.out.printf("Dropped partition %s in %.1f ms%n", partition, (System.nanoTime() - start) / 1e6);
                }
            }
        }
    }

    private static LocalDate currentDate(Statement statement) throws SQLException {
        try (ResultSet rs = statement.executeQuery("SELECT current_date")) {
            rs.next();
            return rs.getDate(1).toLocalDate();
        }
    }

    private static List<String> partitions(Statement statement) throws SQLException {
        List<String> result = new ArrayList<>();
        try (ResultSet rs = statement.executeQuery("""
                SELECT c.relname FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid
                WHERE i.inhparent = '%s'::regclass ORDER BY c.relname""".formatted(TABLE))) {
            while (rs.next()) {
                result.add(rs.getString(1));
            }
        }
        return result;
    }
}
