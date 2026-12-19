package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.web.view.Html;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;

/** The filters every request passes through, in this order: headers, CSRF, login. */
public final class Filters {
    private Filters() {
    }

    public static final String USER = "user";
    static final String SESSION_USER = "uid";

    /** Headers that tell the browser to lock the page down. */
    public static final class SecurityHeaders extends HttpFilter {
        private final boolean https;

        public SecurityHeaders(boolean https) {
            this.https = https;
        }

        @Override
        protected void doFilter(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            // No inline scripts or styles anywhere, so the policy can forbid them outright.
            res.setHeader("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; style-src 'self'; "
                    + "script-src 'self'; font-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'; "
                    + "object-src 'none'");
            res.setHeader("X-Content-Type-Options", "nosniff");
            res.setHeader("X-Frame-Options", "DENY");
            res.setHeader("Referrer-Policy", "same-origin");
            res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
            res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
            if (https) {
                res.setHeader("Strict-Transport-Security", "max-age=31536000");
            }
            if (!req.getRequestURI().startsWith("/static/")) {
                res.setHeader("Cache-Control", "no-store");
            }
            chain.doFilter(req, res);
        }
    }

    /** Refuses any form post that doesn't carry the session's CSRF token. */
    public static final class CsrfCheck extends HttpFilter {
        @Override
        protected void doFilter(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            if (!"GET".equals(req.getMethod()) && !"HEAD".equals(req.getMethod()) && !Csrf.valid(req)) {
                Page.plainError(res, HttpServletResponse.SC_FORBIDDEN, "This form has expired",
                        "For your security, forms only work for a while and only from this site. "
                                + "Go back, reload the page and try again.");
                return;
            }
            chain.doFilter(req, res);
        }
    }

    /**
     * Lets through only people who are logged in, loading their account fresh on every request, so a
     * deactivated account or a changed role takes effect at once. Accounts pages are for admins only.
     */
    public static final class Login extends HttpFilter {
        private final AppContext app;

        public Login(AppContext app) {
            this.app = app;
        }

        static boolean isPublic(String path) {
            return path.equals("/login") || path.equals("/health") || path.startsWith("/static/");
        }

        @Override
        protected void doFilter(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                throws IOException, ServletException {
            String path = req.getRequestURI();
            if (isPublic(path)) {
                chain.doFilter(req, res);
                return;
            }
            HttpSession session = req.getSession(false);
            User user = null;
            if (session != null && session.getAttribute(SESSION_USER) instanceof Long id) {
                user = app.users().find(id);
                if (user == null || !user.active()) {
                    session.invalidate();
                    user = null;
                }
            }
            if (user == null) {
                if ("GET".equals(req.getMethod())) {
                    String next = req.getQueryString() == null ? path : path + "?" + req.getQueryString();
                    res.sendRedirect(Html.url("/login", "next", next.equals("/") ? null : next));
                } else {
                    Page.plainError(res, HttpServletResponse.SC_UNAUTHORIZED, "You've been logged out",
                            "Log in again, then repeat what you were doing.");
                }
                return;
            }
            if (user.mustChangePassword() && !path.equals("/account/password") && !path.equals("/logout")) {
                res.sendRedirect("/account/password");
                return;
            }
            if (path.startsWith("/admin/") && user.role() != Role.ADMIN) {
                Page.plainError(res, HttpServletResponse.SC_FORBIDDEN, "Admins only",
                        "Managing accounts is for admins. Ask one if you need an account changed.");
                return;
            }
            req.setAttribute(USER, user);
            chain.doFilter(req, res);
        }
    }
}
