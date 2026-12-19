package io.github.leonardccna.helpdesk.service;

import io.github.leonardccna.helpdesk.TestSupport;
import io.github.leonardccna.helpdesk.TestSupport.TestClock;
import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.repo.UserRepo;
import io.github.leonardccna.helpdesk.security.LoginThrottle;
import io.github.leonardccna.helpdesk.security.Passwords;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UserServiceTest {
    private static Db db;
    private TestClock clock;
    private UserService users;
    private User admin;
    private User brian;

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
        clock = new TestClock(Instant.parse("2026-12-14T06:00:00Z"));
        users = TestSupport.users(db, clock);
        admin = TestSupport.user(db, "admin@example.co.ke", Role.ADMIN);
        brian = TestSupport.user(db, "brian@example.co.ke", Role.REQUESTER);
    }

    @Test
    void logsInWithTheRightPasswordWhateverTheEmailsCase() {
        assertTrue(users.login(" Brian@Example.co.ke ", TestSupport.PASSWORD, "10.0.0.1").ok());
    }

    @Test
    void wrongPasswordUnknownEmailAndInactiveAccountAllGetTheSameMessage() {
        String wrong = users.login("brian@example.co.ke", "nope", "10.0.0.1").error();
        String unknown = users.login("nobody@example.co.ke", "nope", "10.0.0.1").error();
        users.setActive(admin, brian.id(), false);
        String inactive = users.login("brian@example.co.ke", TestSupport.PASSWORD, "10.0.0.1").error();
        assertEquals(wrong, unknown);
        assertEquals(wrong, inactive);
    }

    @Test
    void tooManyWrongPasswordsLockTheAccountEvenForTheRightOne() {
        for (int i = 0; i < 5; i++) {
            assertFalse(users.login("brian@example.co.ke", "guess" + i, "10.0.0.1").ok());
        }
        UserService.Login locked = users.login("brian@example.co.ke", TestSupport.PASSWORD, "10.0.0.2");
        assertFalse(locked.ok());
        assertTrue(locked.error().contains("15 minutes"), locked.error());
        clock.advance(Duration.ofMinutes(15));
        assertTrue(users.login("brian@example.co.ke", TestSupport.PASSWORD, "10.0.0.2").ok());
    }

    @Test
    void oldHashesAreUpgradedAtLogin() {
        UserService stronger = new UserService(db, new Passwords(2_000), new LoginThrottle(clock), clock);
        assertTrue(stronger.login("brian@example.co.ke", TestSupport.PASSWORD, "10.0.0.1").ok());
        assertTrue(db.read(c -> UserRepo.find(c, brian.id())).passwordHash().startsWith("pbkdf2-sha256$2000$"));
    }

    @Test
    void adminsCreateAccountsWithATemporaryPassword() {
        String temp = users.create(admin, "Faith@Example.co.ke", "Faith Njeri", Role.REQUESTER, "Finance");
        UserService.Login l = users.login("faith@example.co.ke", temp, "10.0.0.1");
        assertTrue(l.ok());
        assertTrue(l.user().mustChangePassword());
        assertThrows(Problem.Invalid.class, () -> users.create(admin, "faith@example.co.ke", "Faith", Role.REQUESTER, null));
        assertThrows(Problem.Invalid.class, () -> users.create(admin, "not-an-email", "X", Role.REQUESTER, null));
        assertThrows(Problem.Forbidden.class, () -> users.create(brian, "x@example.co.ke", "X", Role.ADMIN, null));
    }

    @Test
    void changingAPasswordChecksTheOldOneAndTheRules() {
        assertThrows(Problem.Invalid.class, () -> users.changePassword(brian, "wrong", "mangoes in the kitchen", "mangoes in the kitchen"));
        assertThrows(Problem.Invalid.class, () -> users.changePassword(brian, TestSupport.PASSWORD, "mangoes in the kitchen", "mangoes"));
        assertThrows(Problem.Invalid.class, () -> users.changePassword(brian, TestSupport.PASSWORD, "short", "short"));
        users.changePassword(brian, TestSupport.PASSWORD, "mangoes in the kitchen", "mangoes in the kitchen");
        assertTrue(users.login("brian@example.co.ke", "mangoes in the kitchen", "10.0.0.1").ok());
    }

    @Test
    void adminsCantLockThemselvesOutOrRemoveTheLastActiveAdmin() {
        User second = TestSupport.user(db, "grace@example.co.ke", Role.ADMIN);
        assertThrows(Problem.Invalid.class, () -> users.setActive(admin, admin.id(), false));
        assertThrows(Problem.Invalid.class, () -> users.setRole(admin, admin.id(), Role.AGENT));
        // Grace deactivates the first admin while they still have the accounts page open...
        users.setActive(second, admin.id(), false);
        // ...so their stale page can't take away the only active admin left.
        assertThrows(Problem.Invalid.class, () -> users.setActive(admin, second.id(), false));
        assertThrows(Problem.Invalid.class, () -> users.setRole(admin, second.id(), Role.AGENT));
        assertEquals(Role.ADMIN, users.find(second.id()).role());
    }

    @Test
    void theFirstAdminIsCreatedOnlyOnAnEmptyDatabase() {
        users.bootstrapAdmin("someone@example.co.ke", "");
        assertEquals(2L, (long) db.read(UserRepo::count));
        TestSupport.reset(db);
        users.bootstrapAdmin("first@example.co.ke", "");
        User first = db.read(c -> UserRepo.findByEmail(c, "first@example.co.ke"));
        assertEquals(Role.ADMIN, first.role());
        assertTrue(first.mustChangePassword(), "a generated password must be changed");
        TestSupport.reset(db);
        assertThrows(IllegalStateException.class, () -> users.bootstrapAdmin("first@example.co.ke", "weak"));
    }
}
