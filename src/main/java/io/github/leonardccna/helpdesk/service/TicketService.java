package io.github.leonardccna.helpdesk.service;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.Category;
import io.github.leonardccna.helpdesk.domain.Records.Comment;
import io.github.leonardccna.helpdesk.domain.Records.Event;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.repo.CategoryRepo;
import io.github.leonardccna.helpdesk.repo.TicketRepo;
import io.github.leonardccna.helpdesk.repo.TicketRepo.Filter;
import io.github.leonardccna.helpdesk.repo.UserRepo;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Everything people do with tickets, and the rules about who may do it. */
public final class TicketService {
    public static final int MAX_DESCRIPTION = 10_000;
    public static final int PAGE_SIZE = 25;

    private final Db db;
    private final Sla sla;
    private final Clock clock;
    private final int autoCloseDays;

    public TicketService(Db db, Sla sla, Clock clock, int autoCloseDays) {
        this.db = db;
        this.sla = sla;
        this.clock = clock;
        this.autoCloseDays = autoCloseDays;
    }

    public Sla sla() {
        return sla;
    }

    public Instant now() {
        return clock.instant();
    }

    // ---- creating ----

    /**
     * Raises a ticket. IT can raise one for someone else ({@code forUserId}), for a problem reported by phone or
     * in person; the ticket is then theirs, as if they had raised it.
     */
    public long create(User user, Long forUserId, String subject, String description, Priority priority,
                       int categoryId) {
        boolean onBehalf = forUserId != null && forUserId != user.id();
        if (onBehalf) {
            requireStaff(user, "Only IT can raise tickets for someone else.");
        }
        String s = subject == null ? "" : subject.strip().replaceAll("\\s+", " ");
        String d = description == null ? "" : description.strip();
        if (s.length() < 3 || s.length() > 200) {
            throw new Problem.Invalid("Give the ticket a short subject, between 3 and 200 characters.");
        }
        if (d.isEmpty()) {
            throw new Problem.Invalid("Describe the problem: what you were doing, and what happened.");
        }
        if (d.length() > MAX_DESCRIPTION) {
            throw new Problem.Invalid("Keep the description under " + MAX_DESCRIPTION + " characters.");
        }
        Priority p = priority == null ? Priority.NORMAL : priority;
        Instant now = clock.instant();
        return db.tx(c -> {
            Category cat = CategoryRepo.find(c, categoryId);
            if (cat == null || !cat.active()) {
                throw new Problem.Invalid("Choose a category.");
            }
            long requesterId = user.id();
            if (onBehalf) {
                User r = UserRepo.find(c, forUserId);
                if (r == null || !r.active()) {
                    throw new Problem.Invalid("Choose an active account to raise the ticket for.");
                }
                requesterId = r.id();
            }
            long id = TicketRepo.insert(c, s, d, p, categoryId, requesterId, now,
                    sla.responseDue(p, now), sla.resolutionDue(p, now, 0));
            TicketRepo.addEvent(c, id, user.id(), "created", null, p.label(), now);
            if (onBehalf) {
                TicketRepo.addEvent(c, id, user.id(), "raised-for", null, UserRepo.find(c, requesterId).name(), now);
            }
            return id;
        });
    }

    // ---- reading ----

    /** A ticket with everything its page needs, already filtered for this user. */
    public record View(Ticket ticket, List<Comment> comments, List<Event> events, List<User> staff,
                       List<Category> categories, Set<Status> statuses, boolean canReply, boolean canAddNote,
                       boolean canEdit, Sla.State slaState, boolean responseOverdue) {
    }

    public View view(User user, long id) {
        return db.read(c -> {
            Ticket t = visible(c, user, id);
            boolean staff = user.role().isStaff();
            return new View(t,
                    TicketRepo.comments(c, id, staff),
                    staff ? TicketRepo.events(c, id) : List.of(),
                    staff ? UserRepo.staff(c) : List.of(),
                    staff ? CategoryRepo.active(c) : List.of(),
                    allowedStatuses(user, t),
                    t.status() != Status.CLOSED,
                    staff && t.status() != Status.CLOSED,
                    staff && t.status() != Status.CLOSED,
                    sla.state(t, clock.instant()),
                    sla.responseOverdue(t, clock.instant()));
        });
    }

