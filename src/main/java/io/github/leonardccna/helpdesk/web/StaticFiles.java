package io.github.leonardccna.helpdesk.web;

import io.github.leonardccna.helpdesk.service.Problem;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;

/** The stylesheet, fonts and icon, the small health check, and the 404 page for everything else. */
public final class StaticFiles extends HttpServlet {
    /** Only these files are served: a fixed list means no path tricks can reach anything else. */
    private static final Map<String, String> FILES = new LinkedHashMap<>();

    static {
        FILES.put("app.css", "text/css; charset=UTF-8");
        FILES.put("favicon.svg", "image/svg+xml");
        FILES.put("archivo.woff", "font/woff");
        FILES.put("OFL.txt", "text/plain; charset=UTF-8");
    }

    private static volatile String version;

    /** A short hash of the stylesheet, added to its URL so browsers fetch a new one after an upgrade. */
    public static String version() {
        String v = version;
        if (v == null) {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                for (String f : FILES.keySet()) {
                    md.update(read(f));
                }
                v = HexFormat.of().formatHex(md.digest()).substring(0, 10);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            version = v;
        }
        return v;
    }

    private static byte[] read(String name) {
        try (InputStream in = StaticFiles.class.getResourceAsStream("/static/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing static file " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        String name = req.getPathInfo() == null ? "" : req.getPathInfo().substring(1);
        String type = FILES.get(name);
        if (type == null) {
            res.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        byte[] body = read(name);
        res.setContentType(type);
        res.setContentLength(body.length);
        res.setHeader("Cache-Control", req.getParameter("v") != null ? "public, max-age=31536000, immutable"
                : "public, max-age=3600");
        try (OutputStream out = res.getOutputStream()) {
            out.write(body);
        }
    }

    /** {@code /health}: 200 when the database answers, 503 when it doesn't. For Docker and load balancers. */
    public static final class Health extends HttpServlet {
        private final transient AppContext app;

        public Health(AppContext app) {
            this.app = app;
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
            boolean ok = app.db().healthy();
            res.setStatus(ok ? 200 : 503);
            res.setContentType("application/json");
            res.getOutputStream().write((ok ? "{\"status\":\"ok\"}" : "{\"status\":\"database unavailable\"}")
                    .getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Every address that isn't a page. */
    public static final class NotFound extends Page {
        public NotFound(AppContext app) {
            super(app);
        }

        @Override
        protected void doGet(HttpServletRequest req, HttpServletResponse res) {
            throw new Problem.NotFound("There's no page at this address. Check the link, or start from the home page.");
        }

        @Override
        protected void doPost(HttpServletRequest req, HttpServletResponse res) {
            throw new Problem.NotFound("There's no page at this address.");
        }
    }
}
