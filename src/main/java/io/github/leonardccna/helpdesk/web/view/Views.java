package io.github.leonardccna.helpdesk.web.view;

import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.security.Passwords;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.web.view.Layout.Ctx;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Login, the dashboard, accounts and error pages. */
public final class Views {
    private Views() {
    }

    public static Html login(Ctx ctx, String email, String error, String next) {
        Html demo = Html.when(ctx.demo(), Html.raw("""
                <div class="demo-note">
                  <p><strong>This is a demo.</strong> Every account's password is <code>helpdesk-demo-2026</code>.</p>
                  <ul>
                    <li><code>wanjiru@example.co.ke</code> is an IT agent</li>
                    <li><code>brian@example.co.ke</code> works in Finance and raises tickets</li>
                    <li><code>admin@example.co.ke</code> manages accounts</li>
                  </ul>
                </div>"""));
        return Html.of("""
                <div class="login">
                  <p class="login-mark">{}<span>HelpDesk</span></p>
                  <h1>Log in</h1>
                  {}
                  <form method="post" action="/login" class="stack">
                    {}
                    <input type="hidden" name="next" value="{}">
                    <label class="field"><span>Work email</span>
                      <input type="email" name="email" value="{}" autocomplete="username" required autofocus></label>
                    <label class="field"><span>Password</span>
                      <input type="password" name="password" autocomplete="current-password" required></label>
                    <button type="submit" class="btn btn-primary">Log in</button>
                  </form>
                  <p class="hint">Forgotten your password? Ask IT to reset it.</p>
                  {}
                </div>""",
                Layout.mark(), error == null ? Html.EMPTY : Html.of("<p class=\"flash flash-error\" role=\"alert\">{}</p>", error),
                Layout.csrf(ctx), next, email, demo);
    }

