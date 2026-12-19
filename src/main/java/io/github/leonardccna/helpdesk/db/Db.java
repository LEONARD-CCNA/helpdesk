package io.github.leonardccna.helpdesk.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * The connection pool, transactions and a few JDBC helpers. Every query in the app uses
 * {@link PreparedStatement} parameters; nothing from a request is ever pasted into SQL.
 */
public final class Db implements AutoCloseable {

    @FunctionalInterface
    public interface Work<T> {
        T run(Connection c) throws SQLException;
    }

    @FunctionalInterface
    public interface RowMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    private final DataSource dataSource;
    private final AutoCloseable closer;

    public Db(DataSource dataSource) {
        this.dataSource = dataSource;
        this.closer = dataSource instanceof AutoCloseable a ? a : () -> { };
    }

    public static Db connect(String url, String user, String password) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url);
        cfg.setUsername(user);
        cfg.setPassword(password);
        cfg.setPoolName("helpdesk");
        cfg.setMaximumPoolSize(10);
        cfg.setConnectionTimeout(10_000);
        // At startup, keep trying for a minute: in Docker the database often finishes starting after the app.
        cfg.setInitializationFailTimeout(60_000);
        return new Db(new HikariDataSource(cfg));
    }

    /** Runs {@code work} in one transaction: everything is saved, or nothing is. */
    public <T> T tx(Work<T> work) {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }

    /** Runs read-only work with a plain connection. */
    public <T> T read(Work<T> work) {
        try (Connection c = dataSource.getConnection()) {
            return work.run(c);
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }

    public boolean healthy() {
        try (Connection c = dataSource.getConnection()) {
            return c.isValid(2);
        } catch (SQLException e) {
            return false;
        }
    }

    @Override
    public void close() {
        try {
            closer.close();
        } catch (Exception e) {
            throw new IllegalStateException("Couldn't close the connection pool", e);
        }
    }

    // ---- helpers ----

    public static PreparedStatement prepare(Connection c, String sql, Object... params) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS);
        bind(ps, params);
        return ps;
    }

    public static void bind(PreparedStatement ps, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            int n = i + 1;
            switch (p) {
                case null -> ps.setNull(n, Types.NULL);
                case Instant t -> ps.setTimestamp(n, Timestamp.valueOf(LocalDateTime.ofInstant(t, ZoneOffset.UTC)));
                case Enum<?> e -> ps.setString(n, e.name());
                case Boolean b -> ps.setBoolean(n, b);
                case Integer v -> ps.setInt(n, v);
                case Long v -> ps.setLong(n, v);
                case String s -> ps.setString(n, s);
                default -> throw new IllegalArgumentException("Can't bind " + p.getClass().getName());
            }
        }
    }

    public static <T> List<T> list(Connection c, String sql, RowMapper<T> mapper, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(c, sql, params); ResultSet rs = ps.executeQuery()) {
            List<T> out = new ArrayList<>();
            while (rs.next()) {
                out.add(mapper.map(rs));
            }
            return out;
        }
    }

    public static <T> T one(Connection c, String sql, RowMapper<T> mapper, Object... params) throws SQLException {
        List<T> rows = list(c, sql, mapper, params);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    public static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(c, sql, params)) {
            return ps.executeUpdate();
        }
    }

    /** Runs an INSERT and returns the new row's id. */
    public static long insert(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(c, sql, params)) {
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("The database didn't return the new id");
                }
                return keys.getLong(1);
            }
        }
    }

    public static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp t = rs.getTimestamp(column);
        return t == null ? null : t.toLocalDateTime().toInstant(ZoneOffset.UTC);
    }

    public static Long nullableLong(ResultSet rs, String column) throws SQLException {
        long v = rs.getLong(column);
        return rs.wasNull() ? null : v;
    }

    /** Thrown when the database fails; the web layer shows a generic error page and logs the detail. */
    public static final class DataException extends RuntimeException {
        public DataException(SQLException cause) {
            super(cause.getMessage(), cause);
        }
    }
}
