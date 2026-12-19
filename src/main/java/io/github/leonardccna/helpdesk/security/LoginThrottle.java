package io.github.leonardccna.helpdesk.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing. After five wrong passwords for one account in fifteen minutes, that account
 * can't log in for fifteen minutes; after twenty from one address, that address can't. Kept in memory: a
 * restart clears it, which is acceptable for a single-server office tool.
 */
public final class LoginThrottle {
    static final int PER_ACCOUNT = 5;
    static final int PER_ADDRESS = 20;
    static final Duration WINDOW = Duration.ofMinutes(15);
    private static final int MAX_KEYS = 10_000;

    private final Clock clock;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    public LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** How long until this account and address may try again; {@code Duration.ZERO} if they may now. */
    public Duration waitFor(String account, String address) {
        Instant now = clock.instant();
        Duration a = wait("a:" + account, PER_ACCOUNT, now);
        Duration b = wait("ip:" + address, PER_ADDRESS, now);
        return a.compareTo(b) >= 0 ? a : b;
    }

    public void failed(String account, String address) {
        Instant now = clock.instant();
        if (failures.size() > MAX_KEYS) {
            prune(now);
        }
        record("a:" + account, now);
        record("ip:" + address, now);
    }

    /** A correct password clears the account's count, but not the address's. */
    public void succeeded(String account) {
        failures.remove("a:" + account);
    }

    private void record(String key, Instant now) {
        Deque<Instant> q = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            q.addLast(now);
            while (q.size() > PER_ADDRESS) {
                q.removeFirst();
            }
        }
    }

    private Duration wait(String key, int limit, Instant now) {
        Deque<Instant> q = failures.get(key);
        if (q == null) {
            return Duration.ZERO;
        }
        synchronized (q) {
            q.removeIf(t -> !t.isAfter(now.minus(WINDOW)));
            if (q.size() < limit) {
                return Duration.ZERO;
            }
            Instant until = q.peekLast().plus(WINDOW);
            return until.isAfter(now) ? Duration.between(now, until) : Duration.ZERO;
        }
    }

    private void prune(Instant now) {
        for (Iterator<Map.Entry<String, Deque<Instant>>> it = failures.entrySet().iterator(); it.hasNext(); ) {
            Deque<Instant> q = it.next().getValue();
            synchronized (q) {
                if (q.isEmpty() || !q.peekLast().isAfter(now.minus(WINDOW))) {
                    it.remove();
                }
            }
        }
    }
}
