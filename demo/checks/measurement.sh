#!/usr/bin/env bash
# Measurement of tasks T-023 and T-035: start time, memory and response time of the demo over real HTTPS, also with a
# refresh of the access token after its default lifetime (NFR-009, NFR-010, REQ-054). Takes a few minutes.
#
# Needs Docker, curl and Node, but no hosts entries, no trust on the machine and no administrator rights.
# Own material, own Compose project name; demo/.local/material stays untouched. If a demo is already running, the
# measurement aborts. No output names tokens, codes, cookies, passwords, machine or user names.
set -u
umask 077

HERE=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HERE/.." && pwd)
SCRIPT=$DEMO/demo.sh
HELPER=$HERE/oidc.mjs
EXPECTED=17     # Number of checks: a measurement that was aborted must not turn green.
START_LIMIT=120 # seconds (NFR-009)
RESPONSE_LIMIT=1 # second (NFR-009)
LIMIT_MIB=4096  # NFR-010
SAMPLES=10        # calls per sign-in
ISSUER=https://login.example.com/realms/devcafe
APP=https://app.example.com
REDIRECT_URI=$APP/bff/callback

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "ERROR: $p is missing; the measurement skips nothing."; exit 1; }
done
docker compose version >/dev/null 2>&1 || { echo "ERROR: Docker Compose is missing."; exit 1; }
if [ -n "$(docker ps -aq --filter label=com.docker.compose.project=devcafe-demo)" ]; then
  echo "ERROR: A demo is already running (or leftovers of it). Stop it first with demo/demo.sh stop."
  exit 1
fi
if (exec 3<>/dev/tcp/127.0.0.1/443) 2>/dev/null; then
  echo "ERROR: Port 443 on 127.0.0.1 is in use. Is a demo or another program still running?"
  exit 1
fi

cd "$DEMO/.." || exit 1
[ -d demo/.local ] || mkdir -m 700 demo/.local || exit 1
rm -rf demo/.local/pruefung-measurement
mkdir demo/.local/pruefung-measurement || exit 1
W=$DEMO/.local/pruefung-measurement
export COMPOSE_PROJECT_NAME=devcafe-measurement-$$
export DEMO_LOCAL_DIR=$W/local
# The default lifetime of the access token (60 s) is part of what is checked (REQ-054).
unset DEMO_START_TIMEOUT DEMO_TEST_MODE DEMO_ACCESS_TOKEN_SECONDS
M=$DEMO_LOCAL_DIR/material
P=$COMPOSE_PROJECT_NAME

clean_up() {
  local rest
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  cd "$DEMO/.." && rm -rf demo/.local/pruefung-measurement
  rmdir demo/.local 2>/dev/null
}
trap clean_up EXIT
trap 'exit 130' INT TERM

PASSED=0
FAILED=0
ok() { echo "OK $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL $1${2:+: $2}"; FAILED=$((FAILED + 1)); }
assert_equal() { if [ "$2" = "$3" ]; then ok "$1"; else fail "$1" "expected '$3', got '$2'"; fi; }
assert_true() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else fail "$name"; fi; }

# Every request verifies the certificate against the generated certificate authority; never -k.
web() {
  curl --silent --max-time 20 --cacert "$M/ca.crt" \
    --resolve app.example.com:443:127.0.0.1 --resolve login.example.com:443:127.0.0.1 "$@"
}
ids() { docker ps -aq --filter "label=com.docker.compose.project=$P"; }
header_value() { grep -i "^$2:" "$1" | tr -d '\r' | sed 's/^[^:]*: *//'; }
now_ms() { node -e 'process.stdout.write(String(Date.now()))'; }

# ---------- Machine ----------
machine() {
  local system ram
  if command -v sw_vers >/dev/null 2>&1; then
    system="macOS $(sw_vers -productVersion)"
    ram=$(($(sysctl -n hw.memsize) / 1048576))
  else
    system=$(. /etc/os-release 2>/dev/null && printf '%s' "${PRETTY_NAME:-Linux}")
    grep -qi microsoft /proc/version 2>/dev/null && system="$system in WSL2"
    ram=$(awk '/^MemTotal:/ { printf "%d", $2 / 1024 }' /proc/meminfo)
  fi
  echo "Machine: $(getconf _NPROCESSORS_ONLN) CPU cores ($(uname -m)), $ram MiB memory, $system, kernel $(uname -r)"
  echo "Docker: Engine $(docker version --format '{{.Server.Version}}'), Compose $(docker compose version --short)," \
    "available for containers $(($(docker info --format '{{.MemTotal}}') / 1048576)) MiB"
  echo "Date: $(date +%Y-%m-%d)"
}

