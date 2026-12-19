package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.App;
import io.github.leonardccna.helpdesk.Config;
import io.github.leonardccna.helpdesk.TestSupport;
import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.domain.Priority;
import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The whole app over HTTP, as a browser uses it: real Tomcat, real filters, real database. */
class WebTest {
    private static Db db;
    private static App app;
    private static String base;
    private User brian;
    private User lucy;
    private User agent;
    private User admin;

    @BeforeAll
    static void start() throws Exception {
        db = TestSupport.database();
        Config config = Config.from(Map.of("HELPDESK_PORT", "0"));
        app = App.start(config, db, TestSupport.PASSWORDS);
        base = "http://localhost:" + app.port();
    }

    @AfterAll
    static void stop() {
        app.close();
    }

    @BeforeEach
    void setUp() {
        TestSupport.reset(db);
        brian = TestSupport.user(db, "brian@example.co.ke", Role.REQUESTER);
        lucy = TestSupport.user(db, "lucy@example.co.ke", Role.REQUESTER);
        agent = TestSupport.user(db, "wanjiru@example.co.ke", Role.AGENT);
        admin = TestSupport.user(db, "admin@example.co.ke", Role.ADMIN);
    }

    /** A browser with its own cookies, which remembers the last CSRF token it was given. */
    private static final class Browser {
        private static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");
        final CookieManager cookies = new CookieManager();
        final HttpClient http = HttpClient.newBuilder().cookieHandler(cookies)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        String csrf = "";

        HttpResponse<String> get(String path) throws IOException, InterruptedException {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + path)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            Matcher m = CSRF.matcher(r.body());
            if (m.find()) {
                csrf = m.group(1);
            }
            return r;
        }

        HttpResponse<String> post(String path, Map<String, String> form) throws IOException, InterruptedException {
            Map<String, String> f = new LinkedHashMap<>(form);
            f.putIfAbsent("_csrf", csrf);
            return postRaw(path, f);
        }

        HttpResponse<String> postRaw(String path, Map<String, String> form) throws IOException, InterruptedException {
            StringBuilder body = new StringBuilder();
            form.forEach((k, v) -> body.append(body.isEmpty() ? "" : "&").append(k).append('=')
                    .append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
            return http.send(HttpRequest.newBuilder(URI.create(base + path))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        String session() {
            return cookies.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("HELPDESK"))
                    .map(HttpCookie::getValue).findFirst().orElse(null);
        }

        HttpResponse<String> login(String email, String password) throws IOException, InterruptedException {
            get("/login");
            return post("/login", Map.of("email", email, "password", password));
        }
    }

    private static Browser as(User u) throws IOException, InterruptedException {
        Browser b = new Browser();
        HttpResponse<String> r = b.login(u.email(), TestSupport.PASSWORD);
        assertEquals(302, r.statusCode(), "login for " + u.email());
        return b;
    }

    private long raise(User who, String subject) {
        return app.context().tickets().create(who, null, subject, "Details.", Priority.NORMAL,
                TestSupport.category(db, "Hardware"));
    }

    @Test
    void pagesNeedALoginAndRememberWhereYouWereGoing() throws Exception {
        HttpResponse<String> r = new Browser().get("/tickets?status=all");
        assertEquals(302, r.statusCode());
        assertEquals("/login?next=%2Ftickets%3Fstatus%3Dall", r.headers().firstValue("Location").orElseThrow());
    }

    @Test
    void loggingInGivesANewSessionId() throws Exception {
        Browser b = new Browser();
        b.get("/login");
        String before = b.session();
        String tokenBefore = b.csrf;
        HttpResponse<String> r = b.post("/login", Map.of("email", "brian@example.co.ke", "password", TestSupport.PASSWORD));
        assertEquals(302, r.statusCode());
        assertNotNull(before);
        assertNotEquals(before, b.session(), "session fixation: the id must change at login");
        b.get("/tickets");
        assertNotEquals(tokenBefore, b.csrf, "the CSRF token changes at login too");
    }

    @Test
    void formsWithoutTheCsrfTokenAreRefused() throws Exception {
        Browser b = as(brian);
        HttpResponse<String> r = b.postRaw("/tickets/new", Map.of("subject", "Forged", "description", "x",
                "category", String.valueOf(TestSupport.category(db, "Hardware"))));
        assertEquals(403, r.statusCode());
        assertTrue(r.body().contains("This form has expired"));
        HttpResponse<String> wrong = b.postRaw("/tickets/new", Map.of("_csrf", "guessed", "subject", "Forged"));
        assertEquals(403, wrong.statusCode());
        assertEquals(0, app.context().tickets().list(agent, io.github.leonardccna.helpdesk.repo.TicketRepo.Filter.active(), 1).total());
    }

    @Test
    void everyPageCarriesSecurityHeaders() throws Exception {
        HttpResponse<String> r = new Browser().get("/login");
        String csp = r.headers().firstValue("Content-Security-Policy").orElseThrow();
        assertTrue(csp.contains("default-src 'self'") && csp.contains("frame-ancestors 'none'"), csp);
        assertFalse(csp.contains("unsafe-inline"));
        assertEquals("nosniff", r.headers().firstValue("X-Content-Type-Options").orElseThrow());
        assertEquals("DENY", r.headers().firstValue("X-Frame-Options").orElseThrow());
        assertEquals("no-store", r.headers().firstValue("Cache-Control").orElseThrow());
        String cookie = r.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("HELPDESK=")).findFirst().orElseThrow();
        assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Lax"), cookie);
    }

