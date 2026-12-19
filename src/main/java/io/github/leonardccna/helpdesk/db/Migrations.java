package io.github.leonardccna.helpdesk.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;

/**
 * Brings the database schema up to date at startup. Each change is a numbered file in
 * {@code db/migration}; the {@code schema_version} table records which ones have run, so each runs exactly once.
 * (MySQL commits each CREATE TABLE as it goes, so a migration that fails halfway has to be cleaned up by hand;
 * keep each one small.)
 */
public final class Migrations {
    private static final Logger LOG = Logger.getLogger(Migrations.class.getName());

    /** Listed here rather than scanned, so it works the same from a folder, a jar or a test. */
    static final List<String> FILES = List.of("V1__schema.sql", "V2__categories.sql");

    private Migrations() {
    }

    /** Returns how many migrations ran. */
    public static int run(Db db) {
        return db.tx(c -> {
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS schema_version ("
                        + "version INT NOT NULL PRIMARY KEY, description VARCHAR(200) NOT NULL, "
                        + "applied_at DATETIME(3) NOT NULL)");
            }
            Set<Integer> done = new TreeSet<>(Db.list(c, "SELECT version FROM schema_version", rs -> rs.getInt(1)));
            int ran = 0;
            for (String file : FILES) {
                int version = Integer.parseInt(file.substring(1, file.indexOf("__")));
                if (done.contains(version)) {
                    continue;
                }
                for (String sql : statements(load(file))) {
                    try (Statement s = c.createStatement()) {
                        s.execute(sql);
                    }
                }
                String description = file.substring(file.indexOf("__") + 2, file.length() - 4).replace('_', ' ');
                Db.update(c, "INSERT INTO schema_version (version, description, applied_at) VALUES (?, ?, ?)",
                        version, description, Instant.now());
                LOG.info("Applied migration " + file);
                ran++;
            }
            return ran;
        });
    }

    private static String load(String file) throws SQLException {
        try (InputStream in = Migrations.class.getResourceAsStream("/db/migration/" + file)) {
            if (in == null) {
                throw new SQLException("Migration " + file + " is missing from the build");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SQLException("Couldn't read migration " + file, e);
        }
    }

    /** Splits a script on semicolons at the end of a line, dropping comment lines. */
    static List<String> statements(String script) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String line : script.split("\n")) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("--")) {
                continue;
            }
            current.append(line).append('\n');
            if (trimmed.endsWith(";")) {
                String sql = current.toString().strip();
                out.add(sql.substring(0, sql.length() - 1));
                current.setLength(0);
            }
        }
        if (!current.toString().isBlank()) {
            out.add(current.toString().strip());
        }
        return out;
    }
}
