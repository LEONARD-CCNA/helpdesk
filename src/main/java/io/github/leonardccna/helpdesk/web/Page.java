package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.service.Problem;
import io.github.leonardccna.helpdesk.web.view.Fmt;
import io.github.leonardccna.helpdesk.web.view.Html;
import io.github.leonardccna.helpdesk.web.view.Layout;
import io.github.leonardccna.helpdesk.web.view.Views;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.logging.Level;
import java.util.logging.Logger;

/** What every page servlet shares: the current user, rendering, redirects with a message, and error pages. */
public abstract class Page extends HttpServlet {
    private static final Logger LOG = Logger.getLogger(Page.class.getName());
    private static final String FLASH = "flash";
    private static final String FLASH_ERROR = "flashError";

    protected final transient AppContext app;

    protected Page(AppContext app) {
        this.app = app;
    }

    /** Turns the problems services report into pages, and anything unexpected into a plain 500 page. */
    @Override
    protected void service(HttpServletRequest req, HttpServletResponse res) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        try {
            super.service(req, res);
        } catch (Problem.NotFound e) {
            error(req, res, HttpServletResponse.SC_NOT_FOUND, "Not found", e.getMessage());
        } catch (Problem.Forbidden e) {
            error(req, res, HttpServletResponse.SC_FORBIDDEN, "You can't do that", e.getMessage());
        } catch (Problem e) {
            // Invalid input or a conflict that a page didn't handle itself: go back with the message.
            back(req, res, e.getMessage());
        } catch (Db.DataException e) {
            LOG.log(Level.SEVERE, "Database error on " + req.getMethod() + " " + req.getRequestURI(), e);
            error(req, res, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "Something went wrong",
                    "HelpDesk couldn't reach its database. Try again in a minute; if it keeps happening, tell IT.");
        }
    }

    protected User user(HttpServletRequest req) {
        return (User) req.getAttribute(Filters.USER);
    }

    protected Layout.Ctx ctx(HttpServletRequest req, String section) {
        HttpSession s = req.getSession(true);
        String flash = (String) s.getAttribute(FLASH);
        boolean isError = Boolean.TRUE.equals(s.getAttribute(FLASH_ERROR));
        s.removeAttribute(FLASH);
        s.removeAttribute(FLASH_ERROR);
        return new Layout.Ctx(user(req), Csrf.token(req), flash, isError, section,
                new Fmt(app.config().hours().zone(), app.tickets().now()), app.assetVersion(), app.config().demo());
    }

    protected void render(HttpServletResponse res, Layout.Ctx ctx, String title, Html body) throws IOException {
        render(res, ctx, title, body, HttpServletResponse.SC_OK);
    }

    protected void render(HttpServletResponse res, Layout.Ctx ctx, String title, Html body, int status)
            throws IOException {
        res.setStatus(status);
        res.setContentType("text/html; charset=UTF-8");
        try (PrintWriter w = res.getWriter()) {
            w.write(Layout.page(ctx, title, body).toString());
        }
    }

    /** Redirects after a POST, with a message shown once on the next page. */
    protected void redirect(HttpServletRequest req, HttpServletResponse res, String path, String message,
                            boolean isError) throws IOException {
        if (message != null) {
            HttpSession s = req.getSession(true);
            s.setAttribute(FLASH, message);
            s.setAttribute(FLASH_ERROR, isError);
        }
        res.sendRedirect(path);
    }

    /** Sends the user back to the page they came from (on this site) with an error message. */
    private void back(HttpServletRequest req, HttpServletResponse res, String message) throws IOException {
        String path = req.getRequestURI();
        int cut = path.lastIndexOf('/');
        String target = req.getMethod().equals("POST") && path.startsWith("/tickets/") && cut > "/tickets".length()
                ? path.substring(0, cut) : path;
        redirect(req, res, target, message, true);
    }

    protected void error(HttpServletRequest req, HttpServletResponse res, int status, String heading, String message)
            throws IOException {
        if (user(req) == null) {
            plainError(res, status, heading, message);
            return;
        }
        render(res, ctx(req, ""), heading, Views.error(heading, message), status);
    }

    /** An error page without the header, for requests that aren't logged in. */
    static void plainError(HttpServletResponse res, int status, String heading, String message) throws IOException {
        res.setStatus(status);
        res.setContentType("text/html; charset=UTF-8");
        Layout.Ctx ctx = new Layout.Ctx(null, "", null, false, "", null, StaticFiles.version(), false);
        try (PrintWriter w = res.getWriter()) {
            w.write(Layout.page(ctx, heading, Views.error(heading, message)).toString());
        }
    }

    // ---- reading parameters ----

    protected static String param(HttpServletRequest req, String name) {
        String v = req.getParameter(name);
        return v == null ? "" : v.strip();
    }

    protected static Long longParam(HttpServletRequest req, String name) {
        String v = param(req, name);
        if (v.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(v);
        } catch (NumberFormatException e) {
            throw new Problem.Invalid("That doesn't look like a valid choice.");
        }
    }

    protected static int intParam(HttpServletRequest req, String name, int fallback) {
        String v = param(req, name);
        try {
            return v.isEmpty() ? fallback : Integer.parseInt(v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Parses an enum from a lower-case form value; null when empty, Invalid when unknown. */
    protected static <E extends Enum<E>> E enumParam(HttpServletRequest req, String name, Class<E> type) {
        String v = param(req, name);
        if (v.isEmpty()) {
            return null;
        }
        try {
            return Enum.valueOf(type, v.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new Problem.Invalid("That doesn't look like a valid choice.");
        }
    }
}
