package io.github.leonardccna.helpdesk.repo;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Records.Category;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public final class CategoryRepo {
    private CategoryRepo() {
    }

    public static List<Category> active(Connection c) throws SQLException {
        return Db.list(c, "SELECT id, name, active FROM categories WHERE active = TRUE ORDER BY "
                        + "CASE WHEN name = 'Other' THEN 1 ELSE 0 END, name",
                rs -> new Category(rs.getInt("id"), rs.getString("name"), rs.getBoolean("active")));
    }

    public static Category find(Connection c, int id) throws SQLException {
        return Db.one(c, "SELECT id, name, active FROM categories WHERE id = ?",
                rs -> new Category(rs.getInt("id"), rs.getString("name"), rs.getBoolean("active")), id);
    }

    public static Category findByName(Connection c, String name) throws SQLException {
        return Db.one(c, "SELECT id, name, active FROM categories WHERE name = ?",
                rs -> new Category(rs.getInt("id"), rs.getString("name"), rs.getBoolean("active")), name);
    }
}
