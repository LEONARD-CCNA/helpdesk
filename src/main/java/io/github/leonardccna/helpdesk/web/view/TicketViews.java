package io.github.leonardccna.helpdesk.web.view;

import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.Category;
import io.github.leonardccna.helpdesk.domain.Records.Comment;
import io.github.leonardccna.helpdesk.domain.Records.Event;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.web.view.Layout.Ctx;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** The ticket list, a ticket's page and the new-ticket form. */
public final class TicketViews {
    private TicketViews() {
    }

    /** The values of the list's filter form, as they came in, so the form shows what was asked for. */
    public record ListForm(String status, String priority, String category, String assignee, String q, String sort) {
    }

    // ---- small pieces ----

    public static Html status(Status s) {
        return Html.of("<span class=\"st st-{}\">{}</span>", s.name().toLowerCase(Locale.ROOT), s.label());
    }

    public static Html priority(Priority p) {
        return Html.of("<span class=\"pri pri-{}\">{}</span>", p.name().toLowerCase(Locale.ROOT), p.label());
    }

    /**
     * The SLA bar: how much of the ticket's working time to resolution is used up, and what's left.
     * The bar is decoration; the words next to it say the same thing for screen readers.
     */
    public static Html runway(Ticket t, Sla sla, Instant now) {
        Sla.State state = sla.state(t, now);
        int perDay = sla.hours().minutesPerDay();
        long target = t.priority().resolutionMinutes();
        String text;
        double used;
        switch (state) {
            case MET -> {
                text = "Resolved on time";
                used = 1;
            }
            case MISSED -> {
                text = "Resolved late";
                used = 1;
            }
            case PAUSED -> {
                long left = t.pausedSince() == null ? 0 : sla.hours().minutesBetween(t.pausedSince(), t.resolutionDue());
                text = "Clock stopped, " + Fmt.workTime(left, perDay) + " left";
                used = 1 - (double) left / target;
            }
            case BREACHED -> {
                text = "Overdue by " + Fmt.workTime(-sla.minutesLeft(t, now), perDay);
                used = 1;
            }
            default -> {
                long left = sla.minutesLeft(t, now);
                text = Fmt.workTime(left, perDay) + " left";
                used = 1 - (double) left / target;
            }
        }
        int step = (int) Math.round(Math.max(0, Math.min(1, used)) * 20);
        return Html.of("<span class=\"sla sla-{}\"><span class=\"runway\" aria-hidden=\"true\"><span class=\"w{}\">"
                        + "</span></span><span class=\"sla-text\">{}</span></span>",
                state.name().toLowerCase(Locale.ROOT).replace('_', '-'), step, text);
    }

    private static Html select(String name, String label, List<String[]> options, String selected, String cls) {
        List<Html> opts = new ArrayList<>();
        for (String[] o : options) {
            opts.add(Objects.equals(o[0], selected)
                    ? Html.of("<option value=\"{}\" selected>{}</option>", o[0], o[1])
                    : Html.of("<option value=\"{}\">{}</option>", o[0], o[1]));
        }
        return Html.of("<label class=\"{}\"><span>{}</span><select name=\"{}\">{}</select></label>",
                cls, label, name, Html.join(opts));
    }

    // ---- the list ----