    public static Html dashboard(Ctx ctx, TicketService.Dashboard d, Sla sla) {
        Instant now = ctx.fmt().now();
        int perDay = sla.hours().minutesPerDay();
        record Figure(String label, long value, String href, String cls) {
        }
        List<Figure> figures = List.of(
                new Figure("New", d.byStatus().getOrDefault(Status.NEW, 0L), "/tickets?status=new", ""),
                new Figure("Open", d.byStatus().getOrDefault(Status.OPEN, 0L), "/tickets?status=open", ""),
                new Figure("Waiting on requester", d.byStatus().getOrDefault(Status.PENDING, 0L),
                        "/tickets?status=pending", ""),
                new Figure("Nobody assigned", d.unassigned(), "/tickets?assignee=none", d.unassigned() > 0 ? "warn" : ""),
                new Figure("Assigned to you", d.mine(), "/tickets?assignee=me", ""),
                new Figure("Overdue", d.breached(), "/tickets", d.breached() > 0 ? "bad" : ""),
                new Figure("Due soon", d.atRisk(), "/tickets", d.atRisk() > 0 ? "warn" : ""));
        List<Html> figs = new ArrayList<>();
        for (Figure f : figures) {
            figs.add(Html.of("<a class=\"fig {}\" href=\"{}\"><span class=\"fig-n\">{}</span><span class=\"fig-l\">{}</span></a>",
                    f.cls(), f.href(), f.value(), f.label()));
        }

        List<Html> rows = new ArrayList<>();
        for (Ticket t : d.attention()) {
            String why;
            Sla.State s = sla.state(t, now);
            if (s == Sla.State.BREACHED) {
                why = "Overdue";
            } else if (sla.responseOverdue(t, now)) {
                why = "No reply yet";
            } else if (s == Sla.State.AT_RISK) {
                why = "Due soon";
            } else {
                why = "Nobody assigned";
            }
            rows.add(Html.of("""
                    <tr>
                      <td class="t-num"><a href="/tickets/{}">{}</a></td>
                      <td class="t-subj"><a href="/tickets/{}">{}</a><span class="t-who">{}, raised by {}</span></td>
                      <td>{}</td>
                      <td class="t-asg">{}</td>
                      <td class="t-sla">{}</td>
                    </tr>""", t.id(), t.number(), t.id(), t.subject(), why, t.requesterName(),
                    TicketViews.priority(t.priority()),
                    t.assigneeName() == null ? Html.raw("<span class=\"muted\">Nobody yet</span>") : t.assigneeName(),
                    TicketViews.runway(t, sla, now)));
        }
        Html attention = rows.isEmpty()
                ? Html.raw("<div class=\"empty\"><p>Nothing needs attention right now. Every open ticket is "
                + "assigned and on track.</p></div>")
                : Html.of("""
                        <div class="table-wrap"><table class="tickets">
                          <thead><tr><th scope="col">Ticket</th><th scope="col">Subject</th><th scope="col">Priority</th>
                          <th scope="col">Assigned to</th><th scope="col">Time to resolve</th></tr></thead>
                          <tbody>{}</tbody></table></div>""", Html.join(rows));

        long max = d.byCategory().values().stream().mapToLong(Long::longValue).max().orElse(1);
        List<Html> cats = new ArrayList<>();
        for (Map.Entry<String, Long> e : d.byCategory().entrySet()) {
            int step = (int) Math.round(20.0 * e.getValue() / max);
            cats.add(Html.of("<li><span class=\"cat-name\">{}</span><span class=\"cbar\" aria-hidden=\"true\">"
                    + "<span class=\"w{}\"></span></span><span class=\"cat-n\">{}</span></li>", e.getKey(), step, e.getValue()));
        }
        String median = d.medianResolution() == null ? "None resolved yet"
                : Fmt.workTime(d.medianResolution().toMinutes(), perDay);
        String rate = Double.isNaN(d.metRate()) ? "None resolved yet" : Math.round(d.metRate() * 100) + "%";
        long raised = d.byCategory().values().stream().mapToLong(Long::longValue).sum();

        return Html.of("""
                <div class="head"><h1>Dashboard</h1><p class="head-meta">Working hours: {}</p></div>
                <nav class="figs" aria-label="Ticket counts">{}</nav>
                <div class="dash">
                  <section class="dash-main">
                    <h2>Needs attention</h2>
                    {}
                  </section>
                  <aside class="dash-side box">
                    <h2>Last 30 days</h2>
                    <dl class="facts">
                      <dt>Tickets raised</dt><dd>{}</dd>
                      <dt>Typical time to resolve</dt><dd>{}</dd>
                      <dt>Resolved on time</dt><dd>{}</dd>
                    </dl>
                    <h3>By category</h3>
                    <ul class="cats">{}</ul>
                  </aside>
                </div>""",
                sla.hours().describe(), Html.join(figs), attention, raised, median, rate,
                cats.isEmpty() ? Html.raw("<li class=\"muted\">No tickets yet</li>") : Html.join(cats));
    }

    public static Html password(Ctx ctx, String error, boolean forced) {
        return Html.of("""
                <div class="narrow">
                  <div class="head"><h1>{}</h1></div>
                  {}
                  {}
                  <form method="post" action="/account/password" class="stack">
                    {}
                    <label class="field"><span>{}</span>
                      <input type="password" name="current" autocomplete="current-password" required></label>
                    <label class="field"><span>New password</span>
                      <input type="password" name="password" autocomplete="new-password" minlength="{}" required>
                      <small>At least {} characters. A short sentence works well.</small></label>
                    <label class="field"><span>New password again</span>
                      <input type="password" name="repeat" autocomplete="new-password" minlength="{}" required></label>
                    <button type="submit" class="btn btn-primary">Change password</button>
                  </form>
                </div>""",
                forced ? "Choose your password" : "Change password",
                Html.when(forced, Html.raw("<p>You're using a temporary password. Choose your own to continue.</p>")),
                error == null ? Html.EMPTY : Html.of("<p class=\"flash flash-error\" role=\"alert\">{}</p>", error),
                Layout.csrf(ctx), forced ? "Temporary password" : "Current password",
                Passwords.MIN_LENGTH, Passwords.MIN_LENGTH, Passwords.MIN_LENGTH);
    }

