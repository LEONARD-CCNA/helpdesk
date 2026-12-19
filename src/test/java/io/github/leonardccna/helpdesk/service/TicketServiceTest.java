package io.github.leonardccna.helpdesk.service;

import io.github.leonardccna.helpdesk.TestSupport;
import io.github.leonardccna.helpdesk.TestSupport.TestClock;
import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.repo.TicketRepo;
import io.github.leonardccna.helpdesk.repo.TicketRepo.Filter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;

import static io.github.leonardccna.helpdesk.TestSupport.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

// The clock starts on Monday 14 December 2026, 09:00 in Nairobi.
class TicketServiceTest {
    private static Db db;
    private TestClock clock;
    private TicketService tickets;
    private User brian;
    private User lucy;
    private User agent;
    private User otherAgent;
    private int hardware;

    @BeforeAll
    static void open() {
        db = TestSupport.database();
    }

    @AfterAll
    static void close() {
        db.close();
    }

    @BeforeEach
    void setUp() {
        TestSupport.reset(db);
        clock = new TestClock(at(2026, 12, 14, 9, 0));
        tickets = TestSupport.tickets(db, clock);
        brian = TestSupport.user(db, "brian@example.co.ke", Role.REQUESTER);
        lucy = TestSupport.user(db, "lucy@example.co.ke", Role.REQUESTER);
        agent = TestSupport.user(db, "wanjiru@example.co.ke", Role.AGENT);
        otherAgent = TestSupport.user(db, "otieno@example.co.ke", Role.AGENT);
        hardware = TestSupport.category(db, "Hardware");
    }

    private long raise(User who, Priority p) {
        return tickets.create(who, null, "Laptop won't start", "It beeps three times.", p, hardware);
    }

    private Ticket get(long id) {
        return db.read(c -> TicketRepo.find(c, id));
    }

    @Test
    void aNewTicketGetsTargetsFromItsPriority() {
        long id = raise(brian, Priority.HIGH);
        Ticket t = get(id);
        assertEquals(Status.NEW, t.status());
        assertEquals(brian.id(), t.requesterId());
        assertEquals(at(2026, 12, 14, 13, 0), t.responseDue());
        assertEquals(at(2026, 12, 15, 9, 0), t.resolutionDue(), "9 working hours: 8 on Monday, 1 on Tuesday");
    }

    @Test
    void badInputIsRefusedWithAReason() {
        assertThrows(Problem.Invalid.class, () -> tickets.create(brian, null, "Hi", "x", Priority.LOW, hardware));
        assertThrows(Problem.Invalid.class, () -> tickets.create(brian, null, "Laptop", "  ", Priority.LOW, hardware));
        assertThrows(Problem.Invalid.class, () -> tickets.create(brian, null, "Laptop", "x", Priority.LOW, 99_999));
        assertThrows(Problem.Invalid.class, () -> tickets.create(brian, null, "Laptop", "x".repeat(10_001), Priority.LOW, hardware));
    }

    @Test
    void requestersOnlySeeTheirOwnTickets() {
        long mine = raise(brian, Priority.NORMAL);
        long theirs = raise(lucy, Priority.NORMAL);
        assertEquals(mine, tickets.view(brian, mine).ticket().id());
        Problem.NotFound e = assertThrows(Problem.NotFound.class, () -> tickets.view(brian, theirs));
        assertTrue(e.getMessage().contains("isn't yours"));
        assertThrows(Problem.NotFound.class, () -> tickets.comment(brian, theirs, "hello", false, null));
        assertThrows(Problem.NotFound.class, () -> tickets.changeStatus(brian, theirs, 0, Status.CLOSED));
        List<Ticket> listed = tickets.list(brian, Filter.active(), 1).tickets();
        assertEquals(List.of(mine), listed.stream().map(Ticket::id).toList());
        // Even a filter asking for someone else's tickets is narrowed to their own.
        Filter sneaky = new Filter(EnumSet.allOf(Status.class), null, null, null, false, lucy.id(), null, TicketRepo.Sort.DUE);
        assertEquals(1, tickets.list(brian, sneaky, 1).total());
        assertEquals(2, tickets.list(agent, Filter.active(), 1).total());
    }