    public static Html list(Ctx ctx, TicketService.Page page, ListForm form, List<Category> categories,
                            List<User> staff, Sla sla, String exportUrl) {
        boolean isStaff = ctx.user().role().isStaff();
        Instant now = ctx.fmt().now();

        List<String[]> statuses = List.of(new String[]{"", "Still to do"}, new String[]{"new", "New"},
                new String[]{"open", "Open"}, new String[]{"pending", "Waiting on requester"},
                new String[]{"resolved", "Resolved"}, new String[]{"closed", "Closed"}, new String[]{"all", "All"});
        List<String[]> priorities = new ArrayList<>();
        priorities.add(new String[]{"", "Any priority"});
        for (Priority p : List.of(Priority.URGENT, Priority.HIGH, Priority.NORMAL, Priority.LOW)) {
            priorities.add(new String[]{p.name().toLowerCase(Locale.ROOT), p.label()});
        }
        List<String[]> cats = new ArrayList<>();
        cats.add(new String[]{"", "Any category"});
        categories.forEach(c -> cats.add(new String[]{String.valueOf(c.id()), c.name()}));
        List<String[]> people = new ArrayList<>();
        people.add(new String[]{"", "Anyone"});
        people.add(new String[]{"me", "Me"});
        people.add(new String[]{"none", "Nobody yet"});
        staff.stream().filter(u -> u.id() != ctx.user().id())
                .forEach(u -> people.add(new String[]{String.valueOf(u.id()), u.name()}));
        List<String[]> sorts = List.of(new String[]{"", "Due first"}, new String[]{"newest", "Newest first"},
                new String[]{"updated", "Recently updated"});

        Html filters = Html.of("""
                <form class="filters" method="get" action="/tickets" role="search">
                  <label class="f-q"><span>Search</span><input type="search" name="q" value="{}" placeholder="Subject, description, name or HD-number"></label>
                  {}{}{}{}{}
                  <button type="submit" class="btn">Show</button>
                </form>""",
                form.q(),
                select("status", "Status", statuses, form.status(), "f"),
                select("priority", "Priority", priorities, form.priority(), "f"),
                Html.when(isStaff, select("category", "Category", cats, form.category(), "f")),
                Html.when(isStaff, select("assignee", "Assigned to", people, form.assignee(), "f")),
                select("sort", "Order", sorts, form.sort(), "f"));

        List<Html> rows = new ArrayList<>();
        for (Ticket t : page.tickets()) {
            Sla.State s = sla.state(t, now);
            rows.add(Html.of("""
                    <tr class="row-{}">
                      <td class="t-num"><a href="/tickets/{}">{}</a></td>
                      <td class="t-subj"><a href="/tickets/{}">{}</a><span class="t-who">{}</span></td>
                      <td>{}</td>
                      <td>{}</td>
                      {}
                      <td class="t-sla">{}</td>
                      <td class="t-upd"><time datetime="{}" title="{}">{}</time></td>
                    </tr>""",
                    s.name().toLowerCase(Locale.ROOT).replace('_', '-'), t.id(), t.number(), t.id(), t.subject(),
                    isStaff ? t.requesterName() + (t.requesterDepartment() == null ? "" : ", " + t.requesterDepartment())
                            : t.categoryName(),
                    priority(t.priority()), status(t.status()),
                    isStaff ? Html.of("<td class=\"t-asg\">{}</td>",
                            t.assigneeName() == null ? Html.raw("<span class=\"muted\">Nobody yet</span>") : t.assigneeName())
                            : Html.EMPTY,
                    runway(t, sla, now), ctx.fmt().iso(t.updatedAt()), ctx.fmt().when(t.updatedAt()),
                    ctx.fmt().ago(t.updatedAt())));
        }

        Html table = page.tickets().isEmpty()
                ? Html.of("<div class=\"empty\"><p>No tickets match.</p>{}</div>",
                        isStaff ? Html.raw("<p><a href=\"/tickets?status=all\">Show every ticket</a></p>")
                                : Html.raw("<p>Something not working? <a href=\"/tickets/new\">Raise a ticket</a> "
                                + "and IT will pick it up.</p>"))
                : Html.of("""
                        <div class="table-wrap"><table class="tickets">
                          <thead><tr><th scope="col">Ticket</th><th scope="col">Subject</th><th scope="col">Priority</th>
                          <th scope="col">Status</th>{}<th scope="col">Time to resolve</th><th scope="col">Updated</th></tr></thead>
                          <tbody>{}</tbody>
                        </table></div>""",
                        Html.when(isStaff, Html.raw("<th scope=\"col\">Assigned to</th>")), Html.join(rows));

        return Html.of("""
                <div class="head">
                  <h1>{}</h1>
                  <p class="head-meta">{}{}</p>
                </div>
                {}
                {}
                {}""",
                isStaff ? "Tickets" : "My tickets",
                page.total() == 1 ? "1 ticket" : page.total() + " tickets",
                Html.when(isStaff && page.total() > 0, Html.of(" <a class=\"export\" href=\"{}\">Download as CSV</a>", exportUrl)),
                filters, table, pager(page, form));
    }

