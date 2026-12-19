package io.github.leonardccna.helpdesk.service;

/** Something the user asked for that can't be done, with a message that says why in plain words. */
public sealed class Problem extends RuntimeException {
    private Problem(String message) {
        super(message);
    }

    /**
     * The thing doesn't exist, or this user isn't allowed to know it does. Both look the same from outside,
     * so nobody can find other people's tickets by trying numbers.
     */
    public static final class NotFound extends Problem {
        public NotFound(String message) {
            super(message);
        }
    }

    /** The user can see the thing but isn't allowed to do this to it. */
    public static final class Forbidden extends Problem {
        public Forbidden(String message) {
            super(message);
        }
    }

    /** The input isn't acceptable; the message says what to change. */
    public static final class Invalid extends Problem {
        public Invalid(String message) {
            super(message);
        }
    }

    /** Someone else changed the ticket since this user loaded it. */
    public static final class Conflict extends Problem {
        public Conflict(String message) {
            super(message);
        }
    }
}
