package io.github.leonardccna.helpdesk.repo;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.Comment;
import io.github.leonardccna.helpdesk.domain.Records.Event;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.domain.Status;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Tickets, their comments and their history. */
public final class TicketRepo {
    private TicketRepo() {
    }

    private static final String SELECT = """
            SELECT t.*, c.name AS category_name, r.name AS requester_name, r.department AS requester_department,
                   a.name AS assignee_name
            FROM tickets t
            JOIN categories c ON c.id = t.category_id
            JOIN users r ON r.id = t.requester_id
            LEFT JOIN users a ON a.id = t.assignee_id
            """;

    static Ticket map(ResultSet rs) throws SQLException {
        return new Ticket(rs.getLong("id"), rs.getString("subject"), rs.getString("description"),
                Status.valueOf(rs.getString("status")), Priority.valueOf(rs.getString("priority")),
                rs.getInt("category_id"), rs.getString("category_name"),
                rs.getLong("requester_id"), rs.getString("requester_name"), rs.getString("requester_department"),
                Db.nullableLong(rs, "assignee_id"), rs.getString("assignee_name"),
                Db.instant(rs, "created_at"), Db.instant(rs, "updated_at"), Db.instant(rs, "first_response_at"),
                Db.instant(rs, "resolved_at"), Db.instant(rs, "closed_at"), Db.instant(rs, "paused_since"),
                rs.getInt("paused_minutes"), Db.instant(rs, "response_due"), Db.instant(rs, "resolution_due"),
                rs.getInt("version"));
    }

    public static Ticket find(Connection c, long id) throws SQLException {
        return Db.one(c, SELECT + " WHERE t.id = ?", TicketRepo::map, id);
    }

    public static long insert(Connection c, String subject, String description, Priority priority, int categoryId,
                              long requesterId, Instant now, Instant responseDue, Instant resolutionDue)
            throws SQLException {
        return Db.insert(c, """
                        INSERT INTO tickets (subject, description, status, priority, category_id, requester_id,
                            created_at, updated_at, response_due, resolution_due)
                        VALUES (?, ?, 'NEW', ?, ?, ?, ?, ?, ?, ?)""",
                subject, description, priority, categoryId, requesterId, now, now, responseDue, resolutionDue);
    }

    /**
     * Saves a changed ticket, but only if nobody else has saved it since it was read. Returns false when the
     * version has moved on, so the caller can tell the user instead of silently overwriting their colleague.
     */
    public static boolean save(Connection c, Ticket t) throws SQLException {
        return Db.update(c, """
                        UPDATE tickets SET status = ?, priority = ?, category_id = ?, assignee_id = ?, updated_at = ?,
                            first_response_at = ?, resolved_at = ?, closed_at = ?, paused_since = ?, paused_minutes = ?,
                            response_due = ?, resolution_due = ?, version = version + 1
                        WHERE id = ? AND version = ?""",
                t.status(), t.priority(), t.categoryId(), t.assigneeId(), t.updatedAt(), t.firstResponseAt(),
                t.resolvedAt(), t.closedAt(), t.pausedSince(), t.pausedMinutes(), t.responseDue(),
                t.resolutionDue(), t.id(), t.version()) == 1;
    }

    // ---- searching ----

    public enum Sort { DUE, NEWEST, UPDATED }

    /**
     * What to list. {@code requesterId} limits the list to one person's tickets, which is how requesters
     * only ever see their own.
     */
    public record Filter(Set<Status> statuses, Priority priority, Integer categoryId, Long assigneeId,
                         boolean unassigned, Long requesterId, String query, Sort sort) {

        public static Filter active() {
            return new Filter(EnumSet.of(Status.NEW, Status.OPEN, Status.PENDING), null, null, null, false, null,
                    null, Sort.DUE);
        }
    }

    private static final Pattern NUMBER = Pattern.compile("(?i)^\\s*(?:HD-?)?(\\d{1,12})\\s*$");

    private static String where(Filter f, List<Object> params) {
        List<String> clauses = new ArrayList<>();
        if (f.statuses() != null && !f.statuses().isEmpty() && f.statuses().size() < Status.values().length) {
            clauses.add("t.status IN (" + String.join(", ", f.statuses().stream().map(s -> "?").toList()) + ")");
            params.addAll(f.statuses());
        }
        if (f.priority() != null) {
            clauses.add("t.priority = ?");
            params.add(f.priority());
        }
        if (f.categoryId() != null) {
            clauses.add("t.category_id = ?");
            params.add(f.categoryId());
        }
        if (f.unassigned()) {
            clauses.add("t.assignee_id IS NULL");
        } else if (f.assigneeId() != null) {
            clauses.add("t.assignee_id = ?");
            params.add(f.assigneeId());
        }
        if (f.requesterId() != null) {
            clauses.add("t.requester_id = ?");
            params.add(f.requesterId());
        }
        if (f.query() != null && !f.query().isBlank()) {
            Matcher m = NUMBER.matcher(f.query());
            String like = "%" + escapeLike(f.query().strip().toLowerCase(java.util.Locale.ROOT)) + "%";
            if (m.matches()) {
                clauses.add("(t.id = ? OR LOWER(t.subject) LIKE ? ESCAPE '!')");
                params.add(Long.parseLong(m.group(1)));
                params.add(like);
            } else {
                clauses.add("(LOWER(t.subject) LIKE ? ESCAPE '!' OR LOWER(t.description) LIKE ? ESCAPE '!' "
                        + "OR LOWER(r.name) LIKE ? ESCAPE '!')");
                params.add(like);
                params.add(like);
                params.add(like);
            }
        }
        return clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
    }

