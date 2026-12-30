#!/usr/bin/env bash
# Smoke test for the running stack (docker compose up with the CI override).
# Checks the UI and API through nginx, the security rules of the compose file,
# and an upload + verify round trip through rclone into a fake bucket.
set -euo pipefail

BASE="${BASE_URL:-http://localhost:8088}"
COMPOSE=(docker compose --env-file "${ENV_FILE:-.env}" -f docker-compose.yaml -f .github/ci/docker-compose.ci.yaml)

fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "ok   $*"; }

wait_for() { # url, jq filter that must be true, seconds
  for _ in $(seq 1 "$3"); do
    if curl -sf "$1" | jq -e "$2" >/dev/null 2>&1; then return 0; fi
    sleep 1
  done
  return 1
}

# --- Stack is up -------------------------------------------------------------
wait_for "$BASE/api/status" '.rcloneOk == true' 180 \
  || fail "backend never reported rclone OK: $(curl -s "$BASE/api/status")"
pass "backend up, rclone config loads and remote exists"

curl -sf "$BASE/healthz" | grep -q ok || fail "nginx /healthz"
curl -sf "$BASE/" | grep -q "<title>GameVault</title>" || fail "UI index.html not served"
curl -sf "$BASE/#/consoles/1" >/dev/null || fail "SPA route"
pass "UI served by nginx"

# --- Compose security rules ---------------------------------------------------
# Services with a port bound on the host (EXPOSE alone shows PublishedPort 0)
published=$("${COMPOSE[@]}" ps --format json | jq -s -c \
  '[flatten[] | select([.Publishers[]? | select(.PublishedPort > 0)] | length > 0) | .Service] | unique')
[ "$published" = '["frontend"]' ] || fail "only frontend may publish a port, got: $published"
pass "only nginx is published (rclone RC and backend are internal)"

[ "$("${COMPOSE[@]}" exec -T backend id -u)" = "10001" ] || fail "backend not running as uid 10001"
if "${COMPOSE[@]}" exec -T backend sh -c 'touch /data/x' 2>/dev/null; then fail "games folder is writable"; fi
pass "backend is non-root and games folder is read-only"

# --- Scan ---------------------------------------------------------------------
consoles=$(curl -sf "$BASE/api/consoles")
[ "$(jq length <<<"$consoles")" -eq 5 ] || fail "expected 5 consoles, got: $(jq -c 'map(.name)' <<<"$consoles")"
[ "$(jq '[.[] | select(.name == "3ds")][0].groups | length' <<<"$consoles")" -eq 2 ] \
  || fail "3ds should have USA/Europe groups (GAME_DEPTHS=3ds=2)"
pass "scan found 5 consoles, 3ds grouped by depth"

ps2=$(jq '[.[] | select(.name == "ps2")][0].id' <<<"$consoles")

# --- Upload + verify round trip -------------------------------------------------
run_job() { # consoleId, path (or null), action -> prints final job JSON
  local body id
  body=$(jq -nc --argjson c "$1" --argjson p "$2" --arg a "$3" '{consoleId: $c, path: $p, action: $a}')
  id=$(curl -sf -H 'Content-Type: application/json' -X POST "$BASE/api/sync-runs" -d "$body" | jq .id)
  wait_for "$BASE/api/sync-runs/$id" '.status != "queued" and .status != "running"' 120 \
    || fail "job $id did not finish"
  curl -sf "$BASE/api/sync-runs/$id"
}

GAME="Sample Puzzle.chd" # a ps2 game from scripts/make-test-games.sh

job=$(run_job "$ps2" "$(jq -n --arg p "$GAME" '$p')" upload)
jq -e '.status == "succeeded" and .uploaded == 1 and .verified == 1' <<<"$job" >/dev/null \
  || fail "upload of one file: $(jq -c . <<<"$job")"
[ -f "ci-b2/ps2/$GAME" ] || fail "uploaded file missing from fake bucket"
pass "file upload went through rclone and verified by SHA-1"

job=$(run_job "$ps2" null verify)
jq -e '.status == "succeeded" and .verified == 1 and .notSynced == 4' <<<"$job" >/dev/null \
  || fail "console verify: $(jq -c . <<<"$job")"
pass "console verify: 1 verified, 4 not in B2"

# A corrupted backup must be reported and never overwritten
# (written via the rclone container: files it uploaded belong to root)
"${COMPOSE[@]}" exec -T rclone sh -c "printf corrupt | dd of='/b2/ps2/$GAME' conv=notrunc 2>/dev/null"
before=$(sha1sum "ci-b2/ps2/$GAME")
job=$(run_job "$ps2" null upload)
jq -e '.mismatched == 1 and .uploaded == 4' <<<"$job" >/dev/null || fail "mismatch handling: $(jq -c . <<<"$job")"
[ "$(sha1sum "ci-b2/ps2/$GAME")" = "$before" ] || fail "mismatched file in B2 was overwritten"
pass "mismatch reported and not overwritten; missing files uploaded"

echo "All smoke tests passed."
