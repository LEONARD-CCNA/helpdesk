# HelpDesk

IT help desk tickets for a small office. Staff raise problems and follow them in one place; IT works a queue sorted by what's due, against service targets that count only working hours. Java 21, Jakarta Servlets on embedded Tomcat 11, MySQL 8.4.

**[Click through the demo](https://leonard-ccna.github.io/helpdesk/demo/)**: a saved copy with a fictional Nairobi office, seen as an IT agent, an admin, and a member of staff. To use it for real, [run it](#run-it) with one command.

![An overdue urgent ticket: the requester's message, IT's reply, an internal note only IT can see, and the time-to-resolve bar showing it's a day overdue](docs/images/ticket.png)

## What it does

- **Staff** raise a ticket, say how much it's stopping work, and follow the conversation. They only ever see their own tickets. Replying to a ticket that was waiting on them sends it back to IT; replying to a resolved one reopens it.
- **IT agents** see every ticket on a dashboard of what needs attention: overdue, due soon, nobody assigned, no reply yet. They reply, add **internal notes** the requester never sees, assign, change priority and category, and can reply and mark a ticket resolved in one step. They can raise a ticket for someone who phoned.
- **Admins** add accounts, reset passwords and deactivate people. Deactivation takes effect on the person's very next click.
- Every ticket shows a **time-to-resolve bar** that fills as its working time runs out, and turns amber and then red.
- Search by subject, description, name or ticket number; filter by status, priority, category and assignee; **export to CSV**.
- Resolved tickets close themselves after three working days if the requester doesn't reopen them. Every change is kept in the ticket's history.

![The dashboard: counts that link to filtered lists, the tickets that need attention with their time-to-resolve bars, and the last 30 days by category](docs/images/dashboard.png)

## Service targets count working hours

A ticket raised at 16:30 on Friday with four hours to go isn't due at 20:30 on Friday; it's due at 11:30 on Monday. Targets count only the office's working hours (Monday to Friday, 08:00 to 17:00 Nairobi time by default, with Kenya's public holidays and any other dates you list left out), and the clock stops while a ticket is waiting on the requester.

| Priority | First reply within | Resolved within | Meant for |
|---|---|---|---|
| Urgent | 1 working hour | 4 working hours | You, or several people, can't work at all |
| High | 4 working hours | 1 working day | Work is badly slowed and there's no workaround |
| Normal | 1 working day | 3 working days | Something's wrong, but there's a workaround |
| Low | 2 working days | 5 working days | A question, or a request with no hurry |

When a ticket leaves "waiting on requester", the working minutes it waited are added to its deadline. Changing the priority recalculates the targets from when the ticket was raised, not from now. The calculations are in [`BusinessHours`](src/main/java/io/github/leonardccna/helpdesk/domain/BusinessHours.java) and [`Sla`](src/main/java/io/github/leonardccna/helpdesk/domain/Sla.java), with tests for evenings, weekends, holidays and the edges between them.

## Security

- **Passwords** are hashed with PBKDF2-HMAC-SHA256 at 600,000 iterations (OWASP's 2023 figure), using only the JDK. Old hashes are upgraded at the next login. The rules ask for 12 characters or more and refuse common passwords and passwords containing your email. New accounts get a random temporary password, shown once, that must be changed at first login.
- **Logins**: five wrong passwords lock an account for 15 minutes, and twenty from one address lock that address. A wrong password, an unknown email and a deactivated account all get the same message, and take the same time, so nobody can find out which emails have accounts.
- **Sessions** get a new id at login (no session fixation), with HttpOnly, SameSite=Lax cookies, marked Secure behind HTTPS. Accounts are loaded fresh on every request, so a role change or deactivation applies at once.
- **CSRF**: every form carries a per-session token, and every POST without the right one is refused.
- **Access**: requesters asking for someone else's ticket get the same "not found" as for a ticket that doesn't exist, so trying numbers reveals nothing. Every rule is enforced in the service layer, not just hidden in the page.
- **Injection**: every query uses prepared statements, and searches treat `%` and `_` as text. Pages are built by a small template helper that escapes every value unless it's already safe HTML, so there's one way to make a page, and it's the safe one. A Content-Security-Policy forbids inline scripts and styles anyway. CSV exports prefix cells that start with `=`, `+`, `-` or `@`, so a spreadsheet can't run them as formulas.
- **Two people editing the same ticket**: each form carries the version it was loaded with. If a colleague saved first, you're told and shown the latest instead of silently overwriting them.
- Login redirects only go to pages on the site. Error pages don't reveal the server version. Static files come from a fixed list.

## Run it

With Docker, this starts MySQL and the app with the demo office:

```bash
docker compose up --build
```

Open http://localhost:8080 and log in as `wanjiru@example.co.ke` (IT agent), `brian@example.co.ke` (staff) or `admin@example.co.ke` (admin), all with the password `helpdesk-demo-2026`. The passwords in `docker-compose.yml` are for your own machine only; put real ones in a `.env` file and set `HELPDESK_DEMO=false` for actual use.

Without Docker, you need Java 21, Maven and a MySQL database:

```bash
mvn package
HELPDESK_DB_URL=jdbc:mysql://localhost:3306/helpdesk HELPDESK_DB_PASSWORD=... java -jar target/helpdesk.jar
```

The schema is created and kept up to date at startup. On first start, an admin account is created; if you didn't set `HELPDESK_ADMIN_PASSWORD`, a temporary password is written to the log.

| Setting | Default | |
|---|---|---|
| `HELPDESK_DB_URL` | `jdbc:mysql://localhost:3306/helpdesk` | JDBC URL |
| `HELPDESK_DB_USER`, `HELPDESK_DB_PASSWORD` | `helpdesk`, empty | Database account |
| `HELPDESK_PORT` | `8080` | |
| `HELPDESK_TIMEZONE` | `Africa/Nairobi` | The office's time zone |
| `HELPDESK_HOURS` | `MON-FRI 08:00-17:00` | Working days and hours |
| `HELPDESK_HOLIDAYS` | none | Days to skip. `KENYA` stands for Kenya's public holidays every year, including Easter and the Monday after a holiday that falls on a Sunday. Add other dates, such as Idd-ul-Fitr, after it: `KENYA,2027-03-10` |
| `HELPDESK_AUTO_CLOSE_DAYS` | `3` | Working days before a resolved ticket closes itself |
| `HELPDESK_ADMIN_EMAIL`, `HELPDESK_ADMIN_PASSWORD` | `admin@example.com`, generated | The first admin account |
| `HELPDESK_SECURE_COOKIES` | `false` | Set to `true` behind HTTPS |
| `HELPDESK_DEMO` | `false` | Load the demo office into an empty database |

`GET /health` answers 200 when the database does, for Docker and load balancers.

## How it's built

```
App.java              starts Tomcat in code and registers every servlet and filter; no web.xml
Config.java           settings from environment variables
DemoData.java         the demo office, replayed through the real services
domain/               Status workflow, Priority targets, BusinessHours, Sla
db/                   connection pool (HikariCP), transactions, numbered SQL migrations
repo/                 one class per table, plain JDBC
service/              TicketService and UserService: every rule about who may do what
security/             password hashing and login throttling
web/                  servlets, the filters (headers, CSRF, login) and the views
src/main/resources/   migrations, the stylesheet and the font
```

There's no framework: requests go through three filters (security headers, CSRF check, login) to plain servlets, which call the services and render views built with the escaping template helper. The services take a `java.time.Clock`, so tests can move time forward to check deadlines, pauses and auto-closing exactly. The UI uses no JavaScript at all.

## Tests

78 tests run on every push, three ways:

- **On H2 in MySQL mode** (`mvn test`, no database needed): unit tests for working-hours maths, targets, the status workflow, password hashing and lockout, and escaping; service tests against a database; and end-to-end tests that start the real app on a free port and use it over HTTP like a browser. The end-to-end tests check session fixation, CSRF, other people's tickets, escaping, open redirects, deactivation, CSV formulas, lockout and two people editing one ticket.
- **On MySQL 8.4**: CI runs every test again against a real MySQL server.
- **In Docker**: CI builds the image, starts it with MySQL using `docker compose`, and [logs in and checks the pages](tools/smoke-test.sh).

The [demo pages](docs/demo) are saved from the running app by [`tools/snapshot.py`](tools/snapshot.py).

## What I practised

| Course | Where it shows up |
|---|---|
| KCA University: Advanced Java | Servlets, filters, sessions and JDBC with prepared statements and transactions |
| KCA University: Advanced Software Engineering | layers with one job each, a status workflow, optimistic locking, schema migrations |
| KCA University: Software Testing | unit, database and end-to-end tests, the same tests on two databases, a moveable clock |
| Google IT Support: IT Security | password storage, lockout, least privilege, CSRF, XSS and injection defences |
| Google IT Support: System Administration and IT Infrastructure Services | how an IT team triages, assigns and tracks work against service targets |

## Known limits

- No email notifications or attachments yet: people check the site for replies.
- The login lockout is kept in memory on one server. It resets when the app restarts, and anyone can lock someone's account for 15 minutes by guessing wrong, which is the usual price of a lockout.
- Behind a reverse proxy, every login comes from the proxy's address, so the per-address limit should be turned into a per-forwarded-address one before going live.
- Public holidays have to be listed in the settings; moveable ones like Eid change every year.

## Licence

MIT. The Archivo font is under the SIL Open Font License ([`OFL.txt`](src/main/resources/static/OFL.txt)).