    private static Html pager(TicketService.Page page, ListForm f) {
        if (page.pages() <= 1) {
            return Html.EMPTY;
        }
        Html prev = page.page() > 1
                ? Html.of("<a rel=\"prev\" href=\"{}\">Previous</a>", pageUrl(f, page.page() - 1)) : Html.EMPTY;
        Html next = page.page() < page.pages()
                ? Html.of("<a rel=\"next\" href=\"{}\">Next</a>", pageUrl(f, page.page() + 1)) : Html.EMPTY;
        return Html.of("<nav class=\"pager\" aria-label=\"Pages\">{}<span>Page {} of {}</span>{}</nav>",
                prev, page.page(), page.pages(), next);
    }

    private static String pageUrl(ListForm f, int page) {
        return Html.url("/tickets", "q", f.q(), "status", f.status(), "priority", f.priority(),
                "category", f.category(), "assignee", f.assignee(), "sort", f.sort(), "page", page);
    }

    // ---- one ticket ----

    public static Html ticket(Ctx ctx, TicketService.View v, Sla sla) {
        Ticket t = v.ticket();
        Instant now = ctx.fmt().now();
        Fmt f = ctx.fmt();
        boolean staff = ctx.user().role().isStaff();

        Html summary = Html.of("""
                <div class="head ticket-head">
                  <p class="crumbs"><a href="/tickets">{}</a></p>
                  <h1><span class="num">{}</span> {}</h1>
                  <p class="head-meta">{} {} <span>Raised by {}{}, {}</span></p>
                </div>""",
                staff ? "Tickets" : "My tickets", t.number(), t.subject(), status(t.status()), priority(t.priority()),
                t.requesterName(), t.requesterDepartment() == null ? "" : " (" + t.requesterDepartment() + ")",
                f.whenInSentence(t.createdAt()));

        List<Html> timeline = new ArrayList<>();
        timeline.add(Html.of("""
                <article class="msg msg-first">
                  <header><strong>{}</strong> <time datetime="{}">{}</time></header>
                  <div class="body">{}</div>
                </article>""", t.requesterName(), f.iso(t.createdAt()), f.when(t.createdAt()),
                Html.multiline(t.description())));

        record Item(Instant at, long order, Html html) {
        }
        List<Item> items = new ArrayList<>();
        for (Comment c : v.comments()) {
            boolean fromIt = c.authorRole().isStaff();
            items.add(new Item(c.createdAt(), c.id() * 2, Html.of("""
                    <article class="msg {}" id="c{}">
                      <header><strong>{}</strong>{} <time datetime="{}">{}</time></header>
                      <div class="body">{}</div>
                    </article>""",
                    c.internal() ? "msg-note" : fromIt ? "msg-it" : "msg-req", c.id(), c.authorName(),
                    c.internal() ? Html.raw(" <span class=\"tag\">Internal note, only IT sees this</span>")
                            : fromIt ? Html.raw(" <span class=\"tag tag-it\">IT</span>") : Html.EMPTY,
                    f.iso(c.createdAt()), f.when(c.createdAt()), Html.multiline(c.body()))));
        }
        for (Event e : v.events()) {
            Html line = event(e);
            if (line != null) {
                items.add(new Item(e.createdAt(), e.id() * 2 + 1, Html.of(
                        "<p class=\"ev\">{} <time datetime=\"{}\">{}</time></p>", line, f.iso(e.createdAt()),
                        f.when(e.createdAt()))));
            }
        }
        items.sort(Comparator.comparing(Item::at).thenComparing(Item::order));
        items.forEach(i -> timeline.add(i.html()));

        Html reply = v.canReply() ? replyForm(ctx, v) : Html.of("""
                <p class="closed-note">This ticket is closed. If the problem is back,
                <a href="/tickets/new">raise a new ticket</a> and mention {}.</p>""", t.number());

        return Html.of("""
                {}
                <div class="ticket">
                  <div class="ticket-main">
                    <section class="timeline" aria-label="Conversation">{}</section>
                    {}
                  </div>
                  <aside class="ticket-side">{}</aside>
                </div>""",
                summary, Html.join(timeline), reply, side(ctx, v, sla, now));
    }

