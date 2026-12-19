package io.github.leonardccna.helpdesk.repo;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public final class UserRepo {
    private UserRepo() {
    }

    private static final String COLUMNS =
            "id, email, name, role, department, password_hash, active, must_change_password, created_at";

    static User map(ResultSet rs) throws SQLException {
        return new User(rs.getLong("id"), rs.getString("email"), rs.getString("name"),
                Role.valueOf(rs.getString("role")), rs.getString("department"), rs.getString("password_hash"),
                rs.getBoolean("active"), rs.getBoolean("must_change_password"), Db.instant(rs, "created_at"));
    }

    /** Emails are stored and compared in lower case. */
    public static String normalise(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    public static User find(Connection c, long id) throws SQLException {
        return Db.one(c, "SELECT " + COLUMNS + " FROM users WHERE id = ?", UserRepo::map, id);
    }

    public static User findByEmail(Connection c, String email) throws SQLException {
        return Db.one(c, "SELECT " + COLUMNS + " FROM users WHERE email = ?", UserRepo::map, normalise(email));
    }

    public static List<User> all(Connection c) throws SQLException {
        return Db.list(c, "SELECT " + COLUMNS + " FROM users ORDER BY active DESC, role, name", UserRepo::map);
    }

    /** Active agents and admins, who tickets can be assigned to. */
    public static List<User> staff(Connection c) throws SQLException {
        return Db.list(c, "SELECT " + COLUMNS + " FROM users WHERE active = TRUE AND role IN ('AGENT', 'ADMIN') "
                + "ORDER BY name", UserRepo::map);
    }

    public static long count(Connection c) throws SQLException {
        return Db.one(c, "SELECT COUNT(*) FROM users", rs -> rs.getLong(1));
    }

    public static long countActiveAdmins(Connection c) throws SQLException {
        return Db.one(c, "SELECT COUNT(*) FROM users WHERE role = 'ADMIN' AND active = TRUE", rs -> rs.getLong(1));
    }

    public static long insert(Connection c, String email, String name, Role role, String department,
                              String passwordHash, boolean mustChangePassword, Instant now) throws SQLException {
        return Db.insert(c, "INSERT INTO users (email, name, role, department, password_hash, active, "
                        + "must_change_password, created_at) VALUES (?, ?, ?, ?, ?, TRUE, ?, ?)",
                normalise(email), name, role, department, passwordHash, mustChangePassword, now);
    }

    public static void setPassword(Connection c, long id, String hash, boolean mustChange) throws SQLException {
        Db.update(c, "UPDATE users SET password_hash = ?, must_change_password = ? WHERE id = ?", hash, mustChange, id);
    }

    public static void setActive(Connection c, long id, boolean active) throws SQLException {
        Db.update(c, "UPDATE users SET active = ? WHERE id = ?", active, id);
    }

    public static void setRole(Connection c, long id, Role role) throws SQLException {
        Db.update(c, "UPDATE users SET role = ? WHERE id = ?", role, id);
    }
}