    /** One page of tickets. Requesters only ever get their own. */
    public record Page(List<Ticket> tickets, long total, int page, int pages) {
    }

    public Page list(User user, Filter filter, int page) {
        Filter f = scoped(user, filter);
        return db.read(c -> {
            long total = TicketRepo.count(c, f);
            int pages = (int) Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            int p = Math.min(Math.max(1, page), pages);
            return new Page(TicketRepo.search(c, f, PAGE_SIZE, (p - 1) * PAGE_SIZE), total, p, pages);
        });
    }

    /** Every matching ticket, for the CSV export. Staff only. */
    public List<Ticket> export(User user, Filter filter) {
        requireStaff(user, "Only IT can export tickets.");
        return db.read(c -> TicketRepo.search(c, filter, 10_000, 0));
    }

    public List<Category> categories() {
        return db.read(CategoryRepo::active);
    }

    public List<User> staff() {
        return db.read(UserRepo::staff);
    }

    private static Filter scoped(User user, Filter f) {
        if (user.role().isStaff()) {
            return f;
        }
        return new Filter(f.statuses(), f.priority(), f.categoryId(), null, false, user.id(), f.query(), f.sort());
    }

    private Ticket visible(Connection c, User user, long id) throws SQLException {
        Ticket t = TicketRepo.find(c, id);
        if (t == null || (!user.role().isStaff() && t.requesterId() != user.id())) {
            throw new Problem.NotFound("There's no ticket HD-" + id + ", or it isn't yours.");
        }
        return t;
    }

    /** The statuses this user may move this ticket to. */
    public Set<Status> allowedStatuses(User user, Ticket t) {
        if (user.role().isStaff()) {
            return t.status().next();
        }
        Set<Status> out = EnumSet.noneOf(Status.class);
        if (t.requesterId() == user.id()) {
            if (t.status() == Status.RESOLVED) {
                out.add(Status.OPEN);
            }
            if (t.status() != Status.CLOSED) {
                out.add(Status.CLOSED);
            }
        }
        return out;
    }

    // ---- changing ----

    /**
     * Adds a reply or an internal note. Staff can set a new status in the same step ("reply and mark waiting
     * on requester"). When the requester replies to a ticket that was waiting on them or resolved, it opens again.
     */
    public void comment(User user, long id, String body, boolean internal, Status then) {
        String b = body == null ? "" : body.strip();
        if (b.isEmpty()) {
            throw new Problem.Invalid("Write something before sending.");
        }
        if (b.length() > MAX_DESCRIPTION) {
            throw new Problem.Invalid("Keep replies under " + MAX_DESCRIPTION + " characters.");
        }
        boolean staff = user.role().isStaff();
        if (internal && !staff) {
            throw new Problem.Forbidden("Only IT can add internal notes.");
        }
        Instant now = clock.instant();
        db.tx(c -> {
            lock(c, id);
            Ticket t = visible(c, user, id);
            if (t.status() == Status.CLOSED) {
                throw new Problem.Invalid("This ticket is closed. Open a new one and mention " + t.number() + ".");
            }
            TicketRepo.addComment(c, id, user.id(), b, internal, now);
            Ticket next = touch(t, now);
            if (staff && !internal && t.firstResponseAt() == null) {
                next = with(next).firstResponseAt(now).build();
            }
            // Requesters can't pick a status with their reply; it only reopens tickets as described above.
            Status target = staff ? then : null;
            if (!staff && (t.status() == Status.PENDING || t.status() == Status.RESOLVED)) {
                target = Status.OPEN;
            } else if (staff && target == null && !internal && t.status() == Status.NEW) {
                target = Status.OPEN;
            }
            if (target != null && target != t.status()) {
                if (!allowedStatuses(user, t).contains(target) && staff) {
                    throw new Problem.Invalid("A " + t.status().label().toLowerCase() + " ticket can't become "
                            + target.label().toLowerCase() + ".");
                }
                next = moveTo(c, next, target, user, now);
            }
            if (!TicketRepo.save(c, next)) {
                throw new IllegalStateException("Ticket changed while locked");
            }
            return null;
        });
    }

