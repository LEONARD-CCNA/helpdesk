package io.github.leonardccna.helpdesk.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Cross-site request forgery protection. Each session gets a random token; every form includes it, and every
 * POST without the right one is refused. Another site can make a browser send a form here, but it can't read
 * the token, so it can't make one that's accepted.
 */
public final class Csrf {
    static final String ATTRIBUTE = "csrf";
    public static final String FIELD = "_csrf";
    private static final SecureRandom RANDOM = new SecureRandom();

    private Csrf() {
    }

    /** The session's token, creating the session and token if needed. */
    public static String token(HttpServletRequest req) {
        HttpSession session = req.getSession(true);
        Object t = session.getAttribute(ATTRIBUTE);
        if (t instanceof String s) {
            return s;
        }
        return rotate(session);
    }

    /** A new token, used at login so a token seen before login is useless after it. */
    public static String rotate(HttpSession session) {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        session.setAttribute(ATTRIBUTE, token);
        return token;
    }

    public static boolean valid(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session == null || !(session.getAttribute(ATTRIBUTE) instanceof String expected)) {
            return false;
        }
        String given = req.getParameter(FIELD);
        return given != null && MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII), given.getBytes(StandardCharsets.US_ASCII));
    }
}