    private static Html event(Event e) {
        String who = e.actorName() == null ? "HelpDesk" : e.actorName();
        return switch (e.kind()) {
            case "created" -> null;
            case "raised-for" -> Html.of("<strong>{}</strong> raised this for {}", who, e.newValue());
            case "status" -> Html.of("<strong>{}</strong> changed the status to {}", who, e.newValue());
            case "assigned" -> e.newValue() == null
                    ? Html.of("<strong>{}</strong> unassigned the ticket", who)
                    : e.newValue().equals(who)
                    ? Html.of("<strong>{}</strong> took the ticket", who)
                    : Html.of("<strong>{}</strong> assigned it to {}", who, e.newValue());
            case "priority" -> Html.of("<strong>{}</strong> changed the priority from {} to {}", who, e.oldValue(),
                    e.newValue());
            case "category" -> Html.of("<strong>{}</strong> moved it from {} to {}", who, e.oldValue(), e.newValue());
            default -> Html.of("<strong>{}</strong> {}", who, e.kind());
        };
    }

    private static Html replyForm(Ctx ctx, TicketService.View v) {
        Ticket t = v.ticket();
        boolean staff = ctx.user().role().isStaff();
        Html staffBits = Html.EMPTY;
        if (staff) {
            List<String[]> then = new ArrayList<>();
            then.add(new String[]{"", "Keep the status as it is"});
            for (Status s : List.of(Status.PENDING, Status.RESOLVED)) {
                if (t.status().canMoveTo(s)) {
                    then.add(new String[]{s.name().toLowerCase(Locale.ROOT),
                            s == Status.PENDING ? "Mark as waiting on requester" : "Mark as resolved"});
                }
            }
            staffBits = Html.of("""
                    <fieldset class="kind">
                      <legend>Send as</legend>
                      <label><input type="radio" name="internal" value="false" checked> Reply to {}</label>
                      <label><input type="radio" name="internal" value="true"> Internal note</label>
                    </fieldset>
                    {}""", t.requesterName(), select("then", "Then", then, "", "then"));
        }
        String hint = staff ? "" : t.status() == Status.RESOLVED
                ? "Replying reopens the ticket."
                : t.status() == Status.PENDING ? "IT is waiting for your answer; replying sends it back to them." : "";
        return Html.of("""
                <form class="reply" method="post" action="/tickets/{}/comment">
                  {}
                  <label class="reply-label" for="body">{}</label>
                  <textarea id="body" name="body" rows="6" maxlength="10000" required></textarea>
                  {}
                  <div class="reply-foot">
                    {}
                    <button type="submit" class="btn btn-primary">Send</button>
                  </div>
                </form>""",
                t.id(), Layout.csrf(ctx), staff ? "Reply or note" : "Add a reply", staffBits,
                hint.isEmpty() ? Html.EMPTY : Html.of("<p class=\"hint\">{}</p>", hint));
    }

