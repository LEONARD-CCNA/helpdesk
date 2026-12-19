package io.github.leonardccna.helpdesk.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Where a ticket is in its life.
 *
 * <pre>
 *   NEW --> OPEN <--> PENDING
 *    |       |          |
 *    +-------+----------+--> RESOLVED --> CLOSED
 *                               |
 *                               +--> OPEN (reopened)
 * </pre>
 *
 * Any ticket that isn't closed can also be closed directly, for example when the requester no longer needs help.
 */
public enum Status {
    NEW("New"),
    OPEN("Open"),
    PENDING("Waiting on requester"),
    RESOLVED("Resolved"),
    CLOSED("Closed");

    private final String label;

    Status(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    /** Still needs work from IT. */
    public boolean isActive() {
        return this == NEW || this == OPEN || this == PENDING;
    }

    public Set<Status> next() {
        return switch (this) {
            case NEW -> EnumSet.of(OPEN, PENDING, RESOLVED, CLOSED);
            case OPEN -> EnumSet.of(PENDING, RESOLVED, CLOSED);
            case PENDING -> EnumSet.of(OPEN, RESOLVED, CLOSED);
            case RESOLVED -> EnumSet.of(OPEN, CLOSED);
            case CLOSED -> EnumSet.noneOf(Status.class);
        };
    }

    public boolean canMoveTo(Status to) {
        return next().contains(to);
    }
}
