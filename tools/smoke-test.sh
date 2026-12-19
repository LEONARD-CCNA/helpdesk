#!/usr/bin/env bash
# Logs in to a running HelpDesk as the demo agent and checks the main pages, the way a browser would.
set -euo pipefail
base="${1:-http://localhost:8080}"
jar=$(mktemp)
trap 'rm -f "$jar"' EXIT

csrf() { grep -o 'name="_csrf" value="[^"]*"' | head -1 | sed 's/.*value="//; s/"$//'; }

token=$(curl -fsS -c "$jar" -b "$jar" "$base/login" | csrf)
code=$(curl -sS -o /dev/null -w '%{http_code}' -c "$jar" -b "$jar" \
  --data-urlencode "_csrf=$token" --data-urlencode "email=wanjiru@example.co.ke" \
  --data-urlencode "password=helpdesk-demo-2026" "$base/login")
[ "$code" = 302 ] || { echo "login returned $code, expected 302"; exit 1; }

page=$(curl -fsS -c "$jar" -b "$jar" "$base/dashboard")
grep -q "Needs attention" <<<"$page" || { echo "the dashboard didn't load"; exit 1; }
tickets=$(curl -fsS -c "$jar" -b "$jar" "$base/tickets?status=all")
rows=$(grep -c 'class="t-num"' <<<"$tickets" || true)
[ "$rows" -ge 20 ] || { echo "expected the demo tickets, found $rows"; exit 1; }
forged=$(curl -sS -o /dev/null -w '%{http_code}' -c "$jar" -b "$jar" --data "subject=x" "$base/tickets/new")
[ "$forged" = 403 ] || { echo "a form without its CSRF token returned $forged, expected 403"; exit 1; }
echo "Smoke test passed: logged in, dashboard and $rows tickets shown, forged form refused."
