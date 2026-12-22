package io.github.leonardccna.helpdesk.domain;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;

import static io.github.leonardccna.helpdesk.TestSupport.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// 14 December 2026 is a Monday; 18 December a Friday.
class BusinessHoursTest {
    private final BusinessHours office = BusinessHours.nairobiOffice();

    @Test
    void addsWithinTheSameDay() {
        assertEquals(at(2026, 12, 14, 13, 0), office.add(at(2026, 12, 14, 9, 0), 240));
    }

    @Test
    void carriesOverToTheNextMorning() {
        // 16:30 plus 2 hours: 30 minutes today, 90 tomorrow from 08:00.
        assertEquals(at(2026, 12, 15, 9, 30), office.add(at(2026, 12, 14, 16, 30), 120));
    }

    @Test
    void skipsTheWeekend() {
        assertEquals(at(2026, 12, 21, 11, 30), office.add(at(2026, 12, 18, 16, 30), 240));
    }

    @Test
    void startsCountingAtOpeningTimeWhenRaisedBeforeIt() {
        assertEquals(at(2026, 12, 14, 9, 0), office.add(at(2026, 12, 14, 6, 15), 60));
    }

    @Test
    void ticketsRaisedAtTheWeekendStartOnMonday() {
        assertEquals(at(2026, 12, 21, 9, 0), office.add(at(2026, 12, 19, 22, 0), 60));
    }

    @Test
    void endingExactlyAtClosingTimeStaysOnThatDay() {
        assertEquals(at(2026, 12, 14, 17, 0), office.add(at(2026, 12, 14, 8, 0), 540));
    }

    @Test
    void skipsHolidays() {
        BusinessHours withHolidays = BusinessHours.parse("Africa/Nairobi", "MON-FRI 08:00-17:00", "2026-12-25");
        // Thursday 24 December 16:00 + 2 hours: Friday is Christmas, so Monday 28th 09:00.
        assertEquals(at(2026, 12, 28, 9, 0), withHolidays.add(at(2026, 12, 24, 16, 0), 120));
        assertFalse(withHolidays.isWorkingDay(LocalDate.of(2026, 12, 25)));
    }

    @Test
    void countsWorkingMinutesBetweenTwoMoments() {
        assertEquals(240, office.minutesBetween(at(2026, 12, 14, 9, 0), at(2026, 12, 14, 13, 0)));
        // Friday 16:00 to Monday 10:00: one hour on Friday, two on Monday.
        assertEquals(180, office.minutesBetween(at(2026, 12, 18, 16, 0), at(2026, 12, 21, 10, 0)));
        assertEquals(0, office.minutesBetween(at(2026, 12, 19, 9, 0), at(2026, 12, 20, 18, 0)));
        assertEquals(0, office.minutesBetween(at(2026, 12, 14, 13, 0), at(2026, 12, 14, 9, 0)));
    }

    @Test
    void addAndMinutesBetweenAgree() {
        Instant start = at(2026, 12, 17, 15, 47);
        for (int m : new int[]{0, 1, 59, 60, 61, 539, 540, 541, 1_620, 2_700, 10_000}) {
            assertEquals(m, office.minutesBetween(start, office.add(start, m)), "minutes " + m);
        }
    }

    @Test
    void parsesOtherWorkingWeeks() {
        BusinessHours h = BusinessHours.parse("Africa/Nairobi", "SUN-THU 07:30-16:30", "");
        assertTrue(h.isWorkingDay(LocalDate.of(2026, 12, 20)));       // Sunday
        assertFalse(h.isWorkingDay(LocalDate.of(2026, 12, 18)));      // Friday
        assertEquals(540, h.minutesPerDay());
        assertEquals("Monday to Friday, 08:00 to 17:00, Africa/Nairobi time", office.describe());
    }

    @Test
    void refusesSettingsThatMakeNoSense() {
        assertThrows(IllegalArgumentException.class, () -> BusinessHours.parse("Africa/Nairobi", "MON-FRI 17:00-08:00", ""));
        assertThrows(IllegalArgumentException.class, () -> BusinessHours.parse("Africa/Nairobi", "weekdays", ""));
        assertThrows(IllegalArgumentException.class, () -> BusinessHours.parse("Africa/Nairobi", "XYZ 08:00-17:00", ""));
        assertThrows(IllegalArgumentException.class, () -> office.add(Instant.EPOCH, -1));
    }

    @Test
    void knowsKenyasPublicHolidays() {
        assertEquals(LocalDate.of(2026, 4, 5), KenyaHolidays.easterSunday(2026));
        assertEquals(LocalDate.of(2027, 3, 28), KenyaHolidays.easterSunday(2027));
        assertEquals(LocalDate.of(2038, 4, 25), KenyaHolidays.easterSunday(2038));   // as late as it gets
        assertTrue(KenyaHolidays.isHoliday(LocalDate.of(2027, 3, 26)));              // Good Friday
        assertTrue(KenyaHolidays.isHoliday(LocalDate.of(2027, 3, 29)));              // Easter Monday
        assertTrue(KenyaHolidays.isHoliday(LocalDate.of(2026, 10, 20)));             // Mashujaa Day
        assertFalse(KenyaHolidays.isHoliday(LocalDate.of(2026, 10, 21)));
    }

    @Test
    void aHolidayOnASundayMovesToTheNextDayThatIsntOne() {
        // 10 October 2027 is a Sunday, so Monday is off. Christmas 2022 was a Sunday and Monday was already Boxing
        // Day, so Tuesday 27th was the day given.
        assertTrue(KenyaHolidays.isHoliday(LocalDate.of(2027, 10, 11)));
        assertTrue(KenyaHolidays.isHoliday(LocalDate.of(2022, 12, 27)));
        assertFalse(KenyaHolidays.isHoliday(LocalDate.of(2026, 12, 28)));
    }

    @Test
    void theWordKenyaTurnsPublicHolidaysOn() {
        BusinessHours h = BusinessHours.parse("Africa/Nairobi", "MON-FRI 08:00-17:00", "Kenya, 2027-03-10");
        assertFalse(h.isWorkingDay(LocalDate.of(2026, 12, 25)));
        assertFalse(h.isWorkingDay(LocalDate.of(2027, 1, 1)));
        assertFalse(h.isWorkingDay(LocalDate.of(2027, 3, 10)));
        assertTrue(h.isWorkingDay(LocalDate.of(2026, 12, 24)));
        // Thursday 24 December 16:00 + 2 hours: Christmas Friday, then the weekend, so Monday 09:00.
        assertEquals(at(2026, 12, 28, 9, 0), h.add(at(2026, 12, 24, 16, 0), 120));
        assertEquals("Monday to Friday, 08:00 to 17:00, Africa/Nairobi time, except Kenya's public holidays and 1 more holiday",
                h.describe());
        assertTrue(office.isWorkingDay(LocalDate.of(2026, 12, 25)), "only when asked for");
    }
}