    /** The accounts page. {@code secret} is a temporary password to show once, with who it's for. */
    public static Html users(Ctx ctx, List<User> users, String secretFor, String secret, String error) {
        List<Html> rows = new ArrayList<>();
        for (User u : users) {
            boolean self = u.id() == ctx.user().id();
            List<Html> roles = new ArrayList<>();
            for (Role r : Role.values()) {
                roles.add(r == u.role()
                        ? Html.of("<option value=\"{}\" selected>{}</option>", r.name().toLowerCase(Locale.ROOT), r.label())
                        : Html.of("<option value=\"{}\">{}</option>", r.name().toLowerCase(Locale.ROOT), r.label()));
            }
            Html actions = self ? Html.raw("<span class=\"muted\">This is you</span>") : Html.of("""
                    <form method="post" action="/admin/users/{}/role" class="inline">{}
                      <label class="sr" for="role{}">Role for {}</label>
                      <select id="role{}" name="role">{}</select><button type="submit" class="btn btn-small">Save</button></form>
                    <form method="post" action="/admin/users/{}/reset" class="inline">{}
                      <button type="submit" class="btn btn-small btn-quiet">Reset password</button></form>
                    <form method="post" action="/admin/users/{}/active" class="inline">{}
                      <input type="hidden" name="active" value="{}">
                      <button type="submit" class="btn btn-small btn-quiet">{}</button></form>""",
                    u.id(), Layout.csrf(ctx), u.id(), u.name(), u.id(), Html.join(roles),
                    u.id(), Layout.csrf(ctx),
                    u.id(), Layout.csrf(ctx), u.active() ? "false" : "true", u.active() ? "Deactivate" : "Reactivate");
            rows.add(Html.of("""
                    <tr class="{}">
                      <td><strong>{}</strong><span class="t-who">{}</span></td>
                      <td>{}</td>
                      <td>{}</td>
                      <td>{}</td>
                      <td class="acts">{}</td>
                    </tr>""", u.active() ? "" : "inactive", u.name(), u.email(), u.department() == null ? "" : u.department(),
                    u.role().label(), u.active() ? (u.mustChangePassword() ? "Hasn't chosen a password" : "Active")
                            : "Deactivated", actions));
        }
        Html secretBox = secret == null ? Html.EMPTY : Html.of("""
                <div class="secret" role="status">
                  <p>Temporary password for <strong>{}</strong>:</p>
                  <p class="secret-value"><code>{}</code></p>
                  <p>Give it to them in person or by phone, not by email. They'll have to choose their own
                  password when they log in. This page won't show it again.</p>
                </div>""", secretFor, secret);
        List<Html> roleOptions = new ArrayList<>();
        for (Role r : Role.values()) {
            roleOptions.add(Html.of("<option value=\"{}\"{}>{}</option>", r.name().toLowerCase(Locale.ROOT),
                    Html.raw(r == Role.REQUESTER ? " selected" : ""), r.label()));
        }
        return Html.of("""
                <div class="head"><h1>Accounts</h1><p class="head-meta">{} accounts</p></div>
                {}
                {}
                <div class="table-wrap"><table class="users">
                  <thead><tr><th scope="col">Name</th><th scope="col">Department</th><th scope="col">Role</th>
                  <th scope="col">Status</th><th scope="col">Actions</th></tr></thead>
                  <tbody>{}</tbody>
                </table></div>
                <section class="box add-user">
                  <h2>Add an account</h2>
                  <form method="post" action="/admin/users" class="grid-form">
                    {}
                    <label class="field"><span>Name</span><input name="name" maxlength="120" required></label>
                    <label class="field"><span>Work email</span><input type="email" name="email" maxlength="190" required></label>
                    <label class="field"><span>Department</span><input name="department" maxlength="80"></label>
                    <label class="field"><span>Role</span><select name="role">{}</select></label>
                    <button type="submit" class="btn btn-primary">Add account</button>
                  </form>
                  <p class="hint">Staff raise tickets and see their own. IT agents see and work every ticket. Admins also manage accounts.</p>
                </section>""",
                users.size(), error == null ? Html.EMPTY : Html.of("<p class=\"flash flash-error\" role=\"alert\">{}</p>", error),
                secretBox, Html.join(rows), Layout.csrf(ctx), Html.join(roleOptions));
    }

    public static Html error(String heading, String message) {
        return Html.of("""
                <div class="narrow errorpage">
                  <h1>{}</h1>
                  <p>{}</p>
                  <p><a href="/">Back to HelpDesk</a></p>
                </div>""", heading, message);
    }
}