    private static Html side(Ctx ctx, TicketService.View v, Sla sla, Instant now) {
        Ticket t = v.ticket();
        Fmt f = ctx.fmt();
        boolean staff = ctx.user().role().isStaff();
        int perDay = sla.hours().minutesPerDay();

        Html response = t.firstResponseAt() != null
                ? Html.of("<dt>First reply</dt><dd>{}</dd>", f.when(t.firstResponseAt()))
                : Html.of("<dt>First reply due</dt><dd class=\"{}\">{}</dd>",
                v.responseOverdue() ? "late" : "", f.when(t.responseDue()));
        Html slaBox = Html.of("""
                <section class="box sla-box">
                  <h2>Time to resolve</h2>
                  {}
                  <dl class="facts">
                    <dt>Target</dt><dd>{} of working time ({})</dd>
                    <dt>Due</dt><dd>{}</dd>
                    {}
                    {}
                  </dl>
                </section>""",
                runway(t, sla, now), Fmt.workTime(t.priority().resolutionMinutes(), perDay), t.priority().label(),
                f.when(t.resolutionDue()), response,
                Html.when(t.pausedMinutes() > 0, Html.of("<dt>Waited on requester</dt><dd>{}</dd>",
                        Fmt.workTime(t.pausedMinutes(), perDay))));

        Html details = Html.of("""
                <section class="box">
                  <h2>Details</h2>
                  <dl class="facts">
                    <dt>Category</dt><dd>{}</dd>
                    <dt>Assigned to</dt><dd>{}</dd>
                    <dt>Last update</dt><dd>{}</dd>
                  </dl>
                </section>""", t.categoryName(), t.assigneeName() == null ? "Nobody yet" : t.assigneeName(),
                f.when(t.updatedAt()));

        List<Html> statusButtons = new ArrayList<>();
        for (Status s : v.statuses()) {
            String label = switch (s) {
                case OPEN -> t.status() == Status.RESOLVED ? "Reopen" : "Mark as open";
                case PENDING -> "Waiting on requester";
                case RESOLVED -> "Mark as resolved";
                case CLOSED -> staff ? "Close" : "Close, I don't need help any more";
                case NEW -> "New";
            };
            statusButtons.add(Html.of("<button type=\"submit\" name=\"status\" value=\"{}\" class=\"btn{}\">{}</button>",
                    s.name().toLowerCase(Locale.ROOT), s == Status.RESOLVED ? " btn-primary" : "", label));
        }
        Html statusForm = statusButtons.isEmpty() ? Html.EMPTY : Html.of("""
                <section class="box">
                  <h2>{}</h2>
                  <form method="post" action="/tickets/{}/status" class="stack">
                    {}<input type="hidden" name="version" value="{}">
                    {}
                  </form>
                </section>""", staff ? "Status" : "Done with this?", t.id(), Layout.csrf(ctx), t.version(),
                Html.join(statusButtons));

        Html staffForms = Html.EMPTY;
        if (v.canEdit()) {
            List<String[]> people = new ArrayList<>();
            people.add(new String[]{"", "Nobody"});
            v.staff().forEach(u -> people.add(new String[]{String.valueOf(u.id()), u.name()}));
            List<String[]> pris = new ArrayList<>();
            for (Priority p : List.of(Priority.URGENT, Priority.HIGH, Priority.NORMAL, Priority.LOW)) {
                pris.add(new String[]{p.name().toLowerCase(Locale.ROOT), p.label()});
            }
            List<String[]> cats = new ArrayList<>();
            v.categories().forEach(c -> cats.add(new String[]{String.valueOf(c.id()), c.name()}));
            boolean mine = Objects.equals(t.assigneeId(), ctx.user().id());
            staffForms = Html.of("""
                    <section class="box">
                      <h2>Assign</h2>
                      <form method="post" action="/tickets/{}/assign" class="stack">
                        {}<input type="hidden" name="version" value="{}">
                        {}
                        <div class="row">
                          <button type="submit" class="btn">Save</button>
                          {}
                        </div>
                      </form>
                    </section>
                    <section class="box">
                      <h2>Priority and category</h2>
                      <form method="post" action="/tickets/{}/update" class="stack">
                        {}<input type="hidden" name="version" value="{}">
                        {}{}
                        <p class="hint">A new priority sets new targets, counted from when the ticket was raised.</p>
                        <button type="submit" class="btn">Save</button>
                      </form>
                    </section>""",
                    t.id(), Layout.csrf(ctx), t.version(),
                    select("assignee", "Person", people, t.assigneeId() == null ? "" : String.valueOf(t.assigneeId()), "f"),
                    mine ? Html.EMPTY : Html.raw("<button type=\"submit\" name=\"take\" value=\"1\" class=\"btn btn-quiet\">"
                            + "Take it</button>"),
                    t.id(), Layout.csrf(ctx), t.version(),
                    select("priority", "Priority", pris, t.priority().name().toLowerCase(Locale.ROOT), "f"),
                    select("category", "Category", cats, String.valueOf(t.categoryId()), "f"));
        }
        return Html.of("{}{}{}{}", slaBox, statusForm, staffForms, details);
    }