    /** Makes % and _ in a search mean themselves rather than wildcards. */
    static String escapeLike(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static String order(Sort sort) {
        return switch (sort == null ? Sort.DUE : sort) {
            case DUE -> " ORDER BY CASE t.status WHEN 'NEW' THEN 0 WHEN 'OPEN' THEN 0 WHEN 'PENDING' THEN 1 "
                    + "WHEN 'RESOLVED' THEN 2 ELSE 3 END, t.resolution_due, t.id";
            case NEWEST -> " ORDER BY t.created_at DESC, t.id DESC";
            case UPDATED -> " ORDER BY t.updated_at DESC, t.id DESC";
        };
    }

    public static List<Ticket> search(Connection c, Filter f, int limit, int offset) throws SQLException {
        List<Object> params = new ArrayList<>();
        String sql = SELECT + where(f, params) + order(f.sort()) + " LIMIT ? OFFSET ?";
        params.add(limit);
        params.add(offset);
        return Db.list(c, sql, TicketRepo::map, params.toArray());
    }

    public static long count(Connection c, Filter f) throws SQLException {
        List<Object> params = new ArrayList<>();
        String sql = "SELECT COUNT(*) FROM tickets t JOIN users r ON r.id = t.requester_id" + where(f, params);
        return Db.one(c, sql, rs -> rs.getLong(1), params.toArray());
    }

    /** Tickets resolved but not closed, resolved before {@code cutoff}: these close themselves. */
    public static List<Ticket> resolvedBefore(Connection c, Instant cutoff) throws SQLException {
        return Db.list(c, SELECT + " WHERE t.status = 'RESOLVED' AND t.resolved_at < ? ORDER BY t.id",
                TicketRepo::map, cutoff);
    }

    /** Tickets raised since {@code since}, for the dashboard's numbers. */
    public static List<Ticket> createdSince(Connection c, Instant since) throws SQLException {
        return Db.list(c, SELECT + " WHERE t.created_at >= ? ORDER BY t.id", TicketRepo::map, since);
    }

    // ---- comments and history ----

    public static long addComment(Connection c, long ticketId, long authorId, String body, boolean internal,
                                  Instant now) throws SQLException {
        return Db.insert(c, "INSERT INTO comments (ticket_id, author_id, body, internal, created_at) "
                + "VALUES (?, ?, ?, ?, ?)", ticketId, authorId, body, internal, now);
    }

    /** A ticket's comments, oldest first; internal notes only when {@code withInternal}. */
    public static List<Comment> comments(Connection c, long ticketId, boolean withInternal) throws SQLException {
        return Db.list(c, "SELECT m.*, u.name AS author_name, u.role AS author_role FROM comments m "
                        + "JOIN users u ON u.id = m.author_id WHERE m.ticket_id = ?"
                        + (withInternal ? "" : " AND m.internal = FALSE") + " ORDER BY m.created_at, m.id",
                rs -> new Comment(rs.getLong("id"), rs.getLong("ticket_id"), rs.getLong("author_id"),
                        rs.getString("author_name"), Role.valueOf(rs.getString("author_role")), rs.getString("body"),
                        rs.getBoolean("internal"), Db.instant(rs, "created_at")),
                ticketId);
    }

    public static void addEvent(Connection c, long ticketId, Long actorId, String kind, String oldValue,
                                String newValue, Instant now) throws SQLException {
        Db.insert(c, "INSERT INTO ticket_events (ticket_id, actor_id, kind, old_value, new_value, created_at) "
                + "VALUES (?, ?, ?, ?, ?, ?)", ticketId, actorId, kind, clip(oldValue), clip(newValue), now);
    }

    public static List<Event> events(Connection c, long ticketId) throws SQLException {
        return Db.list(c, "SELECT e.*, u.name AS actor_name FROM ticket_events e "
                        + "LEFT JOIN users u ON u.id = e.actor_id WHERE e.ticket_id = ? ORDER BY e.created_at, e.id",
                rs -> new Event(rs.getLong("id"), rs.getLong("ticket_id"), Db.nullableLong(rs, "actor_id"),
                        rs.getString("actor_name"), rs.getString("kind"), rs.getString("old_value"),
                        rs.getString("new_value"), Db.instant(rs, "created_at")),
                ticketId);
    }

    private static String clip(String s) {
        return s == null || s.length() <= 200 ? s : s.substring(0, 199) + "…";
    }
}
