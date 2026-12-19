package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.service.Problem;
import io.github.leonardccna.helpdesk.service.UserService;
import io.github.leonardccna.helpdesk.web.view.Layout;
import io.github.leonardccna.helpdesk.web.view.Views;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;

/** Logging in and out, the home redirect, and changing your password. */
public final class AccountServlets {
    private AccountServlets() {
    }

    public static final class LoginPage extends Page {
        public LoginPage(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            HttpSession s = req.getSession(false);
            if (s != null && s.getAttribute(Filters.SESSION_USER) != null) {
                res.sendRedirect("/");
                return;
            }
            render(res, ctx(req, "login"), "Log in", Views.login(ctx(req, "login"), "", null, safeNext(param(req, "next"))));
        }

        @Override
        protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
            String email = param(req, "email");
            String next = safeNext(param(req, "next"));
            UserService.Login result = app.users().login(email, req.getParameter("password"), req.getRemoteAddr());
            if (!result.ok()) {
                Layout.Ctx ctx = ctx(req, "login");
                render(res, ctx, "Log in", Views.login(ctx, email, result.error(), next),
                        HttpServletResponse.SC_UNAUTHORIZED);
                return;
            }
            // A new session id at login, so an id an attacker planted before login is worthless after it.
            req.changeSessionId();
            HttpSession s = req.getSession();
            Csrf.rotate(s);
            s.setAttribute(Filters.SESSION_USER, result.user().id());
            res.sendRedirect(next.isEmpty() ? "/" : next);
        }

        /** Only paths on this site, so the login page can't be used to send people elsewhere. */
        static String safeNext(String next) {
            if (next == null || !next.startsWith("/") || next.startsWith("//") || next.startsWith("/\\")
                    || next.contains("\r") || next.contains("\n") || next.startsWith("/login")) {
                return "";
            }
            return next;
        }
    }

    public static final class Logout extends Page {
        public Logout(AppContext app) {
            super(app);
        }

        @Override
        protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
            HttpSession s = req.getSession(false);
            if (s != null) {
                s.invalidate();
            }
            res.sendRedirect("/login");
        }
    }

    /** {@code /} sends IT to the dashboard and everyone else to their tickets. */
    public static final class Home extends Page {
        public Home(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            res.sendRedirect(user(req).role().isStaff() ? "/dashboard" : "/tickets");
        }
    }

    public static final class Password extends Page {
        public Password(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            Layout.Ctx ctx = ctx(req, "password");
            render(res, ctx, "Password", Views.password(ctx, null, user(req).mustChangePassword()));
        }

        @Override
        protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
            User u = user(req);
            try {
                app.users().changePassword(u, req.getParameter("current"), req.getParameter("password"),
                        req.getParameter("repeat"));
            } catch (Problem.Invalid e) {
                Layout.Ctx ctx = ctx(req, "password");
                render(res, ctx, "Password", Views.password(ctx, e.getMessage(), u.mustChangePassword()),
                        HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            redirect(req, res, "/", "Your password has been changed.", false);
        }
    }
}
