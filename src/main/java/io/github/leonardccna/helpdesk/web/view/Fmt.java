package io.github.leonardccna.helpdesk.web.view;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Dates and durations as people read them, in the office's time zone. */
public final class Fmt {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter DAY_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.UK);

    private final ZoneId zone;
    private final Instant now;

    public Fmt(ZoneId zone, Instant now) {
        this.zone = zone;
        this.now = now;
    }

    public Instant now() {
        return now;
    }

    /** "14:05" today, "Yesterday 14:05", "Fri 18 Dec, 14:05" this year, "18 Dec 2025" before that. */
    public String when(Instant t) {
        if (t == null) {
            return "";
        }
        ZonedDateTime z = t.atZone(zone);
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate d = z.toLocalDate();
        if (d.equals(today)) {
            return "Today " + TIME.format(z);
        }
        if (d.equals(today.minusDays(1))) {
            return "Yesterday " + TIME.format(z);
        }
        if (d.equals(today.plusDays(1))) {
            return "Tomorrow " + TIME.format(z);
        }
        if (d.getYear() == today.getYear() || Math.abs(Duration.between(t, now).toDays()) < 120) {
            return DAY.format(z) + ", " + TIME.format(z);
        }
        return DAY_YEAR.format(z);
    }

    /** Like {@link #when}, but "today 14:05" rather than "Today 14:05", for the middle of a sentence. */
    public String whenInSentence(Instant t) {
        String s = when(t);
        return s.startsWith("Today") || s.startsWith("Yesterday") || s.startsWith("Tomorrow")
                ? Character.toLowerCase(s.charAt(0)) + s.substring(1) : s;
    }

    /** For the {@code datetime} attribute and CSV exports. */
    public String iso(Instant t) {
        return t == null ? "" : ISO.format(t.atZone(zone));
    }

    /** Working minutes as "45 min", "3 h 20 min" or "2 days 4 h" (a day being the office's working day). */
    public static String workTime(long minutes, int minutesPerDay) {
        long m = Math.abs(minutes);
        if (m < 60) {
            return m + " min";
        }
        if (m < minutesPerDay) {
            long h = m / 60;
            long r = m % 60;
            return h + " h" + (r == 0 ? "" : " " + r + " min");
        }
        long days = m / minutesPerDay;
        long h = (m % minutesPerDay) / 60;
        return days + (days == 1 ? " day" : " days") + (h == 0 ? "" : " " + h + " h");
    }

    /** "5 min ago", "3 h ago", "2 days ago", in clock time. */
    public String ago(Instant t) {
        if (t == null) {
            return "";
        }
        long s = Math.max(0, Duration.between(t, now).toSeconds());
        if (s < 60) {
            return "just now";
        }
        if (s < 3600) {
            return (s / 60) + " min ago";
        }
        if (s < 86_400) {
            return (s / 3600) + " h ago";
        }
        long d = s / 86_400;
        return d + (d == 1 ? " day ago" : " days ago");
    }
}
