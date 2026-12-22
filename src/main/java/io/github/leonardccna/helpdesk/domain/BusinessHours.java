package io.github.leonardccna.helpdesk.domain;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The office's working hours, in its own time zone. Service targets count only these minutes, so a ticket
 * raised at 16:30 on a Friday with four hours to go is due at 11:30 on Monday, not at 20:30 on Friday.
 */
public final class BusinessHours {
    private final ZoneId zone;
    private final Set<DayOfWeek> days;
    private final LocalTime open;
    private final LocalTime close;
    private final Set<LocalDate> holidays;
    private final boolean kenyaHolidays;

    public BusinessHours(ZoneId zone, Set<DayOfWeek> days, LocalTime open, LocalTime close, Set<LocalDate> holidays) {
        this(zone, days, open, close, holidays, false);
    }

    /** With {@code kenyaHolidays}, the days in {@link KenyaHolidays} are skipped as well as the ones listed. */
    public BusinessHours(ZoneId zone, Set<DayOfWeek> days, LocalTime open, LocalTime close, Set<LocalDate> holidays,
                         boolean kenyaHolidays) {
        if (!open.isBefore(close)) {
            throw new IllegalArgumentException("Opening time " + open + " must be before closing time " + close);
        }
        if (days.isEmpty()) {
            throw new IllegalArgumentException("At least one working day is needed");
        }
        this.zone = zone;
        this.days = EnumSet.copyOf(days);
        this.open = open;
        this.close = close;
        this.holidays = new TreeSet<>(holidays);
        this.kenyaHolidays = kenyaHolidays;
    }

    /** Monday to Friday, 08:00 to 17:00, Nairobi time, no holidays. */
    public static BusinessHours nairobiOffice() {
        return new BusinessHours(ZoneId.of("Africa/Nairobi"), EnumSet.range(DayOfWeek.MONDAY, DayOfWeek.FRIDAY),
                LocalTime.of(8, 0), LocalTime.of(17, 0), Set.of());
    }

