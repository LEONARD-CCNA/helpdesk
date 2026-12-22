package io.github.leonardccna.helpdesk.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Kenya's public holidays, worked out for any year, so nobody has to type them into the settings each January.
 *
 * <p>These are the fixed dates in the Public Holidays Act, Good Friday and Easter Monday, and the Act's rule that
 * when a holiday falls on a Sunday, the next day that isn't a holiday already becomes one. Idd-ul-Fitr depends on the
 * moon, and one-off holidays are announced in the Gazette, so those still have to be listed by date.
 */
public final class KenyaHolidays {
    private static final Set<MonthDay> FIXED = Set.of(
            MonthDay.of(1, 1),      // New Year's Day
            MonthDay.of(5, 1),      // Labour Day
            MonthDay.of(6, 1),      // Madaraka Day
            MonthDay.of(10, 10),    // Mazingira Day
            MonthDay.of(10, 20),    // Mashujaa Day
            MonthDay.of(12, 12),    // Jamhuri Day
            MonthDay.of(12, 25),    // Christmas Day
            MonthDay.of(12, 26));   // Boxing Day

    private static final Map<Integer, Set<LocalDate>> CACHE = new ConcurrentHashMap<>();

    private KenyaHolidays() {
    }

    public static boolean isHoliday(LocalDate date) {
        return CACHE.computeIfAbsent(date.getYear(), KenyaHolidays::of).contains(date);
    }

    /** Every holiday in a year that can be known in advance, in date order. */
    public static Set<LocalDate> of(int year) {
        Set<LocalDate> days = new TreeSet<>();
        for (MonthDay d : FIXED) {
            days.add(d.atYear(year));
        }
        LocalDate easter = easterSunday(year);
        days.add(easter.minusDays(2));
        days.add(easter.plusDays(1));
        for (LocalDate day : Set.copyOf(days)) {
            if (day.getDayOfWeek() == DayOfWeek.SUNDAY) {
                LocalDate next = day.plusDays(1);
                while (days.contains(next)) {
                    next = next.plusDays(1);
                }
                days.add(next);
            }
        }
        return Collections.unmodifiableSet(days);
    }

    /** Easter Sunday in the Gregorian calendar (the "anonymous" algorithm, also known as Meeus/Jones/Butcher). */
    static LocalDate easterSunday(int year) {
        int a = year % 19;
        int b = year / 100;
        int c = year % 100;
        int d = b / 4;
        int e = b % 4;
        int f = (b + 8) / 25;
        int g = (b - f + 1) / 3;
        int h = (19 * a + b - d - g + 15) % 30;
        int i = c / 4;
        int k = c % 4;
        int l = (32 + 2 * e + 2 * i - h - k) % 7;
        int m = (a + 11 * h + 22 * l) / 451;
        int n = h + l - 7 * m + 114;
        return LocalDate.of(year, n / 31, n % 31 + 1);
    }

    /** Prints a year's list: {@code java -cp helpdesk.jar ...KenyaHolidays 2027}. */
    public static void main(String[] args) {
        int year = args.length > 0 ? Integer.parseInt(args[0]) : LocalDate.now().getYear();
        of(year).forEach(d -> System.out.println(d.format(DateTimeFormatter.ofPattern("yyyy-MM-dd EEEE"))));
    }
}
