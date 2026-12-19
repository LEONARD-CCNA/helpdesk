package io.github.leonardccna.helpdesk;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.db.Migrations;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.repo.TicketRepo;
import io.github.leonardccna.helpdesk.repo.TicketRepo.Filter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;

import static io.github.leonardccna.helpdesk.TestSupport.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DemoDataTest {
    private static Db db;

    @BeforeAll
    static void open() {
        db = TestSupport.database();
    }

    @AfterAll
    static void close() {
        db.close();
    }

    @Test
    void migrationsRunOnlyOnce() {
        assertEquals(0, Migrations.run(db));
    }

    @Test
    void theDemoOfficeLoadsAtAnyTimeWithoutDatingAnythingInTheFuture() {
        // Monday before work, Saturday evening, Friday afternoon, and an ordinary Wednesday morning.
        for (Instant now : List.of(at(2026, 12, 14, 7, 30), at(2026, 12, 19, 19, 0), at(2026, 12, 18, 14, 40),
                at(2027, 3, 10, 10, 15))) {
            TestSupport.reset(db);
            DemoData.loadIfEmpty(db, TestSupport.PASSWORDS, TestSupport.sla(), now);
            Filter all = new Filter(EnumSet.allOf(Status.class), null, null, null, false, null, null, TicketRepo.Sort.NEWEST);
            List<Ticket> tickets = db.read(c -> TicketRepo.search(c, all, 100, 0));
            assertEquals(26, tickets.size(), "at " + now);
            for (Ticket t : tickets) {
                assertFalse(t.createdAt().isAfter(now), t.number() + " raised in the future at " + now);
                assertFalse(t.updatedAt().isAfter(now), t.number() + " updated in the future at " + now);
            }
            assertTrue(tickets.stream().anyMatch(t -> t.status() == Status.PENDING));
            assertTrue(tickets.stream().anyMatch(t -> t.status() == Status.NEW && t.assigneeId() == null));
            // Loading again changes nothing.
            DemoData.loadIfEmpty(db, TestSupport.PASSWORDS, TestSupport.sla(), now);
            assertEquals(26L, (long) db.read(c -> TicketRepo.count(c, all)));
        }
    }
}