    public void changeStatus(User user, long id, int version, Status to) {
        Instant now = clock.instant();
        db.tx(c -> {
            Ticket t = visible(c, user, id);
            if (to == null || !allowedStatuses(user, t).contains(to)) {
                throw new Problem.Invalid("A " + t.status().label().toLowerCase() + " ticket can't become "
                        + (to == null ? "that" : to.label().toLowerCase()) + ".");
            }
            checkVersion(t, version);
            save(c, moveTo(c, touch(t, now), to, user, now));
            return null;
        });
    }

    public void assign(User user, long id, int version, Long assigneeId) {
        requireStaff(user, "Only IT can assign tickets.");
        Instant now = clock.instant();
        db.tx(c -> {
            Ticket t = visible(c, user, id);
            requireOpen(t);
            checkVersion(t, version);
            if (Objects.equals(t.assigneeId(), assigneeId)) {
                return null;
            }
            String newName = null;
            if (assigneeId != null) {
                User a = UserRepo.find(c, assigneeId);
                if (a == null || !a.active() || !a.role().isStaff()) {
                    throw new Problem.Invalid("Tickets can only be assigned to active IT staff.");
                }
                newName = a.name();
            }
            Ticket next = with(touch(t, now)).assigneeId(assigneeId).build();
            TicketRepo.addEvent(c, id, user.id(), "assigned", t.assigneeName(), newName, now);
            if (t.status() == Status.NEW && assigneeId != null) {
                next = moveTo(c, next, Status.OPEN, user, now);
            }
            save(c, next);
            return null;
        });
    }

    /** Changes priority and category. A new priority recalculates the targets from when the ticket was raised. */
    public void update(User user, long id, int version, Priority priority, int categoryId) {
        requireStaff(user, "Only IT can change priority or category.");
        Instant now = clock.instant();
        db.tx(c -> {
            Ticket t = visible(c, user, id);
            requireOpen(t);
            checkVersion(t, version);
            Ticket next = touch(t, now);
            boolean changed = false;
            if (priority != null && priority != t.priority()) {
                Builder b = with(next).priority(priority)
                        .resolutionDue(sla.resolutionDue(priority, t.createdAt(), t.pausedMinutes()));
                if (t.firstResponseAt() == null) {
                    b.responseDue(sla.responseDue(priority, t.createdAt()));
                }
                next = b.build();
                TicketRepo.addEvent(c, id, user.id(), "priority", t.priority().label(), priority.label(), now);
                changed = true;
            }
            if (categoryId != t.categoryId()) {
                Category cat = CategoryRepo.find(c, categoryId);
                if (cat == null || !cat.active()) {
                    throw new Problem.Invalid("Choose a category.");
                }
                next = with(next).categoryId(categoryId).build();
                TicketRepo.addEvent(c, id, user.id(), "category", t.categoryName(), cat.name(), now);
                changed = true;
            }
            if (changed) {
                save(c, next);
            }
            return null;
        });
    }

    /**
     * Closes tickets that have sat resolved for {@code autoCloseDays} working days without the requester
     * reopening them. Run every few minutes by the app. Returns how many it closed.
     */
    public int autoClose() {
        Instant now = clock.instant();
        long minutes = (long) autoCloseDays * sla.hours().minutesPerDay();
        return db.tx(c -> {
            int closed = 0;
            for (Ticket t : TicketRepo.resolvedBefore(c, now)) {
                if (sla.hours().add(t.resolvedAt(), minutes).isAfter(now)) {
                    continue;
                }
                Ticket next = with(touch(t, now)).status(Status.CLOSED).closedAt(now).build();
                if (TicketRepo.save(c, next)) {
                    TicketRepo.addEvent(c, t.id(), null, "status", t.status().label(), "Closed automatically", now);
                    closed++;
                }
            }
            return closed;
        });
    }