    @Test
    void requestersCantOpenOtherPeoplesTicketsByTryingNumbers() throws Exception {
        long lucys = raise(lucy, "Lucy's private payroll problem");
        HttpResponse<String> r = as(brian).get("/tickets/" + lucys);
        assertEquals(404, r.statusCode());
        assertFalse(r.body().contains("payroll"));
        assertEquals(200, as(lucy).get("/tickets/" + lucys).statusCode());
        assertEquals(200, as(agent).get("/tickets/" + lucys).statusCode());
    }

    @Test
    void whatPeopleTypeIsShownAsTextNotRunAsCode() throws Exception {
        long id = raise(brian, "<img src=x onerror=alert(1)>");
        String list = as(agent).get("/tickets").body();
        assertTrue(list.contains("&lt;img src=x onerror=alert(1)&gt;"));
        assertFalse(list.contains("<img src=x"));
        String page = as(brian).get("/tickets/" + id).body();
        assertFalse(page.contains("<img src=x"));
    }

    @Test
    void loginOnlyRedirectsWithinTheSite() throws Exception {
        for (String next : new String[]{"//evil.example/", "https://evil.example/", "/\\evil.example"}) {
            Browser b = new Browser();
            b.get("/login");
            HttpResponse<String> r = b.post("/login", Map.of("email", "brian@example.co.ke",
                    "password", TestSupport.PASSWORD, "next", next));
            assertEquals("/", r.headers().firstValue("Location").orElseThrow(), next);
        }
        Browser b = new Browser();
        b.get("/login");
        HttpResponse<String> r = b.post("/login", Map.of("email", "brian@example.co.ke",
                "password", TestSupport.PASSWORD, "next", "/tickets/new"));
        assertEquals("/tickets/new", r.headers().firstValue("Location").orElseThrow());
    }

    @Test
    void aDeactivatedAccountIsLoggedOutAtOnce() throws Exception {
        Browser b = as(brian);
        assertEquals(200, b.get("/tickets").statusCode());
        app.context().users().setActive(admin, brian.id(), false);
        HttpResponse<String> r = b.get("/tickets");
        assertEquals(302, r.statusCode());
        assertTrue(r.headers().firstValue("Location").orElseThrow().startsWith("/login"));
    }

    @Test
    void onlyAdminsReachTheAccountsPages() throws Exception {
        assertEquals(403, as(agent).get("/admin/users").statusCode());
        assertEquals(403, as(brian).get("/admin/users").statusCode());
        Browser a = as(admin);
        assertEquals(200, a.get("/admin/users").statusCode());
        HttpResponse<String> r = a.post("/admin/users", Map.of("name", "Faith Njeri", "email", "faith@example.co.ke",
                "department", "Finance", "role", "requester"));
        assertEquals(302, r.statusCode());
        String page = a.get("/admin/users").body();
        assertTrue(page.contains("Temporary password for"));
        assertFalse(a.get("/admin/users").body().contains("Temporary password for"), "shown once only");
    }

    @Test
    void theCsvExportCantCarryFormulas() throws Exception {
        raise(brian, "=HYPERLINK(\"http://evil.example\",\"Click\")");
        HttpResponse<String> r = as(agent).get("/tickets.csv?status=all");
        assertEquals(200, r.statusCode());
        assertTrue(r.headers().firstValue("Content-Type").orElseThrow().startsWith("text/csv"));
        assertTrue(r.body().contains("\"'=HYPERLINK(\"\"http://evil.example\"\",\"\"Click\"\")\""), r.body());
        assertEquals(403, as(brian).get("/tickets.csv").statusCode());
    }

