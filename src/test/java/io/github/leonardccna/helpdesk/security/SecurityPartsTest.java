package io.github.leonardccna.helpdesk.security;

import io.github.leonardccna.helpdesk.TestSupport.TestClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityPartsTest {
    private final Passwords passwords = new Passwords(1_000);

    @Test
    void hashesCheckAndAreSalted() {
        String a = passwords.hash("mangoes in the kitchen");
        String b = passwords.hash("mangoes in the kitchen");
        assertNotEquals(a, b);
        assertTrue(a.startsWith("pbkdf2-sha256$1000$"));
        assertTrue(passwords.matches("mangoes in the kitchen", a));
        assertFalse(passwords.matches("mangoes in the kitchen!", a));
        assertFalse(passwords.matches("anything", "not a hash"));
        assertFalse(passwords.matches("anything", null));
    }

    @Test
    void weakerHashesAreUpgraded() {
        String old = passwords.hash("mangoes in the kitchen");
        assertTrue(new Passwords(2_000).needsRehash(old));
        assertFalse(passwords.needsRehash(old));
        assertTrue(new Passwords(2_000).matches("mangoes in the kitchen", old), "old hashes still check");
    }

    @Test
    void passwordRules() {
        assertNotNull(Passwords.problem("short", null));
        assertNotNull(Passwords.problem("password1234", null));
        assertNotNull(Passwords.problem("brian.mwangi-2026!", "brian.mwangi@example.co.ke"));
        assertNotNull(Passwords.problem("aaaaaaaaaaaaaaaa", null));
        assertNull(Passwords.problem("mangoes in the kitchen at four", "brian@example.co.ke"));
    }

    @Test
    void temporaryPasswordsAreLongAndReadable() {
        String t = passwords.temporary();
        assertEquals(19, t.length());
        assertTrue(t.matches("[a-zA-Z2-9]{4}(-[a-zA-Z2-9]{4}){3}"), t);
        assertFalse(t.matches(".*[01lIoO].*"), "no characters that are easy to confuse: " + t);
    }

    @Test
    void fiveWrongPasswordsLockTheAccountForFifteenMinutes() {
        TestClock clock = new TestClock(Instant.parse("2026-12-14T06:00:00Z"));
        LoginThrottle t = new LoginThrottle(clock);
        for (int i = 0; i < 4; i++) {
            t.failed("brian@x", "10.0.0.1");
        }
        assertEquals(Duration.ZERO, t.waitFor("brian@x", "10.0.0.1"));
        t.failed("brian@x", "10.0.0.1");
        assertEquals(Duration.ofMinutes(15), t.waitFor("brian@x", "10.0.0.9"), "locked from any address");
        assertEquals(Duration.ZERO, t.waitFor("lucy@x", "10.0.0.9"), "other accounts aren't affected");
        clock.advance(Duration.ofMinutes(15));
        assertEquals(Duration.ZERO, t.waitFor("brian@x", "10.0.0.1"));
    }

    @Test
    void oneAddressTryingManyAccountsIsLockedToo() {
        LoginThrottle t = new LoginThrottle(new TestClock(Instant.parse("2026-12-14T06:00:00Z")));
        for (int i = 0; i < LoginThrottle.PER_ADDRESS; i++) {
            t.failed("user" + i + "@x", "10.0.0.66");
        }
        assertFalse(t.waitFor("someone-new@x", "10.0.0.66").isZero());
        assertTrue(t.waitFor("someone-new@x", "10.0.0.67").isZero());
    }

    @Test
    void aCorrectPasswordClearsTheAccountsCount() {
        LoginThrottle t = new LoginThrottle(new TestClock(Instant.parse("2026-12-14T06:00:00Z")));
        for (int i = 0; i < 4; i++) {
            t.failed("brian@x", "10.0.0.1");
        }
        t.succeeded("brian@x");
        t.failed("brian@x", "10.0.0.1");
        assertTrue(t.waitFor("brian@x", "10.0.0.1").isZero());
    }
}