# ---------- Memory ----------
# Current value of all services according to docker stats. Sets SNAPSHOT (lines) and SNAPSHOT_MIB (sum, 0 on read
# errors).
memory() {
  local lines
  lines=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
  SNAPSHOT_MIB=$(echo "$lines" | awk '{ w = $2; f = 0; if (w ~ /GiB/) f = 1024; else if (w ~ /MiB/) f = 1; else if (w ~ /KiB/) f = 1 / 1024
    if (f == 0) { print 0; bad = 1; exit } sub(/[A-Za-z]+$/, "", w); s += w * f } END { if (!bad) printf "%d", s + 0.5 }')
  SNAPSHOT=$(echo "$lines" | awk -v p="$P-" '{ sub("^" p, ""); sub(/-[0-9]+$/, "", $1); printf "    %-12s %s\n", $1, $2 }' | sort)
}
# Peak per service since its start according to cgroup (including file cache). Sets PEAKS, PEAK_MIB, PEAK_COUNT.
peaks() {
  local c service value
  PEAKS=""
  PEAK_MIB=0
  PEAK_COUNT=0
  for c in $(ids); do
    service=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c")
    value=$(docker exec "$c" cat /sys/fs/cgroup/memory.peak 2>/dev/null)
    case "$value" in "" | *[!0-9]*) continue ;; esac
    value=$((value / 1048576))
    PEAKS="$PEAKS$(printf '    %-12s %s MiB' "$service" "$value")
"
    PEAK_MIB=$((PEAK_MIB + value))
    PEAK_COUNT=$((PEAK_COUNT + 1))
  done
}
within_limit() { [ "$1" -gt 0 ] && [ "$1" -le "$LIMIT_MIB" ]; }

# ---------- Login as a browser without SameSite ----------
sign_in() { # Directory, user, password (invented and documented, demo/keycloak/README.md)
  local d=$1 target out
  mkdir "$d"
  web -D "$d/headers1" -o /dev/null -c "$d/jar" -b "$d/jar" $APP/bff/login
  printf 'url = "%s"\n' "$(header_value "$d/headers1" location)" >"$d/auth"
  web -K "$d/auth" -c "$d/jar" -b "$d/jar" -o "$d/form"
  target=$(node "$HELPER" form <"$d/form")
  [ -n "$target" ] || return 1
  printf 'url = "%s"\n' "$target" >"$d/target"
  out=$(web -K "$d/target" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$2" --data-urlencode "password=$3")
  case "$out" in "$REDIRECT_URI?"*) ;; *) return 1 ;; esac
  printf 'url = "%s"\n' "$out" >"$d/callback"
  [ "$(web -K "$d/callback" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{http_code}')" = 303 ]
}
load_orders() { # Directory: SAMPLES calls; times in $W/times, failures in $W/failed-calls
  local i out
  for i in $(seq 1 $SAMPLES); do
    out=$(web -b "$1/jar" -H 'X-CSRF: 1' -o "$W/response" -w '%{http_code} %{time_total}' $APP/api/bestellungen)
    if [ "${out%% *}" = 200 ] && grep -q '"nummer":' "$W/response"; then
      echo "${out##* }" >>"$W/times"
    else
      echo "${out%% *}" >>"$W/failed-calls"
    fi
  done
}

refreshes() { docker logs "$(docker ps -q --filter "label=com.docker.compose.project=$P" --filter "label=com.docker.compose.service=bff")" 2>&1 | grep -c 'Access token refreshed\.'; }
# Waits until the access token of the last sign-in has expired; the next call has to renew it first.
load_with_refresh() { # Directory of that sign-in
  local before out
  sleep 61
  before=$(refreshes)
  out=$(web -b "$1/jar" -H 'X-CSRF: 1' -o "$W/response" -w '%{http_code} %{time_total}' $APP/api/bestellungen)
  REFRESH_MS=$(node -e 'process.stdout.write(String(Math.round(Number(process.argv[1]) * 1000)))' "${out##* }")
  assert_equal "REQ-054: after 60 s the next call triggers exactly one refresh" "${out%% *} $(($(refreshes) - before))" "200 1"
  assert_true "NFR-009: loading with refresh within $RESPONSE_LIMIT s" test "$REFRESH_MS" -le $((RESPONSE_LIMIT * 1000))
}

