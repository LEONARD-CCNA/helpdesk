package io.github.leonardccna.helpdesk;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.domain.Status;
import io.github.leonardccna.helpdesk.repo.CategoryRepo;
import io.github.leonardccna.helpdesk.repo.UserRepo;
import io.github.leonardccna.helpdesk.security.Passwords;
import io.github.leonardccna.helpdesk.service.TicketService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.logging.Logger;

/**
 * A fictional office for trying HelpDesk out: IT staff, people from other departments and a few weeks of
 * tickets. Tickets are created by replaying each step through {@link TicketService} at the time it happened, so
 * targets, history and the dashboard come out exactly as real use would make them.
 */
public final class DemoData {
    private static final Logger LOG = Logger.getLogger(DemoData.class.getName());
    public static final String PASSWORD = "helpdesk-demo-2026";

    private final Db db;
    private final MovableClock clock;
    private final TicketService tickets;
    private final Instant now;
    private final ZoneId zone;
    private final Sla sla;
    /** The demo's "today": the latest working day whose 14:00 has passed, so nothing is dated in the future. */
    private final LocalDate today;

    private DemoData(Db db, Sla sla, Instant now) {
        this.db = db;
        this.now = now;
        this.zone = sla.hours().zone();
        this.sla = sla;
        LocalDateTime local = LocalDateTime.ofInstant(now, zone);
        LocalDate d = local.toLocalDate();
        if (local.toLocalTime().isBefore(LocalTime.of(14, 0))) {
            d = d.minusDays(1);
        }
        while (!sla.hours().isWorkingDay(d)) {
            d = d.minusDays(1);
        }
        this.today = d;
        this.clock = new MovableClock(now);
        this.tickets = new TicketService(db, sla, clock, 3);
    }

    public static void loadIfEmpty(Db db, Passwords passwords, Sla sla, Instant now) {
        long count = db.read(c -> Db.one(c, "SELECT COUNT(*) FROM tickets", rs -> rs.getLong(1)));
        if (count > 0) {
            return;
        }
        new DemoData(db, sla, now).load(passwords.hash(PASSWORD));
        LOG.info("Loaded the demo office; every demo account's password is " + PASSWORD);
    }

    private User user(String email, String name, Role role, String dept, String hash) {
        return db.tx(c -> {
            User existing = UserRepo.findByEmail(c, email);
            if (existing != null) {
                return existing;
            }
            long id = UserRepo.insert(c, email, name, role, dept, hash, false, now.minus(Duration.ofDays(90)));
            return UserRepo.find(c, id);
        });
    }

    private int cat(String name) {
        return db.read(c -> CategoryRepo.findByName(c, name).id());
    }

    /** A local time {@code workdays} working days before the demo's today. */
    private Instant at(int workdays, int hour, int minute) {
        LocalDate d = today;
        for (int i = 0; i < workdays; i++) {
            do {
                d = d.minusDays(1);
            } while (!sla.hours().isWorkingDay(d));
        }
        return d.atTime(hour, minute).atZone(zone).toInstant();
    }

    /** 09:20 on the working day nearest to {@code days} calendar days ago. */
    private Instant daysAgo(int days) {
        LocalDate d = today.minusDays(days);
        while (!sla.hours().isWorkingDay(d)) {
            d = d.minusDays(1);
        }
        return d.atTime(9, 20).atZone(zone).toInstant();
    }

    private long raise(Instant when, User who, String subject, String body, String category, Priority p) {
        clock.set(when);
        return tickets.create(who, null, subject, body, p, cat(category));
    }

    private void reply(Instant when, User who, long id, String body) {
        clock.set(when);
        tickets.comment(who, id, body, false, null);
    }

    private void reply(Instant when, User who, long id, String body, Status then) {
        clock.set(when);
        tickets.comment(who, id, body, false, then);
    }

    private void note(Instant when, User who, long id, String body) {
        clock.set(when);
        tickets.comment(who, id, body, true, null);
    }

    private void assign(Instant when, User who, long id, User to) {
        clock.set(when);
        tickets.assign(who, id, version(id), to.id());
    }

