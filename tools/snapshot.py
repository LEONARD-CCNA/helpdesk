#!/usr/bin/env python3
"""Saves a click-through copy of a running HelpDesk demo as static pages, for GitHub Pages.

Start the app with the demo office and a fixed clock, so the pages come out the same every time:

    HELPDESK_DEMO=true HELPDESK_FIXED_TIME=2026-12-18T11:40:00Z ... java -jar target/helpdesk.jar

then run:  python3 tools/snapshot.py http://localhost:8080 docs/demo

Links between saved pages are rewritten to point at each other; buttons stop submitting; every page gets a
banner saying it's a static copy. Uses only the Python standard library.
"""
import html
import http.cookiejar
import os
import re
import shutil
import sys
import urllib.parse
import urllib.request

PASSWORD = "helpdesk-demo-2026"
BANNER = ('<div class="static-banner"><p>This is a saved copy of HelpDesk with demo data, so buttons and forms '
          'don\'t do anything. <a href="../index.html">Read about the project</a> or '
          '<a href="https://github.com/LEONARD-CCNA/helpdesk#run-it">run it yourself</a>.</p>'
          '<p class="static-roles">Viewing as {who}. Switch to {other}.</p></div>')


class Session:
    def __init__(self, base):
        self.base = base
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))

    def get(self, path):
        with self.opener.open(self.base + path) as r:
            return r.read().decode("utf-8")

    def login(self, email):
        page = self.get("/login")
        token = re.search(r'name="_csrf" value="([^"]+)"', page).group(1)
        data = urllib.parse.urlencode({"_csrf": token, "email": email, "password": PASSWORD}).encode()
        self.opener.open(self.base + "/login", data).read()


def rewrite(page, names, banner):
    """Points links at saved pages and turns the forms off."""
    def href(m):
        attr, url = m.group(1), html.unescape(m.group(2))
        path = url.split("?")[0].split("#")[0]
        if path.startswith("/static/"):
            return f'{attr}="static/{path[len("/static/"):]}"'
        if path in names:
            return f'{attr}="{names[path]}"'
        if url.startswith("http"):
            return m.group(0)
        if path.startswith("/tickets") and "/tickets" in names:
            return f'{attr}="{names["/tickets"]}"'
        return f'{attr}="#"'

    page = re.sub(r'(href|src)="([^"]*)"', href, page)
    page = re.sub(r'<form ([^>]*?)action="[^"]*"', r'<form \1action="#"', page)
    page = page.replace('type="submit"', 'type="button"')
    page = page.replace('<link rel="icon"', '<link rel="stylesheet" href="static/demo.css">\n<link rel="icon"', 1)
    return re.sub(r'(<body>)', r'\1\n' + banner, page, count=1)


def main():
    base = sys.argv[1] if len(sys.argv) > 1 else "http://localhost:8080"
    out = sys.argv[2] if len(sys.argv) > 2 else "docs/demo"
    if os.path.isdir(out):
        shutil.rmtree(out)
    os.makedirs(os.path.join(out, "static"))

    agent = Session(base)
    agent.login("wanjiru@example.co.ke")
    listing = agent.get("/tickets?status=all")
    ids = sorted({int(n) for n in re.findall(r'href="/tickets/(\d+)"', listing)}
                 | {int(n) for n in re.findall(r'href="/tickets/(\d+)"', agent.get("/tickets?status=all&page=2"))})

    staff_names = {"/": "index.html", "/dashboard": "index.html", "/tickets": "tickets.html",
                   "/tickets/new": "new.html", "/admin/users": "accounts.html"}
    staff_names.update({f"/tickets/{i}": f"ticket-{i}.html" for i in ids})
    brian = Session(base)
    brian.login("brian@example.co.ke")
    brian_ids = sorted({int(n) for n in re.findall(r'href="/tickets/(\d+)"', brian.get("/tickets?status=all"))})
    staff_role = 'Wanjiru, an IT agent'
    staff_banner = BANNER.format(who=staff_role, other='<a href="brian-tickets.html">Brian from Finance, who raises tickets</a>')
    req_banner = BANNER.format(who='Brian from Finance, who raises tickets',
                               other='<a href="index.html">Wanjiru, an IT agent</a>')
    req_names = {"/": "brian-tickets.html", "/tickets": "brian-tickets.html", "/tickets/new": "brian-new.html"}
    req_names.update({f"/tickets/{i}": f"brian-ticket-{i}.html" for i in brian_ids})

    def save(name, page):
        with open(os.path.join(out, name), "w", encoding="utf-8") as f:
            f.write(page)

    save("index.html", rewrite(agent.get("/dashboard"), staff_names, staff_banner))
    save("tickets.html", rewrite(agent.get("/tickets?status=all&sort=updated"), staff_names, staff_banner))
    save("new.html", rewrite(agent.get("/tickets/new"), staff_names, staff_banner))
    for i in ids:
        save(f"ticket-{i}.html", rewrite(agent.get(f"/tickets/{i}"), staff_names, staff_banner))

    admin = Session(base)
    admin.login("admin@example.co.ke")
    admin_banner = BANNER.format(who="an admin", other='<a href="index.html">Wanjiru, an IT agent</a>')
    save("accounts.html", rewrite(admin.get("/admin/users"), staff_names, admin_banner))

    save("brian-tickets.html", rewrite(brian.get("/tickets?status=all"), req_names, req_banner))
    save("brian-new.html", rewrite(brian.get("/tickets/new"), req_names, req_banner))
    for i in brian_ids:
        save(f"brian-ticket-{i}.html", rewrite(brian.get(f"/tickets/{i}"), req_names, req_banner))

    for f in ("app.css", "favicon.svg", "archivo.woff", "OFL.txt"):
        with urllib.request.urlopen(f"{base}/static/{f}") as r, open(os.path.join(out, "static", f), "wb") as w:
            w.write(r.read())
    shutil.copy(os.path.join(os.path.dirname(__file__), "demo.css"), os.path.join(out, "static", "demo.css"))
    print(f"Saved {len(ids)} tickets as IT sees them and {len(brian_ids)} as Brian does, to {out}")


if __name__ == "__main__":
    main()
