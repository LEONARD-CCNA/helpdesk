package io.github.leonardccna.helpdesk.domain;

import io.github.leonardccna.helpdesk.domain.Records.Ticket;

import java.time.Instant;

/** Service targets: when a ticket is due, and how it's doing against that. */
public final class Sla {

    /** How a ticket stands against its resolution target. */
    public enum State {
        ON_TRACK("On track"),
        AT_RISK("Due soon"),
        BREACHED("Overdue"),
        PAUSED("Clock stopped"),
        MET("Met"),
        MISSED("Missed");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private final BusinessHours hours;

    public Sla(BusinessHours hours) {
        this.hours = hours;
    }

    public BusinessHours hours() {
        return hours;
    }

    public Instant responseDue(Priority priority, Instant created) {
        return hours.add(created, priority.responseMinutes());
    }

    /** The resolution deadline, pushed back by the working minutes spent waiting on the requester. */
    public Instant resolutionDue(Priority priority, Instant created, int pausedMinutes) {
        return hours.add(created, (long) priority.resolutionMinutes() + pausedMinutes);
    }

    /** Working minutes the ticket has been waiting on the requester since {@code pausedSince}. */
    public int pausedMinutes(Instant pausedSince, Instant now) {
        return (int) Math.min(Integer.MAX_VALUE, hours.minutesBetween(pausedSince, now));
    }

    public State state(Ticket t, Instant now) {
        if (t.status() == Status.RESOLVED || t.status() == Status.CLOSED) {
            Instant done = t.resolvedAt() != null ? t.resolvedAt() : t.closedAt();
            return done != null && !done.isAfter(t.resolutionDue()) ? State.MET : State.MISSED;
        }
        if (t.status() == Status.PENDING) {
            return State.PAUSED;
        }
        if (now.isAfter(t.resolutionDue())) {
            return State.BREACHED;
        }
        long left = hours.minutesBetween(now, t.resolutionDue());
        long target = t.priority().resolutionMinutes();
        return left <= Math.max(60, target / 4) ? State.AT_RISK : State.ON_TRACK;
    }

    /** True when nobody from IT has replied and the response target has passed. */
    public boolean responseOverdue(Ticket t, Instant now) {
        return t.firstResponseAt() == null && t.status().isActive() && now.isAfter(t.responseDue());
    }

    /** Working minutes left until the resolution target, negative when it has passed. */
    public long minutesLeft(Ticket t, Instant now) {
        return now.isAfter(t.resolutionDue())
                ? -hours.minutesBetween(t.resolutionDue(), now)
                : hours.minutesBetween(now, t.resolutionDue());
    }
}
