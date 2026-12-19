package io.github.leonardccna.helpdesk;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.db.Migrations;
import io.github.leonardccna.helpdesk.domain.BusinessHours;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.repo.CategoryRepo;
import io.github.leonardccna.helpdesk.repo.UserRepo;
import io.github.leonardccna.helpdesk.security.LoginThrottle;
import io.github.leonardccna.helpdesk.security.Passwords;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.service.UserService;

import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * Shared set-up for tests that need a database. Uses H2 in MySQL mode unless {@code HELPDESK_TEST_DB_URL} points
 * at a real MySQL server, which is how CI runs the same tests against MySQL 8.4.
 */
public final class TestSupport {
    public static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
    /** Fast hashing for tests; the app uses 600,000 iterations. */
    public static final Passwords PASSWORDS = new Passwords(1_000);
    public static final String PASSWORD = "correct horse battery";

    private TestSupport() {
    }

    public static boolean onMysql() {
        String url = System.getenv("HELPDESK_TEST_DB_URL");
        return url != null && url.startsWith("jdbc:mysql:");
    }

    /** A migrated, empty database. */
    public static Db database() {
        String url = System.getenv("HELPDESK_TEST_DB_URL");
        Db db;
        if (url != null && !url.isBlank()) {
            db = Db.connect(url, env("HELPDESK_TEST_DB_USER", "root"), env("HELPDESK_TEST_DB_PASSWORD", ""));
        } else {
            db = Db.connect("jdbc:h2:mem:t" + UUID.randomUUID().toString().replace("-", "")
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        }
        Migrations.run(db);
        reset(db);
        return db;
    }

    private static String env(String key, String fallback) {
        String v = System.getenv(key);
        return v == null ? fallback : v;
    }

    /** Deletes every ticket and account, keeping the schema and categories. */
    public static void reset(Db db) {
        db.tx(c -> {
            try (Statement s = c.createStatement()) {
                s.executeUpdate("DELETE FROM ticket_events");
                s.executeUpdate("DELETE FROM comments");
                s.executeUpdate("DELETE FROM tickets");
                s.executeUpdate("DELETE FROM users");
            }
            return null;
        });
    }

    public static User user(Db db, String email, Role role) {
        return db.tx(c -> {
            long id = UserRepo.insert(c, email, email.split("@")[0], role, "Testing", PASSWORDS.hash(PASSWORD), false,
                    Instant.parse("2026-01-01T00:00:00Z"));
            return UserRepo.find(c, id);
        });
    }

    public static int category(Db db, String name) {
        return db.read(c -> CategoryRepo.findByName(c, name).id());
    }

    /** A Nairobi local time as an instant: {@code at(2026, 12, 14, 9, 0)} is Monday 14 December, 09:00. */
    public static Instant at(int y, int mo, int d, int h, int mi) {
        return LocalDateTime.of(y, mo, d, h, mi).atZone(NAIROBI).toInstant();
    }

    public static Sla sla() {
        return new Sla(BusinessHours.nairobiOffice());
    }

    public static TicketService tickets(Db db, Clock clock) {
        return new TicketService(db, sla(), clock, 3);
    }

    public static UserService users(Db db, Clock clock) {
        return new UserService(db, PASSWORDS, new LoginThrottle(clock), clock);
    }

    /** A clock tests move by hand. */
    public static final class TestClock extends Clock {
        private Instant now;

        public TestClock(Instant now) {
            this.now = now;
        }

        public void set(Instant t) {
            now = t;
        }

        public void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