    @Test
    void healthStaticFilesAndUnknownAddresses() throws Exception {
        Browser b = new Browser();
        HttpResponse<String> h = b.get("/health");
        assertEquals(200, h.statusCode());
        assertEquals("{\"status\":\"ok\"}", h.body());
        HttpResponse<String> css = b.get("/static/app.css");
        assertEquals(200, css.statusCode());
        assertTrue(css.headers().firstValue("Content-Type").orElseThrow().startsWith("text/css"));
        assertEquals(404, b.get("/static/secret.properties").statusCode());
        int traversal = b.get("/static/..%2fpom.xml").statusCode();
        assertTrue(traversal == 400 || traversal == 404, "path tricks get nothing: " + traversal);
        HttpResponse<String> missing = as(brian).get("/no/such/page");
        assertEquals(404, missing.statusCode());
        assertFalse(missing.body().contains("Tomcat"), "no server version on error pages");
    }

    @Test
    void wrongPasswordsLockTheAccountAtTheLoginPage() throws Exception {
        // Its own account: the lock lasts 15 minutes and the app is shared by every test in this class.
        TestSupport.user(db, "locked@example.co.ke", Role.REQUESTER);
        Browser b = new Browser();
        for (int i = 0; i < 5; i++) {
            assertEquals(401, b.login("locked@example.co.ke", "wrong" + i).statusCode());
        }
        HttpResponse<String> r = b.login("locked@example.co.ke", TestSupport.PASSWORD);
        assertEquals(401, r.statusCode());
        assertTrue(r.body().contains("Too many wrong passwords"));
    }

    @Test
    void aTemporaryPasswordMustBeReplacedFirst() throws Exception {
        String temp = app.context().users().create(admin, "faith@example.co.ke", "Faith", Role.REQUESTER, null);
        Browser b = new Browser();
        assertEquals(302, b.login("faith@example.co.ke", temp).statusCode());
        HttpResponse<String> r = b.get("/tickets");
        assertEquals("/account/password", r.headers().firstValue("Location").orElseThrow());
        b.get("/account/password");
        HttpResponse<String> changed = b.post("/account/password", Map.of("current", temp,
                "password", "mangoes in the kitchen at four", "repeat", "mangoes in the kitchen at four"));
        assertEquals(302, changed.statusCode());
        assertEquals(200, b.get("/tickets").statusCode());
    }

    @Test
    void aTicketFromStartToFinish() throws Exception {
        Browser requester = as(brian);
        requester.get("/tickets/new");
        HttpResponse<String> created = requester.post("/tickets/new", Map.of("subject", "Printer jams on every page",
                "description", "The 2nd floor printer.", "priority", "high",
                "category", String.valueOf(TestSupport.category(db, "Printers"))));
        assertEquals(302, created.statusCode());
        String location = created.headers().firstValue("Location").orElseThrow();
        assertTrue(location.matches("/tickets/\\d+"), location);

        Browser it = as(agent);
        it.get(location);
        assertEquals(302, it.post(location + "/comment", Map.of("body", "Cleared a paper jam; try now.",
                "internal", "false", "then", "resolved")).statusCode());
        it.get(location);
        assertEquals(302, it.post(location + "/comment", Map.of("body", "Roller is worn, order a new one.",
                "internal", "true")).statusCode());

        String seen = requester.get(location).body();
        assertTrue(seen.contains("Cleared a paper jam"));
        assertTrue(seen.contains("st-resolved"));
        assertFalse(seen.contains("Roller is worn"), "internal notes stay internal");
        assertTrue(it.get(location).body().contains("Roller is worn"));
    }

    @Test
    void anOutOfDateFormShowsAMessageInsteadOfOverwriting() throws Exception {
        long id = raise(brian, "Monitor flickers");
        Browser one = as(agent);
        one.get("/tickets/" + id);
        String oldCsrf = one.csrf;
        app.context().tickets().assign(admin, id, 0, admin.id());
        HttpResponse<String> r = one.post("/tickets/" + id + "/assign", Map.of("_csrf", oldCsrf, "version", "0",
                "assignee", String.valueOf(agent.id())));
        assertEquals(302, r.statusCode());
        assertTrue(one.get("/tickets/" + id).body().contains("Someone else updated"));
    }
}
