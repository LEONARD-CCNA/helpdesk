package io.github.leonardccna.helpdesk.domain;

import io.github.leonardccna.helpdesk.TestSupport;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.github.leonardccna.helpdesk.TestSupport.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlaAndStatusTest {
    private final Sla sla = TestSupport.sla();

    private Ticket ticket(Status status, Priority p, Instant created, Instant resolved, Instant pausedSince) {
        return new Ticket(1, "s", "d", status, p, 1, "c", 1, "r", null, null, null, created, created, null, resolved,
                null, pausedSince, 0, sla.responseDue(p, created), sla.resolutionDue(p, created, 0), 0);
    }

    @Test
    void targetsComeFromThePriority() {
        Instant created = at(2026, 12, 14, 9, 0);
        assertEquals(at(2026, 12, 14, 10, 0), sla.responseDue(Priority.URGENT, created));
        assertEquals(at(2026, 12, 14, 13, 0), sla.resolutionDue(Priority.URGENT, created, 0));
        assertEquals(at(2026, 12, 17, 9, 0), sla.resolutionDue(Priority.NORMAL, created, 0));
        assertEquals(at(2026, 12, 14, 14, 0), sla.resolutionDue(Priority.URGENT, created, 60), "paused time pushes it back");
    }

    @Test
    void stateFollowsTheClock() {
        Ticket t = ticket(Status.OPEN, Priority.URGENT, at(2026, 12, 14, 9, 0), null, null);
        assertEquals(Sla.State.ON_TRACK, sla.state(t, at(2026, 12, 14, 10, 0)));
        assertEquals(Sla.State.AT_RISK, sla.state(t, at(2026, 12, 14, 12, 0)));
        assertEquals(Sla.State.BREACHED, sla.state(t, at(2026, 12, 14, 13, 1)));
        assertEquals(-61, sla.minutesLeft(t, at(2026, 12, 14, 14, 1)));
        assertTrue(sla.responseOverdue(t, at(2026, 12, 14, 10, 1)));
    }

    @Test
    void waitingOnTheRequesterStopsTheClock() {
        Ticket t = ticket(Status.PENDING, Priority.URGENT, at(2026, 12, 14, 9, 0), null, at(2026, 12, 14, 10, 0));
        assertEquals(Sla.State.PAUSED, sla.state(t, at(2026, 12, 16, 10, 0)));
        assertEquals(1_080, sla.pausedMinutes(at(2026, 12, 14, 10, 0), at(2026, 12, 16, 10, 0)));
    }

    @Test
    void finishedTicketsAreMetOrMissed() {
        Instant created = at(2026, 12, 14, 9, 0);
        assertEquals(Sla.State.MET, sla.state(ticket(Status.RESOLVED, Priority.URGENT, created, at(2026, 12, 14, 12, 0), null), created));
        assertEquals(Sla.State.MISSED, sla.state(ticket(Status.CLOSED, Priority.URGENT, created, at(2026, 12, 14, 15, 0), null), created));
    }

    @Test
    void statusesOnlyMoveAlongTheWorkflow() {
        assertTrue(Status.NEW.canMoveTo(Status.OPEN));
        assertTrue(Status.PENDING.canMoveTo(Status.OPEN));
        assertTrue(Status.RESOLVED.canMoveTo(Status.OPEN));
        assertFalse(Status.RESOLVED.canMoveTo(Status.PENDING));
        assertFalse(Status.OPEN.canMoveTo(Status.NEW));
        assertTrue(Status.CLOSED.next().isEmpty());
        for (Status s : Status.values()) {
            assertFalse(s.canMoveTo(s), s + " to itself");
        }
    }
}