    // ---- dashboard ----

    public record Dashboard(Map<Status, Long> byStatus, List<Ticket> attention, long unassigned, long mine,
                            long breached, long atRisk, Map<String, Long> byCategory, Duration medianResolution,
                            long resolvedRecently, double metRate) {
    }

    /** The numbers on IT's home page. "Recently" means the last 30 days. */
    public Dashboard dashboard(User user) {
        requireStaff(user, "Only IT can see the dashboard.");
        Instant now = clock.instant();
        return db.read(c -> {
            List<Ticket> active = TicketRepo.search(c, Filter.active(), 10_000, 0);
            Map<Status, Long> byStatus = new EnumMap<>(Status.class);
            for (Status s : EnumSet.of(Status.NEW, Status.OPEN, Status.PENDING)) {
                byStatus.put(s, 0L);
            }
            long unassigned = 0;
            long mine = 0;
            long breached = 0;
            long atRisk = 0;
            List<Ticket> attention = new ArrayList<>();
            for (Ticket t : active) {
                byStatus.merge(t.status(), 1L, Long::sum);
                if (t.assigneeId() == null) {
                    unassigned++;
                } else if (t.assigneeId() == user.id()) {
                    mine++;
                }
                Sla.State s = sla.state(t, now);
                if (s == Sla.State.BREACHED) {
                    breached++;
                } else if (s == Sla.State.AT_RISK) {
                    atRisk++;
                }
                if (s == Sla.State.BREACHED || s == Sla.State.AT_RISK || sla.responseOverdue(t, now)
                        || (t.assigneeId() == null && t.status() == Status.NEW)) {
                    attention.add(t);
                }
            }
            attention.sort(Comparator.comparing(Ticket::resolutionDue));

            List<Ticket> recent = TicketRepo.createdSince(c, now.minus(Duration.ofDays(30)));
            Map<String, Long> byCategory = new LinkedHashMap<>();
            recent.stream().map(Ticket::categoryName).sorted().forEach(n -> byCategory.merge(n, 1L, Long::sum));
            List<Map.Entry<String, Long>> sorted = new ArrayList<>(byCategory.entrySet());
            sorted.sort(Map.Entry.<String, Long>comparingByValue().reversed());
            Map<String, Long> top = new LinkedHashMap<>();
            sorted.forEach(e -> top.put(e.getKey(), e.getValue()));

            List<Long> minutes = new ArrayList<>();
            int met = 0;
            for (Ticket t : recent) {
                if (t.resolvedAt() != null) {
                    minutes.add(sla.hours().minutesBetween(t.createdAt(), t.resolvedAt()));
                    if (!t.resolvedAt().isAfter(t.resolutionDue())) {
                        met++;
                    }
                }
            }
            minutes.sort(null);
            Duration median = minutes.isEmpty() ? null : Duration.ofMinutes(minutes.get(minutes.size() / 2));
            double rate = minutes.isEmpty() ? Double.NaN : (double) met / minutes.size();
            return new Dashboard(byStatus, attention.subList(0, Math.min(10, attention.size())), unassigned, mine,
                    breached, atRisk, top, median, minutes.size(), rate);
        });
    }

    // ---- helpers ----

    /** Applies a status change and everything that comes with it: the SLA clock, timestamps and history. */
    private Ticket moveTo(Connection c, Ticket t, Status to, User user, Instant now) throws SQLException {
        Builder b = with(t).status(to);
        if (t.status() == Status.PENDING && t.pausedSince() != null) {
            int paused = t.pausedMinutes() + sla.pausedMinutes(t.pausedSince(), now);
            b.pausedSince(null).pausedMinutes(paused).resolutionDue(sla.resolutionDue(t.priority(), t.createdAt(), paused));
        }
        if (to == Status.PENDING) {
            b.pausedSince(now);
        }
        if (to == Status.RESOLVED) {
            b.resolvedAt(now);
        }
        if (to == Status.OPEN && t.status() == Status.RESOLVED) {
            b.resolvedAt(null);
        }
        if (to == Status.CLOSED) {
            b.closedAt(now);
        }
        String label = t.status() == Status.RESOLVED && to == Status.OPEN ? "Reopened" : to.label();
        TicketRepo.addEvent(c, t.id(), user.id(), "status", t.status().label(), label, now);
        return b.build();
    }

