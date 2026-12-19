package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.Ticket;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.repo.TicketRepo;
import io.github.leonardccna.helpdesk.repo.TicketRepo.Filter;
import io.github.leonardccna.helpdesk.service.Problem;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.web.view.Fmt;
import io.github.leonardccna.helpdesk.web.view.Html;
import io.github.leonardccna.helpdesk.web.view.Layout;
import io.github.leonardccna.helpdesk.web.view.TicketViews;
import io.github.leonardccna.helpdesk.web.view.Views;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The ticket pages, the CSV export and the dashboard. */
public final class TicketServlets {
    private TicketServlets() {
    }

    /** Reads the list's filter form. Shared by the list and the export so both show the same tickets. */
    static Filter filter(HttpServletRequest req, User user) {
        String st = Page.param(req, "status").toLowerCase(Locale.ROOT);
        Set<Status> statuses = switch (st) {
            case "", "active" -> EnumSet.of(Status.NEW, Status.OPEN, Status.PENDING);
            case "all" -> EnumSet.allOf(Status.class);
            default -> {
                try {
                    yield EnumSet.of(Status.valueOf(st.toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    throw new Problem.Invalid("That isn't a status tickets can have.");
                }
            }
        };
        String a = Page.param(req, "assignee");
        Long assignee = null;
        boolean unassigned = false;
        if (a.equals("me")) {
            assignee = user.id();
        } else if (a.equals("none")) {
            unassigned = true;
        } else if (!a.isEmpty()) {
            assignee = Page.longParam(req, "assignee");
        }
        Long cat = Page.longParam(req, "category");
        TicketRepo.Sort sort = switch (Page.param(req, "sort")) {
            case "newest" -> TicketRepo.Sort.NEWEST;
            case "updated" -> TicketRepo.Sort.UPDATED;
            default -> TicketRepo.Sort.DUE;
        };
        String q = Page.param(req, "q");
        return new Filter(statuses, Page.enumParam(req, "priority", Priority.class), cat == null ? null : cat.intValue(),
                assignee, unassigned, null, q.length() > 200 ? q.substring(0, 200) : q, sort);
    }

    private static TicketViews.ListForm form(HttpServletRequest req) {
        return new TicketViews.ListForm(Page.param(req, "status"), Page.param(req, "priority"), Page.param(req, "category"),
                Page.param(req, "assignee"), Page.param(req, "q"), Page.param(req, "sort"));
    }

    /** {@code /tickets}, {@code /tickets/new}, {@code /tickets/123} and the actions on a ticket. */
    public static final class Tickets extends Page {
        private static final Pattern PATH = Pattern.compile("^/(\\d{1,12})(?:/(comment|status|assign|update))?$");

        public Tickets(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            String path = req.getPathInfo() == null ? "" : req.getPathInfo();
            User u = user(req);
            if (path.isEmpty() || path.equals("/")) {
                Layout.Ctx ctx = ctx(req, "tickets");
                TicketViews.ListForm form = form(req);
                TicketService.Page page = app.tickets().list(u, filter(req, u), intParam(req, "page", 1));
                String exportUrl = Html.url("/tickets.csv", "q", form.q(), "status", form.status(), "priority",
                        form.priority(), "category", form.category(), "assignee", form.assignee(), "sort", form.sort());
                render(res, ctx, u.role().isStaff() ? "Tickets" : "My tickets",
                        TicketViews.list(ctx, page, form, app.tickets().categories(),
                                u.role().isStaff() ? app.tickets().staff() : List.of(), app.tickets().sla(), exportUrl));
                return;
            }
            if (path.equals("/new")) {
                showNew(req, res, TicketViews.NewForm.blank(), null);
                return;
            }
            Matcher m = PATH.matcher(path);
            if (!m.matches() || m.group(2) != null) {
                throw new Problem.NotFound("There's no page at this address.");
            }
            long id = Long.parseLong(m.group(1));
            TicketService.View v = app.tickets().view(u, id);
            Layout.Ctx ctx = ctx(req, "tickets");
            render(res, ctx, v.ticket().number() + " " + v.ticket().subject(),
                    TicketViews.ticket(ctx, v, app.tickets().sla()));
        }

        private void showNew(HttpServletRequest req, HttpServletResponse res, TicketViews.NewForm form, String error)
                throws IOException {
            Layout.Ctx ctx = ctx(req, "new");
            if (error != null) {
                ctx = new Layout.Ctx(ctx.user(), ctx.csrf(), error, true, ctx.section(), ctx.fmt(),
                        ctx.assetVersion(), ctx.demo());
            }
            User u = user(req);
            List<User> requesters = u.role().isStaff() ? app.users().people(u) : List.of();
            render(res, ctx, "New ticket", TicketViews.newTicket(ctx, form, app.tickets().categories(), requesters),
                    error == null ? HttpServletResponse.SC_OK : HttpServletResponse.SC_BAD_REQUEST);
        }

        @Override
        protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
            String path = req.getPathInfo() == null ? "" : req.getPathInfo();
            User u = user(req);
            if (path.equals("/new")) {
                TicketViews.NewForm form = new TicketViews.NewForm(param(req, "subject"), param(req, "description"),
                        param(req, "priority"), param(req, "category"), param(req, "requester"));
                long id;
                try {
                    Long cat = longParam(req, "category");
                    id = app.tickets().create(u, longParam(req, "requester"), form.subject(), form.description(),
                            enumParam(req, "priority", Priority.class), cat == null ? -1 : cat.intValue());
                } catch (Problem.Invalid e) {
                    showNew(req, res, form, e.getMessage());
                    return;
                }
                redirect(req, res, "/tickets/" + id, "Ticket HD-" + id + " is raised. IT will reply here.", false);
                return;
            }
            Matcher m = PATH.matcher(path);
            if (!m.matches() || m.group(2) == null) {
                throw new Problem.NotFound("There's no page at this address.");
            }
            long id = Long.parseLong(m.group(1));
            String back = "/tickets/" + id;
            int version = intParam(req, "version", -1);
            try {
                switch (m.group(2)) {
                    case "comment" -> {
                        boolean internal = "true".equals(param(req, "internal"));
                        app.tickets().comment(u, id, req.getParameter("body"), internal,
                                enumParam(req, "then", Status.class));
                        redirect(req, res, back, internal ? "Note added." : "Reply sent.", false);
                    }
                    case "status" -> {
                        Status to = enumParam(req, "status", Status.class);
                        app.tickets().changeStatus(u, id, version, to);
                        redirect(req, res, back, "Status changed to " + (to == null ? "" : to.label().toLowerCase(Locale.ROOT))
                                + ".", false);
                    }
                    case "assign" -> {
                        Long who = "1".equals(param(req, "take")) ? Long.valueOf(u.id()) : longParam(req, "assignee");
                        app.tickets().assign(u, id, version, who);
                        redirect(req, res, back, who == null ? "Unassigned." : "Assigned.", false);
                    }
                    case "update" -> {
                        Long cat = longParam(req, "category");
                        app.tickets().update(u, id, version, enumParam(req, "priority", Priority.class),
                                cat == null ? -1 : cat.intValue());
                        redirect(req, res, back, "Saved.", false);
                    }
                    default -> throw new Problem.NotFound("There's no page at this address.");
                }
            } catch (Problem.Invalid | Problem.Conflict e) {
                redirect(req, res, back, e.getMessage(), true);
            }
        }
    }

    /** {@code /tickets.csv}: the current list as a spreadsheet, for IT's reports. */
    public static final class Export extends Page {
        public Export(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            User u = user(req);
            List<Ticket> tickets = app.tickets().export(u, filter(req, u));
            Sla sla = app.tickets().sla();
            Instant now = app.tickets().now();
            Fmt f = new Fmt(app.config().hours().zone(), now);
            res.setContentType("text/csv; charset=UTF-8");
            res.setHeader("Content-Disposition", "attachment; filename=\"tickets.csv\"");
            try (PrintWriter w = res.getWriter()) {
                w.write('\uFEFF');      // so Excel reads the file as UTF-8
                w.write(csv("Ticket", "Subject", "Status", "Priority", "Category", "Raised by", "Department",
                        "Assigned to", "Raised", "First reply", "Resolved", "Due", "Target"));
                for (Ticket t : tickets) {
                    w.write(csv(t.number(), t.subject(), t.status().label(), t.priority().label(), t.categoryName(),
                            t.requesterName(), t.requesterDepartment(), t.assigneeName(), f.iso(t.createdAt()),
                            f.iso(t.firstResponseAt()), f.iso(t.resolvedAt()), f.iso(t.resolutionDue()),
                            sla.state(t, now).label()));
                }
            }
        }

        /**
         * One CSV line. Fields are quoted as needed, and a field starting with = + - @ gets a leading apostrophe
         * so a spreadsheet shows it as text instead of running it as a formula (CSV injection).
         */
        static String csv(String... fields) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < fields.length; i++) {
                String v = fields[i] == null ? "" : fields[i];
                if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
                    v = "'" + v;
                }
                if (v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")) {
                    v = "\"" + v.replace("\"", "\"\"") + "\"";
                }
                if (i > 0) {
                    sb.append(',');
                }
                sb.append(v);
            }
            return sb.append("\r\n").toString();
        }
    }

    public static final class Dashboard extends Page {
        public Dashboard(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            User u = user(req);
            if (!u.role().isStaff()) {
                res.sendRedirect("/tickets");
                return;
            }
            Layout.Ctx ctx = ctx(req, "dashboard");
            render(res, ctx, "Dashboard", Views.dashboard(ctx, app.tickets().dashboard(u), app.tickets().sla()));
        }
    }
}
