package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.service.Problem;
import io.github.leonardccna.helpdesk.web.view.Layout;
import io.github.leonardccna.helpdesk.web.view.Views;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** {@code /admin/users}: adding accounts, resetting passwords, changing roles, deactivating. Admins only. */
public final class AdminServlet extends Page {
    private static final Pattern ACTION = Pattern.compile("^/(\\d{1,12})/(role|reset|active)$");
    private static final String SECRET = "secret";
    private static final String SECRET_FOR = "secretFor";

    public AdminServlet(AppContext app) {
        super(app);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        if (req.getPathInfo() != null && !req.getPathInfo().equals("/")) {
            throw new Problem.NotFound("There's no page at this address.");
        }
        show(req, res, null, HttpServletResponse.SC_OK);
    }

    private void show(HttpServletRequest req, HttpServletResponse res, String error, int status) throws IOException {
        // A temporary password is shown once, then dropped from the session.
        HttpSession s = req.getSession();
        String secret = (String) s.getAttribute(SECRET);
        String secretFor = (String) s.getAttribute(SECRET_FOR);
        s.removeAttribute(SECRET);
        s.removeAttribute(SECRET_FOR);
        Layout.Ctx ctx = ctx(req, "accounts");
        render(res, ctx, "Accounts", Views.users(ctx, app.users().all(user(req)), secretFor, secret, error), status);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        User admin = user(req);
        String path = req.getPathInfo() == null ? "/" : req.getPathInfo();
        try {
            if (path.equals("/")) {
                String email = param(req, "email");
                String temp = app.users().create(admin, email, param(req, "name"), enumParam(req, "role", Role.class),
                        param(req, "department"));
                showSecretNext(req, email.toLowerCase(java.util.Locale.ROOT), temp);
                redirect(req, res, "/admin/users", "Account added.", false);
                return;
            }
            Matcher m = ACTION.matcher(path);
            if (!m.matches()) {
                throw new Problem.NotFound("There's no page at this address.");
            }
            long id = Long.parseLong(m.group(1));
            switch (m.group(2)) {
                case "role" -> {
                    app.users().setRole(admin, id, enumParam(req, "role", Role.class));
                    redirect(req, res, "/admin/users", "Role changed.", false);
                }
                case "reset" -> {
                    String temp = app.users().resetPassword(admin, id);
                    showSecretNext(req, app.users().find(id).email(), temp);
                    redirect(req, res, "/admin/users", "Password reset.", false);
                }
                case "active" -> {
                    boolean active = "true".equals(param(req, "active"));
                    app.users().setActive(admin, id, active);
                    redirect(req, res, "/admin/users", active ? "Account reactivated." : "Account deactivated. "
                            + "They're logged out and can't log in.", false);
                }
                default -> throw new Problem.NotFound("There's no page at this address.");
            }
        } catch (Problem.Invalid e) {
            show(req, res, e.getMessage(), HttpServletResponse.SC_BAD_REQUEST);
        }
    }

    private static void showSecretNext(HttpServletRequest req, String forWhom, String secret) {
        HttpSession s = req.getSession();
        s.setAttribute(SECRET, secret);
        s.setAttribute(SECRET_FOR, forWhom);
    }
}