    /**
     * Parses settings like {@code MON-FRI 08:00-17:00} and a comma-separated list of holidays
     * ({@code 2026-12-25,2026-12-26}). The word {@code KENYA} in that list stands for Kenya's public holidays,
     * every year: {@code KENYA,2027-03-10}.
     */
    public static BusinessHours parse(String zone, String hours, String holidays) {
        String[] parts = hours.trim().split("\\s+");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Working hours look like 'MON-FRI 08:00-17:00', not '" + hours + "'");
        }
        String[] dayRange = parts[0].split("-");
        DayOfWeek first = day(dayRange[0]);
        DayOfWeek last = dayRange.length > 1 ? day(dayRange[1]) : first;
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (DayOfWeek d = first; ; d = d.plus(1)) {
            days.add(d);
            if (d == last) {
                break;
            }
        }
        String[] times = parts[1].split("-");
        if (times.length != 2) {
            throw new IllegalArgumentException("Working hours look like 'MON-FRI 08:00-17:00', not '" + hours + "'");
        }
        Set<LocalDate> off = new TreeSet<>();
        boolean kenya = false;
        if (holidays != null) {
            for (String h : holidays.split(",")) {
                if (h.trim().equalsIgnoreCase("KENYA")) {
                    kenya = true;
                } else if (!h.isBlank()) {
                    off.add(LocalDate.parse(h.trim()));
                }
            }
        }
        return new BusinessHours(ZoneId.of(zone), days, LocalTime.parse(times[0]), LocalTime.parse(times[1]), off,
                kenya);
    }

    private static DayOfWeek day(String s) {
        String t = s.trim().toUpperCase(Locale.ROOT);
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().startsWith(t) && t.length() >= 3) {
                return d;
            }
        }
        throw new IllegalArgumentException("Not a day of the week: " + s);
    }

    public ZoneId zone() {
        return zone;
    }

    public int minutesPerDay() {
        return (int) Duration.between(open, close).toMinutes();
    }

    public boolean isWorkingDay(LocalDate date) {
        return days.contains(date.getDayOfWeek()) && !holidays.contains(date)
                && !(kenyaHolidays && KenyaHolidays.isHoliday(date));
    }

    /** The moment that is {@code minutes} working minutes after {@code start}. */
    public Instant add(Instant start, long minutes) {
        if (minutes < 0) {
            throw new IllegalArgumentException("minutes must not be negative");
        }
        ZonedDateTime t = start.atZone(zone);
        long remaining = minutes;
        for (int guard = 0; guard < 3_660; guard++) {     // ten years of days; only reachable with odd settings
            LocalDate date = t.toLocalDate();
            ZonedDateTime dayOpen = date.atTime(open).atZone(zone);
            ZonedDateTime dayClose = date.atTime(close).atZone(zone);
            if (!isWorkingDay(date) || !t.isBefore(dayClose)) {
                t = date.plusDays(1).atTime(open).atZone(zone);
                continue;
            }
            if (t.isBefore(dayOpen)) {
                t = dayOpen;
            }
            long available = Duration.between(t, dayClose).toMinutes();
            if (remaining <= available) {
                return t.plusMinutes(remaining).toInstant();
            }
            remaining -= available;
            t = date.plusDays(1).atTime(open).atZone(zone);
        }
        throw new IllegalStateException("No working time found within ten years; check the working hours and holidays");
    }

    /** Working minutes between two moments; zero if {@code to} isn't after {@code from}. */
    public long minutesBetween(Instant from, Instant to) {
        if (!to.isAfter(from)) {
            return 0;
        }
        long total = 0;
        LocalDate date = from.atZone(zone).toLocalDate();
        LocalDate last = to.atZone(zone).toLocalDate();
        for (; !date.isAfter(last); date = date.plusDays(1)) {
            if (!isWorkingDay(date)) {
                continue;
            }
            Instant dayOpen = date.atTime(open).atZone(zone).toInstant();
            Instant dayClose = date.atTime(close).atZone(zone).toInstant();
            Instant a = from.isAfter(dayOpen) ? from : dayOpen;
            Instant b = to.isBefore(dayClose) ? to : dayClose;
            if (b.isAfter(a)) {
                total += Duration.between(a, b).toMinutes();
            }
        }
        return total;
    }

    /** "Monday to Friday, 08:00 to 17:00, Africa/Nairobi time", for people. */
    public String describe() {
        List<DayOfWeek> list = new ArrayList<>(days);
        String d = list.size() == 1 ? name(list.getFirst())
                : isRun(list) ? name(list.getFirst()) + " to " + name(list.getLast())
                : String.join(", ", list.stream().map(BusinessHours::name).toList());
        return d + ", " + open + " to " + close + ", " + zone.getId() + " time"
                + describeHolidays();
    }

    private String describeHolidays() {
        String listed = holidays.isEmpty() ? "" : holidays.size() + (kenyaHolidays ? " more " : " ")
                + (holidays.size() == 1 ? "holiday" : "holidays");
        if (kenyaHolidays) {
            return ", except Kenya's public holidays" + (listed.isEmpty() ? "" : " and " + listed);
        }
        return listed.isEmpty() ? "" : ", except " + listed;
    }

    private static boolean isRun(List<DayOfWeek> days) {
        for (int i = 1; i < days.size(); i++) {
            if (days.get(i).getValue() != days.get(i - 1).getValue() + 1) {
                return false;
            }
        }
        return true;
    }

    private static String name(DayOfWeek d) {
        return d.getDisplayName(TextStyle.FULL, Locale.UK);
    }

    @Override
    public String toString() {
        return days + " " + open + "-" + close + " " + zone + (kenyaHolidays ? ", Kenya's public holidays" : "")
                + (holidays.isEmpty() ? "" : ", holidays " + holidays);
    }
}
