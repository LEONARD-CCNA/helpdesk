package io.github.leonardccna.helpdesk;

import io.github.leonardccna.helpdesk.domain.BusinessHours;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

/** Settings, read from environment variables so the same build runs anywhere. */
public record Config(int port, String dbUrl, String dbUser, String dbPassword, BusinessHours hours,
                     String adminEmail, String adminPassword, boolean demo, boolean secureCookies,
                     int autoCloseDays, Clock clock) {

    public static Config fromEnvironment() {
        return from(System.getenv());
    }

    public static Config from(Map<String, String> env) {
        String url = get(env, "HELPDESK_DB_URL", "jdbc:mysql://localhost:3306/helpdesk");
        String fixed = get(env, "HELPDESK_FIXED_TIME", "");
        return new Config(
                Integer.parseInt(get(env, "HELPDESK_PORT", "8080")),
                url,
                get(env, "HELPDESK_DB_USER", "helpdesk"),
                get(env, "HELPDESK_DB_PASSWORD", ""),
                BusinessHours.parse(
                        get(env, "HELPDESK_TIMEZONE", "Africa/Nairobi"),
                        get(env, "HELPDESK_HOURS", "MON-FRI 08:00-17:00"),
                        get(env, "HELPDESK_HOLIDAYS", "")),
                get(env, "HELPDESK_ADMIN_EMAIL", "admin@example.com"),
                get(env, "HELPDESK_ADMIN_PASSWORD", ""),
                Boolean.parseBoolean(get(env, "HELPDESK_DEMO", "false")),
                Boolean.parseBoolean(get(env, "HELPDESK_SECURE_COOKIES", "false")),
                Integer.parseInt(get(env, "HELPDESK_AUTO_CLOSE_DAYS", "3")),
                fixed.isBlank() ? Clock.systemUTC() : Clock.fixed(Instant.parse(fixed), ZoneOffset.UTC));
    }

    private static String get(Map<String, String> env, String key, String fallback) {
        String v = env.get(key);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    /** The database password is left out so the settings can be logged. */
    @Override
    public String toString() {
        return "port " + port + ", database " + dbUrl + " as " + dbUser + ", hours " + hours
                + (demo ? ", demo data on" : "") + (secureCookies ? ", secure cookies" : "");
    }
}