    private static Ticket touch(Ticket t, Instant now) {
        return with(t).updatedAt(now).build();
    }

    private static void lock(Connection c, long id) throws SQLException {
        Db.one(c, "SELECT id FROM tickets WHERE id = ? FOR UPDATE", rs -> rs.getLong(1), id);
    }

    private static void checkVersion(Ticket t, int version) {
        if (t.version() != version) {
            throw new Problem.Conflict("Someone else updated " + t.number()
                    + " while you had it open. Here's the latest; check it and try again.");
        }
    }

    private static void save(Connection c, Ticket t) throws SQLException {
        if (!TicketRepo.save(c, t)) {
            throw new Problem.Conflict("Someone else updated " + t.number()
                    + " at the same moment. Here's the latest; check it and try again.");
        }
    }

    private static void requireOpen(Ticket t) {
        if (t.status() == Status.CLOSED) {
            throw new Problem.Invalid(t.number() + " is closed and can't be changed.");
        }
    }

    private static void requireStaff(User user, String message) {
        if (user == null || !user.role().isStaff()) {
            throw new Problem.Forbidden(message);
        }
    }

    // A small builder, since records can't be changed in place.
    private static Builder with(Ticket t) {
        return new Builder(t);
    }

    private static final class Builder {
        private Status status;
        private Priority priority;
        private int categoryId;
        private Long assigneeId;
        private Instant updatedAt;
        private Instant firstResponseAt;
        private Instant resolvedAt;
        private Instant closedAt;
        private Instant pausedSince;
        private int pausedMinutes;
        private Instant responseDue;
        private Instant resolutionDue;
        private final Ticket t;

        Builder(Ticket t) {
            this.t = t;
            status = t.status();
            priority = t.priority();
            categoryId = t.categoryId();
            assigneeId = t.assigneeId();
            updatedAt = t.updatedAt();
            firstResponseAt = t.firstResponseAt();
            resolvedAt = t.resolvedAt();
            closedAt = t.closedAt();
            pausedSince = t.pausedSince();
            pausedMinutes = t.pausedMinutes();
            responseDue = t.responseDue();
            resolutionDue = t.resolutionDue();
        }

        Builder status(Status v) { status = v; return this; }
        Builder priority(Priority v) { priority = v; return this; }
        Builder categoryId(int v) { categoryId = v; return this; }
        Builder assigneeId(Long v) { assigneeId = v; return this; }
        Builder updatedAt(Instant v) { updatedAt = v; return this; }
        Builder firstResponseAt(Instant v) { firstResponseAt = v; return this; }
        Builder resolvedAt(Instant v) { resolvedAt = v; return this; }
        Builder closedAt(Instant v) { closedAt = v; return this; }
        Builder pausedSince(Instant v) { pausedSince = v; return this; }
        Builder pausedMinutes(int v) { pausedMinutes = v; return this; }
        Builder responseDue(Instant v) { responseDue = v; return this; }
        Builder resolutionDue(Instant v) { resolutionDue = v; return this; }

        Ticket build() {
            return new Ticket(t.id(), t.subject(), t.description(), status, priority, categoryId, t.categoryName(),
                    t.requesterId(), t.requesterName(), t.requesterDepartment(), assigneeId, t.assigneeName(),
                    t.createdAt(), updatedAt, firstResponseAt, resolvedAt, closedAt, pausedSince, pausedMinutes,
                    responseDue, resolutionDue, t.version());
        }
    }
}