# ---------- Run ----------
START_DURATION_MS=0
measure() {
  local out code started d n=0 who values

  out=$(bash "$SCRIPT" setup 2>&1)
  code=$?
  assert_equal "Preparation: setup generates material and images" "$code" 0
  [ "$code" -eq 0 ] || { echo "$out" | tail -n 30 | sed 's/^/    /'; return 1; }

  started=$(now_ms)
  out=$(bash "$SCRIPT" start --skip-host-check 2>&1)
  code=$?
  START_DURATION_MS=$(($(now_ms) - started))
  assert_equal "NFR-009: start reports ready" "$code" 0
  [ "$code" -eq 0 ] || { echo "$out" | tail -n 40 | sed 's/^/    /'; return 1; }
  assert_true "NFR-009: ready within $START_LIMIT s" test "$START_DURATION_MS" -le $((START_LIMIT * 1000))
  assert_equal "Ready: discovery via the gateway answers" \
    "$(web -o /dev/null -w '%{http_code}' "$ISSUER/.well-known/openid-configuration")" 200

  memory
  IDLE=$SNAPSHOT
  IDLE_MIB=$SNAPSHOT_MIB
  assert_true "NFR-010: idle at most $LIMIT_MIB MiB" within_limit "$IDLE_MIB"

  : >"$W/times"
  : >"$W/failed-calls"
  for who in "anna anna-demo-2026" "ben ben-demo-2026" "anna anna-demo-2026" "ben ben-demo-2026"; do
    n=$((n + 1))
    d=$W/login$n
    assert_true "Load: sign-in $n (${who%% *})" sign_in "$d" ${who}
    load_orders "$d"
  done
  assert_equal "Load: all $((n * SAMPLES)) calls of GET /api/bestellungen return orders" \
    "$(grep -c . "$W/times") ok, $(grep -c . "$W/failed-calls") failed" "$((n * SAMPLES)) ok, 0 failed"
  values=$(node -e 'const z=require("node:fs").readFileSync(process.argv[1],"utf8").trim().split("\n").map(Number);
    const s=[...z].sort((a,b)=>a-b),m=s.length>>1,med=s.length%2?s[m]:(s[m-1]+s[m])/2;
    const ms=(x)=>Math.round(x*1000);process.stdout.write(`${z.length} ${ms(z[0])} ${ms(med)} ${ms(s.at(-1))}`)' "$W/times")
  read -r SAMPLE_COUNT FIRST_MS MEDIAN_MS MAX_MS <<<"$values"
  assert_true "NFR-009: every load of the orders within $RESPONSE_LIMIT s" \
    test "${MAX_MS:-999999}" -le $((RESPONSE_LIMIT * 1000))

  memory
  LOAD=$SNAPSHOT
  LOAD_MIB=$SNAPSHOT_MIB
  peaks
  assert_true "NFR-010: at most $LIMIT_MIB MiB after sign-ins and calls" within_limit "$LOAD_MIB"
  assert_equal "NFR-010: peak of all four services read" "$PEAK_COUNT" 4
  # The peaks do not necessarily occur at the same time: their sum is an upper bound.
  assert_true "NFR-010: sum of the peaks at most $LIMIT_MIB MiB" within_limit "$PEAK_MIB"
  assert_equal "No service was restarted or terminated for lack of memory" \
    "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}} {{.State.OOMKilled}}' $(ids) | sort | uniq -c | tr -s ' ' | sed 's/^ //')" \
    "4 healthy 0 false"
  load_with_refresh "$d"
}

STARTED=$SECONDS
IDLE="" IDLE_MIB=0 LOAD="" LOAD_MIB=0 PEAKS="" PEAK_MIB=0 SAMPLE_COUNT=0 FIRST_MS="" MEDIAN_MS="" MAX_MS="" REFRESH_MS=""
machine
measure

echo
echo "Measured values:"
echo "  Start until ready (demo.sh start): $((START_DURATION_MS / 1000)).$((START_DURATION_MS % 1000 / 100)) s (limit $START_LIMIT s)"
echo "  GET /api/bestellungen, $SAMPLE_COUNT calls with a new TLS connection each: first ${FIRST_MS:--} ms," \
  "median ${MEDIAN_MS:--} ms, maximum ${MAX_MS:--} ms (limit $((RESPONSE_LIMIT * 1000)) ms)"
echo "  GET /api/bestellungen with refresh, one call: ${REFRESH_MS:--} ms (limit $((RESPONSE_LIMIT * 1000)) ms)"
printf '  Memory when idle, total %s MiB:\n%s\n' "$IDLE_MIB" "$IDLE"
printf '  Memory after the load, total %s MiB:\n%s\n' "$LOAD_MIB" "$LOAD"
printf '  Peaks since the start (cgroup), sum %s MiB (limit %s MiB):\n%s' "$PEAK_MIB" "$LIMIT_MIB" "$PEAKS"
echo "Duration of the measurement: $((SECONDS - STARTED)) s"
echo "$PASSED passed, $FAILED failed, expected $EXPECTED"
if [ "$FAILED" -ne 0 ] || [ "$PASSED" -ne "$EXPECTED" ]; then
  echo "Check FAILED."
  exit 1
fi
echo "All checks passed."
