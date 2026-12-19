package io.github.leonardccna.helpdesk.domain;

import java.time.Instant;

/** The plain data the app passes around. Rules live in the services, not here. */
public final class Records {
    private Records() {
    }

    public record User(long id, String email, String name, Role role, String department, String passwordHash,
                       boolean active, boolean mustChangePassword, Instant createdAt) {
    }

    public record Category(int id, String name, boolean active) {
    }

    public record Ticket(long id, String subject, String description, Status status, Priority priority,
                         int categoryId, String categoryName,
                         long requesterId, String requesterName, String requesterDepartment,
                         Long assigneeId, String assigneeName,
                         Instant createdAt, Instant updatedAt, Instant firstResponseAt, Instant resolvedAt,
                         Instant closedAt, Instant pausedSince, int pausedMinutes,
                         Instant responseDue, Instant resolutionDue, int version) {

        /** The ticket number people quote on the phone. */
        public String number() {
            return "HD-" + id;
        }
    }

    /** A reply the requester sees, or an internal note only IT sees. */
    public record Comment(long id, long ticketId, long authorId, String authorName, Role authorRole, String body,
                          boolean internal, Instant createdAt) {
    }

    public record Event(long id, long ticketId, Long actorId, String actorName, String kind, String oldValue,
                        String newValue, Instant createdAt) {
    }
}