    @Test
    void internalNotesAreForItOnly() {
        long id = raise(brian, Priority.NORMAL);
        assertThrows(Problem.Forbidden.class, () -> tickets.comment(brian, id, "note", true, null));
        tickets.comment(agent, id, "Warranty expired last month.", true, null);
        tickets.comment(agent, id, "I'll bring a loan laptop.", false, null);
        assertEquals(1, tickets.view(brian, id).comments().size());
        assertEquals(2, tickets.view(agent, id).comments().size());
        assertTrue(tickets.view(brian, id).events().isEmpty(), "requesters don't see the history either");
    }

    @Test
    void theFirstItReplyIsTheResponseAndOpensTheTicket() {
        long id = raise(brian, Priority.NORMAL);
        clock.advance(Duration.ofMinutes(30));
        tickets.comment(agent, id, "Internal only", true, null);
        assertNull(get(id).firstResponseAt(), "an internal note isn't a reply");
        clock.advance(Duration.ofMinutes(30));
        tickets.comment(agent, id, "Looking now.", false, null);
        Ticket t = get(id);
        assertEquals(at(2026, 12, 14, 10, 0), t.firstResponseAt());
        assertEquals(Status.OPEN, t.status());
    }

    @Test
    void waitingOnTheRequesterPushesTheDeadlineBack() {
        long id = raise(brian, Priority.HIGH);                          // due Tuesday 09:00
        clock.set(at(2026, 12, 14, 10, 0));
        tickets.comment(agent, id, "Can you send a photo of the screen?", false, Status.PENDING);
        assertEquals(Status.PENDING, get(id).status());
        assertEquals(Sla.State.PAUSED, tickets.sla().state(get(id), at(2026, 12, 15, 16, 0)));
        clock.set(at(2026, 12, 15, 10, 0));                             // 9 working hours later
        tickets.comment(brian, id, "Photo attached to my email.", false, null);
        Ticket t = get(id);
        assertEquals(Status.OPEN, t.status(), "the requester's reply sends it back to IT");
        assertEquals(540, t.pausedMinutes());
        assertEquals(at(2026, 12, 16, 9, 0), t.resolutionDue(), "pushed back by the 9 hours it waited");
        assertNull(t.pausedSince());
    }

    @Test
    void requestersCantChooseAStatusWithTheirReply() {
        long id = raise(brian, Priority.NORMAL);
        tickets.comment(brian, id, "Any news?", false, Status.RESOLVED);
        assertEquals(Status.NEW, get(id).status());
    }

    @Test
    void replyingToAResolvedTicketReopensIt() {
        long id = raise(brian, Priority.NORMAL);
        tickets.comment(agent, id, "Replaced the battery.", false, Status.RESOLVED);
        assertNotNull(get(id).resolvedAt());
        tickets.comment(brian, id, "It died again this morning.", false, null);
        Ticket t = get(id);
        assertEquals(Status.OPEN, t.status());
        assertNull(t.resolvedAt());
        assertTrue(db.read(c -> TicketRepo.events(c, id)).stream().anyMatch(e -> "Reopened".equals(e.newValue())));
    }

    @Test
    void requestersCanCloseOrReopenTheirOwnTicketButNothingElse() {
        long id = raise(brian, Priority.NORMAL);
        assertEquals(EnumSet.of(Status.CLOSED), tickets.view(brian, id).statuses());
        assertThrows(Problem.Invalid.class, () -> tickets.changeStatus(brian, id, 0, Status.RESOLVED));
        tickets.changeStatus(brian, id, 0, Status.CLOSED);
        assertEquals(Status.CLOSED, get(id).status());
        assertThrows(Problem.Invalid.class, () -> tickets.comment(brian, id, "one more thing", false, null));
    }

    @Test
    void aStaleFormIsRefusedInsteadOfOverwritingSomeoneElse() {
        long id = raise(brian, Priority.NORMAL);
        int seen = get(id).version();
        tickets.assign(agent, id, seen, agent.id());
        Problem.Conflict e = assertThrows(Problem.Conflict.class, () -> tickets.assign(otherAgent, id, seen, otherAgent.id()));
        assertTrue(e.getMessage().contains("Someone else updated"));
        assertEquals(Long.valueOf(agent.id()), get(id).assigneeId());
    }