    // ---- new ticket ----

    /** What was typed, so a form with a mistake comes back filled in. */
    public record NewForm(String subject, String description, String priority, String category, String requester) {
        public static NewForm blank() {
            return new NewForm("", "", "normal", "", "");
        }
    }

    public static Html newTicket(Ctx ctx, NewForm form, List<Category> categories, List<User> requesters) {
        List<Html> cats = new ArrayList<>();
        cats.add(Html.raw("<option value=\"\">Choose one</option>"));
        for (Category c : categories) {
            cats.add(Objects.equals(form.category(), String.valueOf(c.id()))
                    ? Html.of("<option value=\"{}\" selected>{}</option>", c.id(), c.name())
                    : Html.of("<option value=\"{}\">{}</option>", c.id(), c.name()));
        }
        Map<Priority, String> help = Map.of(
                Priority.URGENT, "You, or several people, can't work at all.",
                Priority.HIGH, "Work is badly slowed and there's no way around it.",
                Priority.NORMAL, "Something's wrong, but you can work around it for now.",
                Priority.LOW, "A question, or a request with no hurry.");
        List<Html> pris = new ArrayList<>();
        for (Priority p : List.of(Priority.URGENT, Priority.HIGH, Priority.NORMAL, Priority.LOW)) {
            String v = p.name().toLowerCase(Locale.ROOT);
            pris.add(Html.of("""
                    <label class="choice"><input type="radio" name="priority" value="{}"{}>
                      <span><strong>{}</strong> {}</span></label>""",
                    v, Html.raw(v.equals(form.priority()) ? " checked" : ""), p.label(), help.get(p)));
        }
        Html onBehalf = Html.EMPTY;
        if (ctx.user().role().isStaff()) {
            List<Html> people = new ArrayList<>();
            people.add(Html.raw("<option value=\"\">Me</option>"));
            for (User u : requesters) {
                String label = u.name() + (u.department() == null ? "" : " (" + u.department() + ")");
                people.add(Objects.equals(form.requester(), String.valueOf(u.id()))
                        ? Html.of("<option value=\"{}\" selected>{}</option>", u.id(), label)
                        : Html.of("<option value=\"{}\">{}</option>", u.id(), label));
            }
            onBehalf = Html.of("""
                    <label class="field"><span>Raised for</span>
                      <select name="requester">{}</select>
                      <small>For a problem someone reported by phone or in person.</small></label>""",
                    Html.join(people));
        }
        return Html.of("""
                <div class="head"><h1>New ticket</h1></div>
                <form class="new" method="post" action="/tickets/new">
                  {}
                  {}
                  <label class="field"><span>Subject</span>
                    <input name="subject" value="{}" maxlength="200" required placeholder="For example: Printer on the 2nd floor jams on every page">
                  </label>
                  <label class="field"><span>Category</span><select name="category" required>{}</select></label>
                  <fieldset class="field"><legend>How much is it stopping work?</legend>{}</fieldset>
                  <label class="field"><span>What happened?</span>
                    <textarea name="description" rows="8" maxlength="10000" required>{}</textarea>
                    <small>What you were doing, what you expected, and what happened instead. Include any error message word for word.</small>
                  </label>
                  <div class="row"><button type="submit" class="btn btn-primary">Raise ticket</button>
                  <a href="/tickets">Cancel</a></div>
                </form>""",
                Layout.csrf(ctx), onBehalf, form.subject(), Html.join(cats), Html.join(pris), form.description());
    }
}
