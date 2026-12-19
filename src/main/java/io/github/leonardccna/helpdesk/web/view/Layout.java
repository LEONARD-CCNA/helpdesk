package io.github.leonardccna.helpdesk.web.view;

import io.github.leonardccna.helpdesk.domain.Records.User;
import io.github.leonardccna.helpdesk.domain.Role;

import java.util.ArrayList;
import java.util.List;

/** The frame around every page: header, navigation, messages. */
public final class Layout {
    private Layout() {
    }

    /** What every page needs to know about the request. */
    public record Ctx(User user, String csrf, String flash, boolean flashIsError, String section, Fmt fmt,
                      String assetVersion, boolean demo) {
    }

    public static Html csrf(Ctx ctx) {
        return Html.of("<input type=\"hidden\" name=\"_csrf\" value=\"{}\">", ctx.csrf());
    }

    public static Html page(Ctx ctx, String title, Html body) {
        return Html.of("""
                <!doctype html>
                <html lang="en">
                <head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>{} | HelpDesk</title>
                <link rel="stylesheet" href="/static/app.css?v={}">
                <link rel="icon" href="/static/favicon.svg" type="image/svg+xml">
                </head>
                <body>
                <a class="skip" href="#main">Skip to content</a>
                {}
                <main id="main" class="wrap">
                {}
                {}
                </main>
                </body>
                </html>
                """, title, ctx.assetVersion(), header(ctx), flash(ctx), body);
    }

    private static Html header(Ctx ctx) {
        User u = ctx.user();
        if (u == null) {
            return Html.EMPTY;
        }
        List<Html> links = new ArrayList<>();
        if (u.role().isStaff()) {
            links.add(link(ctx, "dashboard", "/dashboard", "Dashboard"));
            links.add(link(ctx, "tickets", "/tickets", "Tickets"));
        } else {
            links.add(link(ctx, "tickets", "/tickets", "My tickets"));
        }
        links.add(link(ctx, "new", "/tickets/new", "New ticket"));
        if (u.role() == Role.ADMIN) {
            links.add(link(ctx, "accounts", "/admin/users", "Accounts"));
        }
        return Html.of("""
                <header class="bar">
                  <div class="wrap bar-in">
                    <a class="mark" href="/">{}<span>HelpDesk</span></a>
                    <nav class="nav" aria-label="Main">{}</nav>
                    <div class="who">
                      <span class="who-name">{}<small>{}</small></span>
                      <a href="/account/password">Password</a>
                      <form method="post" action="/logout">{}<button type="submit" class="linkish">Log out</button></form>
                    </div>
                  </div>
                </header>
                """, mark(), Html.join(links), u.name(), u.role().label(), csrf(ctx));
    }

    private static Html link(Ctx ctx, String section, String href, String label) {
        return section.equals(ctx.section())
                ? Html.of("<a href=\"{}\" aria-current=\"page\">{}</a>", href, label)
                : Html.of("<a href=\"{}\">{}</a>", href, label);
    }

    /** The product mark: a ticket stub with a notch. */
    public static Html mark() {
        return Html.raw("<svg class=\"mark-svg\" viewBox=\"0 0 32 32\" aria-hidden=\"true\"><path d=\"M4 8a2 2 0 0 1 2-2h20"
                + "a2 2 0 0 1 2 2v4a4 4 0 0 0 0 8v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-4a4 4 0 0 0 0-8z\" fill=\"currentColor\"/>"
                + "<path d=\"M12 10v12\" stroke=\"#13202c\" stroke-width=\"2\" stroke-dasharray=\"2 2\"/></svg>");
    }

    private static Html flash(Ctx ctx) {
        if (ctx.flash() == null || ctx.flash().isBlank()) {
            return Html.EMPTY;
        }
        return Html.of("<p class=\"flash {}\" role=\"{}\">{}</p>",
                ctx.flashIsError() ? "flash-error" : "flash-ok", ctx.flashIsError() ? "alert" : "status", ctx.flash());
    }
}