    @Test
    void assigningOpensTheTicketAndOnlyItStaffCanBeAssigned() {
        long id = raise(brian, Priority.NORMAL);
        assertThrows(Problem.Forbidden.class, () -> tickets.assign(brian, id, 0, brian.id()));
        assertThrows(Problem.Invalid.class, () -> tickets.assign(agent, id, 0, lucy.id()));
        tickets.assign(agent, id, 0, otherAgent.id());
        Ticket t = get(id);
        assertEquals(Long.valueOf(otherAgent.id()), t.assigneeId());
        assertEquals(Status.OPEN, t.status());
    }

    @Test
    void aNewPriorityRecalculatesTheTargetsFromTheStart() {
        long id = raise(brian, Priority.LOW);
        clock.set(at(2026, 12, 14, 11, 0));
        tickets.update(agent, id, 0, Priority.URGENT, hardware);
        Ticket t = get(id);
        assertEquals(at(2026, 12, 14, 10, 0), t.responseDue());
        assertEquals(at(2026, 12, 14, 13, 0), t.resolutionDue());
        assertThrows(Problem.Forbidden.class, () -> tickets.update(brian, id, t.version(), Priority.LOW, hardware));
    }

    @Test
    void itCanRaiseATicketForSomeoneWhoPhoned() {
        long id = tickets.create(agent, brian.id(), "Can't log in", "Called at 09:00.", Priority.HIGH, hardware);
        assertEquals(brian.id(), get(id).requesterId());
        assertEquals(id, tickets.view(brian, id).ticket().id());
        assertThrows(Problem.Forbidden.class,
                () -> tickets.create(lucy, brian.id(), "Can't log in", "x", Priority.HIGH, hardware));
    }

    @Test
    void resolvedTicketsCloseThemselvesAfterThreeWorkingDays() {
        long id = raise(brian, Priority.NORMAL);
        clock.set(at(2026, 12, 14, 12, 0));
        tickets.comment(agent, id, "Fixed.", false, Status.RESOLVED);
        clock.set(at(2026, 12, 17, 11, 59));                           // not quite three working days
        assertEquals(0, tickets.autoClose());
        clock.set(at(2026, 12, 17, 12, 0));
        assertEquals(1, tickets.autoClose());
        Ticket t = get(id);
        assertEquals(Status.CLOSED, t.status());
        assertEquals(Sla.State.MET, tickets.sla().state(t, clock.instant()));
    }

    @Test
    void searchTreatsWildcardsAsText() {
        tickets.create(brian, null, "Disk is 100% full", "x", Priority.LOW, hardware);
        tickets.create(brian, null, "Disk is nearly full", "x", Priority.LOW, hardware);
        Filter percent = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null, "100%", TicketRepo.Sort.DUE);
        assertEquals(1, tickets.list(agent, percent, 1).total());
        Filter all = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null, "%", TicketRepo.Sort.DUE);
        assertEquals(1, tickets.list(agent, all, 1).total());
        Filter injection = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null,
                "x' OR '1'='1", TicketRepo.Sort.DUE);
        assertEquals(0, tickets.list(agent, injection, 1).total());
    }

    @Test
    void searchFindsTicketNumbersAndNames() {
        long id = raise(brian, Priority.NORMAL);
        raise(lucy, Priority.NORMAL);
        Filter byNumber = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null, "HD-" + id, TicketRepo.Sort.DUE);
        assertEquals(List.of(id), tickets.list(agent, byNumber, 1).tickets().stream().map(Ticket::id).toList());
        Filter byName = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null, "LUCY", TicketRepo.Sort.DUE);
        assertEquals(1, tickets.list(agent, byName, 1).total());
    }

    @Test
    void theDashboardCountsWhatNeedsAttention() {
        long overdue = raise(brian, Priority.URGENT);
        long fine = raise(lucy, Priority.LOW);
        tickets.assign(agent, fine, 0, agent.id());
        clock.set(at(2026, 12, 14, 14, 0));
        TicketService.Dashboard d = tickets.dashboard(agent);
        assertEquals(1, d.breached());
        assertEquals(1, d.unassigned());
        assertEquals(1, d.mine());
        assertEquals(overdue, d.attention().getFirst().id());
        assertFalse(d.attention().stream().anyMatch(t -> t.id() == fine));
        assertThrows(Problem.Forbidden.class, () -> tickets.dashboard(brian));
    }
}
