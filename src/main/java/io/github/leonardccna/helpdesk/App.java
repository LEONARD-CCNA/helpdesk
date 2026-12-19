package io.github.leonardccna.helpdesk;

import io.github.leonardccna.helpdesk.db.Db;
import io.github.leonardccna.helpdesk.db.Migrations;
import io.github.leonardccna.helpdesk.domain.Sla;
import io.github.leonardccna.helpdesk.security.LoginThrottle;
import io.github.leonardccna.helpdesk.security.Passwords;
import io.github.leonardccna.helpdesk.service.TicketService;
import io.github.leonardccna.helpdesk.service.UserService;
import io.github.leonardccna.helpdesk.web.AccountServlets;
import io.github.leonardccna.helpdesk.web.AdminServlet;
import io.github.leonardccna.helpdesk.web.AppContext;
import io.github.leonardccna.helpdesk.web.Filters;
import io.github.leonardccna.helpdesk.web.StaticFiles;
import io.github.leonardccna.helpdesk.web.TicketServlets;
import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServlet;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.connector.Connector;
import org.apache.catalina.core.StandardHost;
import org.apache.catalina.startup.Tomcat;
import org.apache.tomcat.util.descriptor.web.FilterDef;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.apache.tomcat.util.http.Rfc6265CookieProcessor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Starts HelpDesk: database, services, then Tomcat with every servlet and filter registered in code. */
public final class App implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(App.class.getName());

    private final Config config;
    private final Db db;
    private final Tomcat tomcat;
    private final ScheduledExecutorService scheduler;
    private final AppContext context;

    private App(Config config, Db db, Passwords passwords) throws IOException, LifecycleException {
        this.config = config;
        this.db = db;
        Migrations.run(db);
        Sla sla = new Sla(config.hours());
        UserService users = new UserService(db, passwords, new LoginThrottle(config.clock()), config.clock());
        TicketService tickets = new TicketService(db, sla, config.clock(), config.autoCloseDays());
        users.bootstrapAdmin(config.adminEmail(), config.adminPassword());
        if (config.demo()) {
            DemoData.loadIfEmpty(db, passwords, sla, config.clock().instant());
        }
        this.context = new AppContext(config, db, users, tickets, StaticFiles.version());
        this.tomcat = tomcat(config, context);
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "auto-close");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                int n = tickets.autoClose();
                if (n > 0) {
                    LOG.info("Closed " + n + " resolved ticket(s) automatically");
                }
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Automatic closing failed; will try again", e);
            }
        }, 1, 10, TimeUnit.MINUTES);
    }

    /** Starts the app with these settings. Tests use this with a port of 0 to get a free one. */
    public static App start(Config config) throws IOException, LifecycleException {
        return start(config, Db.connect(config.dbUrl(), config.dbUser(), config.dbPassword()), new Passwords());
    }

    public static App start(Config config, Db db, Passwords passwords) throws IOException, LifecycleException {
        App app = new App(config, db, passwords);
        app.tomcat.start();
        LOG.info("HelpDesk is running on port " + app.port() + " (" + config + ")");
        return app;
    }

    public int port() {
        return tomcat.getConnector().getLocalPort();
    }

    public AppContext context() {
        return context;
    }

    private static Tomcat tomcat(Config config, AppContext app) throws IOException {
        Path base = Files.createTempDirectory("helpdesk-tomcat");
        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(base.toString());
        Connector connector = new Connector();
        connector.setPort(config.port());
        connector.setProperty("maxPostSize", String.valueOf(256 * 1024));
        connector.setProperty("maxParameterCount", "100");
        if (config.secureCookies()) {
            // Behind an HTTPS proxy: mark session cookies Secure.
            connector.setSecure(true);
            connector.setScheme("https");
        }
        tomcat.setConnector(connector);

        // Tomcat's own error pages show its version; ours don't.
        StandardHost host = (StandardHost) tomcat.getHost();
        host.setErrorReportValveClass(QuietErrors.class.getName());

        Context ctx = tomcat.addContext("", base.toString());
        ctx.setSessionTimeout(60);
        ctx.setUseHttpOnly(true);
        Rfc6265CookieProcessor cookies = new Rfc6265CookieProcessor();
        cookies.setSameSiteCookies("lax");
        ctx.setCookieProcessor(cookies);
        ctx.setSessionCookieName("HELPDESK");

        filter(ctx, "headers", new Filters.SecurityHeaders(config.secureCookies()));
        filter(ctx, "csrf", new Filters.CsrfCheck());
        filter(ctx, "login", new Filters.Login(app));

        servlet(ctx, "home", new AccountServlets.Home(app), "");
        servlet(ctx, "login", new AccountServlets.LoginPage(app), "/login");
        servlet(ctx, "logout", new AccountServlets.Logout(app), "/logout");
        servlet(ctx, "password", new AccountServlets.Password(app), "/account/password");
        servlet(ctx, "dashboard", new TicketServlets.Dashboard(app), "/dashboard");
        servlet(ctx, "tickets", new TicketServlets.Tickets(app), "/tickets", "/tickets/*");
        servlet(ctx, "export", new TicketServlets.Export(app), "/tickets.csv");
        servlet(ctx, "admin", new AdminServlet(app), "/admin/users", "/admin/users/*");
        servlet(ctx, "static", new StaticFiles(), "/static/*");
        servlet(ctx, "health", new StaticFiles.Health(app), "/health");
        servlet(ctx, "notfound", new StaticFiles.NotFound(app), "/");
        return tomcat;
    }

    private static void filter(Context ctx, String name, Filter filter) {
        FilterDef def = new FilterDef();
        def.setFilterName(name);
        def.setFilter(filter);
        ctx.addFilterDef(def);
        FilterMap map = new FilterMap();
        map.setFilterName(name);
        map.addURLPattern("/*");
        ctx.addFilterMap(map);
    }

    private static void servlet(Context ctx, String name, HttpServlet servlet, String... patterns) {
        Tomcat.addServlet(ctx, name, servlet);
        for (String p : patterns) {
            ctx.addServletMapping(p, name);
        }
    }

    /** Tomcat's error valve, with its version number and stack traces turned off. */
    public static final class QuietErrors extends org.apache.catalina.valves.ErrorReportValve {
        public QuietErrors() {
            setShowReport(false);
            setShowServerInfo(false);
        }
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        try {
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException e) {
            LOG.log(Level.WARNING, "Tomcat didn't stop cleanly", e);
        }
        db.close();
    }

    public static void main(String[] args) throws Exception {
        Config config = Config.fromEnvironment();
        App app = start(config);
        Runtime.getRuntime().addShutdownHook(new Thread(app::close, "shutdown"));
        app.tomcat.getServer().await();
    }
}