    private void status(Instant when, User who, long id, Status to) {
        clock.set(when);
        tickets.changeStatus(who, id, version(id), to);
    }

    private int version(long id) {
        return db.read(c -> Db.one(c, "SELECT version FROM tickets WHERE id = ?", rs -> rs.getInt(1), id));
    }

    private static Instant plus(Instant t, int minutes) {
        return t.plus(Duration.ofMinutes(minutes));
    }

    private void load(String hash) {
        User wanjiru = user("wanjiru@example.co.ke", "Wanjiru Kamau", Role.AGENT, "IT", hash);
        User otieno = user("otieno@example.co.ke", "Otieno Ochieng", Role.AGENT, "IT", hash);
        user("grace@example.co.ke", "Grace Akinyi", Role.ADMIN, "IT", hash);
        User brian = user("brian@example.co.ke", "Brian Mwangi", Role.REQUESTER, "Finance", hash);
        User lucy = user("lucy@example.co.ke", "Lucy Chebet", Role.REQUESTER, "Finance", hash);
        User achieng = user("achieng@example.co.ke", "Achieng Atieno", Role.REQUESTER, "Human resources", hash);
        User kevin = user("kevin@example.co.ke", "Kevin Kiprono", Role.REQUESTER, "Sales", hash);
        User mercy = user("mercy@example.co.ke", "Mercy Wambui", Role.REQUESTER, "Operations", hash);
        User daniel = user("daniel@example.co.ke", "Daniel Mutua", Role.REQUESTER, "Front office", hash);
        User hassan = user("hassan@example.co.ke", "Hassan Abdi", Role.REQUESTER, "Procurement", hash);

        // A few weeks of finished work, so the dashboard's last-30-days numbers mean something.
        Object[][] older = {
                {29, brian, "Monthly payroll report won't export to PDF", "Software", Priority.HIGH, 200},
                {27, achieng, "Add Faith to the HR shared mailbox", "Accounts and access", Priority.NORMAL, 300},
                {26, kevin, "Laptop charger stopped working", "Hardware", Priority.NORMAL, 420},
                {24, mercy, "Printer in Operations prints blank pages", "Printers", Priority.NORMAL, 1700},
                {22, hassan, "Can't open supplier PDFs in the browser", "Software", Priority.LOW, 900},
                {20, daniel, "Reception phone shows the wrong time", "Phones", Priority.LOW, 600},
                {19, lucy, "Bank portal token app won't install", "Software", Priority.HIGH, 330},
                {16, kevin, "Need access to the sales dashboard", "Accounts and access", Priority.NORMAL, 250},
                {14, brian, "Second monitor flickers", "Hardware", Priority.NORMAL, 2000},
                {12, mercy, "Email signature shows the old address", "Email", Priority.LOW, 480},
                {9, achieng, "Payslip PDFs are password protected with the wrong password", "Software", Priority.HIGH, 180},
                {7, hassan, "Wi-Fi password for visitors", "Network and VPN", Priority.LOW, 60},
        };
        for (Object[] o : older) {
            Instant t = daysAgo((Integer) o[0]);
            User who = (User) o[1];
            User agent = ((Integer) o[0]) % 2 == 0 ? wanjiru : otieno;
            long id = raise(t, who, (String) o[2], "Details were given on the phone.", (String) o[3], (Priority) o[4]);
            assign(plus(t, 15), agent, id, agent);
            reply(plus(t, 25), agent, id, "Thanks, I'm on it.");
            reply(plus(t, (Integer) o[5]), agent, id, "This is sorted now. Reply here if it comes back.",
                    Status.RESOLVED);
            status(plus(t, (Integer) o[5] + 60 * 24 * 4), agent, id, Status.CLOSED);
        }

        // This week.
        Instant t1 = at(3, 10, 5);
        long phishing = raise(t1, mercy, "Email from \"Safaricom\" asking me to verify my M-Pesa account",
                "I got an email this morning saying our business account will be suspended unless I log in through a "
                        + "link and confirm the PIN. The sender is safaricom-care@secure-verify.co. I haven't clicked "
                        + "anything. Is it real?", "Email", Priority.HIGH);
        assign(plus(t1, 6), otieno, phishing, otieno);
        reply(plus(t1, 12), otieno, phishing, "Good catch, and thank you for not clicking. It's a phishing email: "
                + "Safaricom never asks for your PIN. Please delete it. I've blocked the sender for everyone.");
        note(plus(t1, 20), otieno, phishing, "Blocked secure-verify.co at the mail gateway. Searched mailboxes: "
                + "4 more copies, all removed. Nobody clicked the link according to the proxy logs.");
        status(plus(t1, 25), otieno, phishing, Status.RESOLVED);

        Instant t2 = at(2, 14, 40);
        long outlook = raise(t2, brian, "Outlook asks for my password every few minutes",
                "Since yesterday Outlook keeps popping up a password box. I type it and it comes back after a few "
                        + "minutes. Webmail works fine.", "Email", Priority.HIGH);
        assign(plus(t2, 20), wanjiru, outlook, wanjiru);
        reply(plus(t2, 35), wanjiru, outlook, "That usually means Outlook kept your old password. I've cleared the "
                + "saved one remotely; please close Outlook, open it again and sign in once.");
        reply(plus(t2, 70), brian, outlook, "Done, it's stopped. Thank you!");
        status(plus(t2, 80), wanjiru, outlook, Status.RESOLVED);

        Instant t3 = at(1, 8, 30);
        long quickbooks = raise(t3, lucy, "QuickBooks closes when I open the March bank reconciliation",
                "QuickBooks closes without any message as soon as I open the March reconciliation for the KCB "
                        + "account. Other months open. We need it for the auditors on Monday.", "Software",
                Priority.URGENT);
        assign(plus(t3, 50), otieno, quickbooks, otieno);
        reply(plus(t3, 70), otieno, quickbooks, "I'm looking at it now. Please don't run the reconciliation again "
                + "until I've taken a backup of the company file.");
        note(plus(t3, 180), otieno, quickbooks, "Rebuild Data failed twice. Opened a case with the vendor; "
                + "they want the log files. Restoring last Friday's backup to a test PC to compare.");

        Instant t4 = at(0, 9, 30);
        long printer = raise(t4, achieng, "Can't print payslips: 2nd floor printer shows Offline",
                "The HP printer next to HR says Offline on my laptop. Others in HR can print. Payslips go out today.",
                "Printers", Priority.HIGH);
        assign(plus(t4, 30), otieno, printer, otieno);
        reply(plus(t4, 40), otieno, printer, "Can you tell me if your laptop is on the office Wi-Fi or a cable?");
        reply(plus(t4, 55), achieng, printer, "Wi-Fi, the one called Office-5G.");

        Instant t5 = at(1, 15, 30);
        long vpn = raise(t5, kevin, "VPN drops every 20 minutes when I work from home",
                "From home on Safaricom fibre the VPN disconnects about every 20 minutes and Teams calls cut off. "
                        + "In the office it's fine.", "Network and VPN", Priority.NORMAL);
        assign(plus(t5, 40), wanjiru, vpn, wanjiru);
        reply(plus(t5, 60), wanjiru, vpn, "Could you run a speed test at fast.com while connected, and send me "
                + "a screenshot? Also, does it happen on your phone's hotspot?", Status.PENDING);

        Instant t6 = at(0, 9, 5);
        long battery = raise(t6, brian, "Laptop trackpad is lifting up and the laptop wobbles",
                "The trackpad on my laptop is raised at one corner and the laptop doesn't sit flat on the desk "
                        + "any more. It also gets warm.", "Hardware", Priority.URGENT);
        assign(plus(t6, 10), wanjiru, battery, wanjiru);
        reply(plus(t6, 15), wanjiru, battery, "Please shut the laptop down now and unplug it: that sounds like a "
                + "swollen battery, which can catch fire. Bring it to the IT room and I'll give you a loan laptop.");
        note(plus(t6, 45), wanjiru, battery, "Confirmed swollen battery. Stored in the fire-safe bin. Loan laptop "
                + "LT-07 issued. Dell warranty claim opened, replacement battery due in 3 to 5 days.");
        clock.set(plus(t6, 50));
        tickets.update(wanjiru, battery, version(battery), Priority.NORMAL, cat("Hardware"));

        Instant t7 = at(1, 15, 0);
        long email = raise(t7, lucy, "Emails to KRA iTax support bounce back",
                "Every email I send to the iTax support address comes back with 'message rejected'. I need to "
                        + "send them our PIN correction letter this week.", "Email", Priority.HIGH);
        assign(plus(t7, 25), otieno, email, otieno);
        reply(plus(t7, 40), otieno, email, "Could you forward me one of the bounce messages? The reason is in the "
                + "details at the bottom.");

        Instant t8 = at(0, 11, 0);
        long laptop = raise(t8, achieng, "Laptop and email for Faith, new accountant starting Monday",
                "Faith Njeri joins Finance on Monday. She'll need a laptop, an email account, and access to "
                        + "QuickBooks and the Finance shared folder.", "Hardware", Priority.NORMAL);
        assign(plus(t8, 30), wanjiru, laptop, wanjiru);
        note(plus(t8, 40), wanjiru, laptop, "Using LT-12 from stock. Account requested from Grace.");

        Instant t9 = at(0, 12, 10);
        raise(t9, daniel, "Extension 214 has no dial tone",
                "The phone at the front desk, extension 214, has no dial tone since this morning. I've "
                        + "unplugged it and plugged it back in.", "Phones", Priority.NORMAL);

        Instant t10 = at(0, 12, 45);
        raise(t10, kevin, "Teams calls freeze in the boardroom",
                "During client calls in the boardroom, Teams video freezes for a few seconds every couple of "
                        + "minutes. It's fine at my desk.", "Network and VPN", Priority.NORMAL);

        Instant t11 = at(0, 13, 20);
        raise(t11, daniel, "Please install Zoom on the reception PC",
                "Some visitors ask to join Zoom meetings from reception. Could Zoom be installed?",
                "Software", Priority.LOW);

        Instant t12 = at(2, 9, 40);
        long excel = raise(t12, brian, "M-Pesa statement export shows strange characters in Excel",
                "When I open the M-Pesa business statement CSV in Excel, names show as Ã© and similar. "
                        + "The amounts are fine.", "Software", Priority.NORMAL);
        assign(plus(t12, 60), wanjiru, excel, wanjiru);
        reply(plus(t12, 90), wanjiru, excel, "Excel is guessing the wrong character set. Instead of double-clicking "
                + "the file, open Excel, choose Data, From Text/CSV, pick the file and set the origin to UTF-8. "
                + "Does that fix the names?", Status.PENDING);

        Instant t13 = at(3, 14, 0);
        long projector = raise(t13, mercy, "Boardroom projector doesn't detect HDMI",
                "The projector says 'No signal' with every laptop we try. We have the board meeting at 10.",
                "Hardware", Priority.HIGH);
        assign(plus(t13, 120), otieno, projector, otieno);
        reply(plus(t13, 140), otieno, projector, "I'll come and look this afternoon.");
        reply(plus(t13, 60 * 47), otieno, projector, "The HDMI cable in the table was broken. I've replaced it "
                + "and tested two laptops.", Status.RESOLVED);

        Instant t14 = at(2, 16, 10);
        long access = raise(t14, hassan, "Access to the 'Tenders 2026' shared folder",
                "I need to read and edit files in the Tenders 2026 folder on the shared drive. My manager "
                        + "Mercy has approved.", "Accounts and access", Priority.NORMAL);
        assign(plus(t14, 15), wanjiru, access, wanjiru);
        note(plus(t14, 20), wanjiru, access, "Checked with Mercy by phone: approved. Added Hassan to the "
                + "Tenders-Edit group.");
        reply(plus(t14, 25), wanjiru, access, "Done. Log out and back in, then the folder will appear.",
                Status.RESOLVED);

        clock.set(now);
        LOG.info("Demo office ready: 26 tickets");
    }

    /** A clock the demo moves forward step by step. Only used while loading demo data. */
    static final class MovableClock extends Clock {
        private Instant t;

        MovableClock(Instant t) {
            this.t = t;
        }

        void set(Instant t) {
            this.t = t;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return t;
        }
    }
}
