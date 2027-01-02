#!/usr/bin/env bash
# Gate of task T-021: "demo.sh start" brings Keycloak up behind the HTTPS gateway
# (REQ-050, REQ-054, NFR-010, NFR-014, NFR-017). Since T-022 BFF and order API run as well: start, hardening and
# resources are checked here, login and API call in walking-skeleton.sh.
#
# Needs Docker, curl and Node on the machine, but no hosts entries, no trust on the machine and no
# administrator rights: curl resolves the names with --resolve and verifies the certificate with --cacert.
# Own material, own Compose project name; demo/.local/material stays untouched. If a demo is already running, the
# check aborts. No output names tokens, codes, cookies or passwords.
#
# At the first failed check while containers exist, their states and logs are saved (redacted) to a new directory
# under $TMPDIR, because the containers are removed later. The output names the directory.
set -u
umask 077

HERE=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HERE/.." && pwd)
SCRIPT=$DEMO/demo.sh
HELPER=$HERE/oidc.mjs
NGINX=nginx@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
IMAGES="devcafe-demo/keycloak:local devcafe-demo/gateway:local devcafe-demo/bff:local devcafe-demo/order-api:local devcafe-demo/certificate:local"
EXPECTED=186 # Number of checks: a group that was aborted must not turn green.
ISSUER=https://login.example.com/realms/devcafe
OIDC=$ISSUER/protocol/openid-connect
REDIRECT_URI=https://app.example.com/bff/callback
LOGOUT_TARGET=https://app.example.com/
CLIENT=bestell-bff
# Invented user with documented password (demo/keycloak/README.md).
USER_NAME=anna
PASSWORD=anna-demo-2026

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "ERROR: $p is missing; the check skips nothing."; exit 1; }
done
docker compose version >/dev/null 2>&1 || { echo "ERROR: Docker Compose is missing."; exit 1; }
docker image inspect "$NGINX" >/dev/null 2>&1 || { echo "ERROR: Image not present locally: $NGINX"; exit 1; }
if [ -n "$(docker ps -aq --filter label=com.docker.compose.project=devcafe-demo)" ]; then
  echo "ERROR: A demo is already running (or leftovers of it). Stop it first with demo/demo.sh stop."
  exit 1
fi
if (exec 3<>/dev/tcp/127.0.0.1/443) 2>/dev/null; then
  echo "ERROR: Port 443 on 127.0.0.1 is in use. Is a demo or another program still running?"
  exit 1
fi

# Working directory at a fixed place that Git ignores: this way the cleanup only deletes a literal path.
cd "$DEMO/.." || exit 1
[ -d demo/.local ] || mkdir -m 700 demo/.local || exit 1
rm -rf demo/.local/check-operations
mkdir demo/.local/check-operations || exit 1
W=$DEMO/.local/check-operations
export COMPOSE_PROJECT_NAME=devcafe-test-$$
export DEMO_LOCAL_DIR=$W/local
unset DEMO_ACCESS_TOKEN_SECONDS DEMO_START_TIMEOUT DEMO_TEST_MODE
M=$DEMO_LOCAL_DIR/material
P=$COMPOSE_PROJECT_NAME

backup_name() { echo "devcafe-test/backup-$$:$(echo "$1" | tr '/:' '--')"; }
back_up_images() { local i; for i in $IMAGES; do docker tag "$i" "$(backup_name "$i")" || return 1; done; }
restore_images() {
  local i s
  for i in $IMAGES; do
    s=$(backup_name "$i")
    docker image inspect "$s" >/dev/null 2>&1 || continue
    docker image inspect "$i" >/dev/null 2>&1 || docker tag "$s" "$i"
    docker image rm "$s" >/dev/null 2>&1
  done
}
clean_up() {
  local rest
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  restore_images
  cd "$DEMO/.." && rm -rf demo/.local/check-operations
  rmdir demo/.local 2>/dev/null
}
trap clean_up EXIT
trap 'exit 130' INT TERM

PASSED=0
FAILED=0
ok() { echo "OK $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL $1${2:+: $2}"; FAILED=$((FAILED + 1)); save_diagnostics; }
assert_equal() { if [ "$2" = "$3" ]; then ok "$1"; else fail "$1" "expected '$3', got '$2'"; fi; }
assert_contains() { case "$2" in *"$3"*) ok "$1" ;; *) fail "$1" "'$3' is missing" ;; esac; }
assert_no_text() { case "$2" in *"$3"*) fail "$1" "unexpected text present" ;; *) ok "$1" ;; esac; }
assert_true() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else fail "$name"; fi; }
assert_false() { local name=$1; shift; if "$@" >/dev/null 2>&1; then fail "$name"; else ok "$name"; fi; }

helper() { node "$HELPER" "$@"; }
# Every request verifies the certificate against the generated certificate authority; never -k.
web() {
  curl --silent --max-time 20 --cacert "$M/ca.crt" \
    --resolve app.example.com:443:127.0.0.1 --resolve login.example.com:443:127.0.0.1 "$@"
}
status() { web -o /dev/null -w '%{http_code}' --path-as-is "$@"; }
ids() { docker ps -aq --filter "label=com.docker.compose.project=$P"; }
network_ids() { docker network ls -q --filter "label=com.docker.compose.project=$P"; }
service_id() { docker ps -aq --filter "label=com.docker.compose.project=$P" --filter "label=com.docker.compose.service=$1"; }

# ---------- Diagnostics ----------
DIAG=""
# Log lines without secrets, passwords, codes and tokens.
redact() {
  local line value
  while IFS= read -r line; do
    for value in "${CLIENT_SECRET:-}" "${ADMIN_PASSWORD:-}" "$PASSWORD"; do
      [ -n "$value" ] && line=${line//"$value"/***}
    done
    printf '%s\n' "$line"
  done | sed -E 's/((password|secret|token|code|session_code|id_token_hint)=)[^&" ]+/\1***/g; s/eyJ[A-Za-z0-9._-]+/***/g'
}
# Only once, and only while there is something to look at. Never changes the counts.
save_diagnostics() {
  local c name state
  [ -z "$DIAG" ] && [ -n "$(ids)" ] || return 0
  DIAG=$(mktemp -d "${TMPDIR:-/tmp}/devcafe-check-operations.XXXXXX") || return 0
  echo "DIAGNOSTICS: container states and logs are saved in $DIAG"
  for c in $(ids); do
    name=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c")
    state=$(docker inspect -f '{{.State.Status}}, exit code {{.State.ExitCode}}, OOM killed {{.State.OOMKilled}}, restarts {{.RestartCount}}' "$c")
    echo "DIAGNOSTICS: $name: $state" | tee -a "$DIAG/states"
    docker logs --timestamps --tail 500 "$c" 2>&1 | redact >"$DIAG/$name.log"
    docker inspect -f '{{if .State.Health}}{{range .State.Health.Log}}{{.Start}} {{.ExitCode}} {{.Output}}{{println}}{{end}}{{end}}' "$c" 2>&1 |
      redact >"$DIAG/$name.health"
  done
}

# Replacement for docker: records every call and refuses pulling and building.
mkdir "$W/bin-offline"
cat >"$W/bin-offline/docker" <<EOF
#!/bin/sh
echo "\$*" >>"$W/docker-calls"
for a in "\$@"; do
  case "\$a" in pull | build | buildx | login | search) echo "network access denied: \$a" >&2; echo "\$*" >>"$W/network-attempt"; exit 1 ;; esac
done
exec "$(command -v docker)" "\$@"
EOF
chmod 700 "$W/bin-offline/docker"

start() { PATH="$W/bin-offline:$PATH" bash "$SCRIPT" start "$@" 2>&1; }

# ---------- Preparation ----------
prepare() {
  local out code started=$SECONDS i
  out=$(bash "$SCRIPT" setup 2>&1)
  code=$?
  SETUP_DURATION=$((SECONDS - started))
  assert_equal "REQ-050: setup prepares everything for the start" "$code" 0
  [ "$code" -eq 0 ] || { echo "$out" | tail -n 30 | sed 's/^/    /'; return 1; }
  for i in $IMAGES; do assert_true "REQ-050: setup has built $i" docker image inspect "$i"; done
  CLIENT_SECRET=$(cat "$M/client-secret")
  ADMIN_PASSWORD=$(cat "$M/admin-password")
  assert_true "NFR-012: secrets are available for the check" test "${#CLIENT_SECRET}${#ADMIN_PASSWORD}" = 6464
}

# ---------- Nothing is skipped without an option; test mode never starts ----------
host_check_cases() {
  local out
  printf '127.0.0.1 localhost\n' >"$W/hosts-empty"
  test_mode() {
    DEMO_TEST_MODE=1 DEMO_TEST_PLATFORM=linux DEMO_TEST_HOSTS="$W/hosts-empty" DEMO_TEST_TRUST_FILE="$W/hosts-empty" \
      bash "$SCRIPT" start "$@" 2>&1
  }
  out=$(test_mode)
  assert_equal "REQ-050: without option the host check is not skipped" "$?" 1
  assert_contains "REQ-050: without option: hosts entry checked" "$out" "Hosts-Eintrag für app.example.com fehlt"
  assert_contains "REQ-050: without option: trust checked" "$out" "nicht als vertrauenswürdig"
  out=$(test_mode --skip-host-check)
  assert_equal "REQ-050: test mode ends without services" "$?" 3
  assert_contains "REQ-050: --skip-host-check warns clearly" "$out" "WARNUNG"
  assert_no_text "REQ-050: --skip-host-check only skips hosts and trust" "$out" "URSACHE"
  assert_equal "REQ-050: test mode never starts containers" "$(ids)" ""
  bash "$SCRIPT" start --gibtesnicht >/dev/null 2>&1
  assert_equal "REQ-050: unknown option is a wrong usage" "$?" 2
}

# ---------- Causes of this task ----------
missing_image() {
  local out code i=devcafe-demo/gateway:local
  back_up_images || { fail "REQ-050: back up images for the check"; return 1; }
  docker image rm "$i" >/dev/null 2>&1
  out=$(start --skip-host-check)
  code=$?
  assert_equal "REQ-050: missing image: error status" "$code" 1
  assert_contains "REQ-050: missing image: names the image" "$out" "$i"
  assert_contains "REQ-050: missing image: names the remedy" "$out" "demo/demo.sh setup"
  assert_equal "REQ-050: missing image: nothing started" "$(ids)" ""
  assert_false "REQ-050: missing image is neither pulled nor built" docker image inspect "$i"
  restore_images
}

startup_timeout() {
  local out code
  out=$(DEMO_START_TIMEOUT=4 start --skip-host-check)
  code=$?
  assert_equal "REQ-050: not ready: error status" "$code" 1
  assert_contains "REQ-050: not ready: names the service" "$out" "Dienst keycloak"
  assert_contains "REQ-050: not ready: shows a log excerpt" "$out" "Logauszug"
  assert_no_text "NFR-012: log excerpt without client secret" "$out" "$CLIENT_SECRET"
  assert_no_text "NFR-012: log excerpt without admin password" "$out" "$ADMIN_PASSWORD"
  assert_equal "REQ-050: not ready: containers cleaned up" "$(ids)" ""
  assert_equal "REQ-050: not ready: networks cleaned up" "$(network_ids)" ""
  out=$(DEMO_ACCESS_TOKEN_SECONDS=many start --skip-host-check)
  assert_equal "REQ-054: invalid lifetime is rejected" "$?" 1
  assert_contains "REQ-054: invalid lifetime: names the variable" "$out" "DEMO_ACCESS_TOKEN_SECONDS"
}

# ---------- Abort during the start ----------
# Replacement for docker: "compose up" is a long-running process with its own PID, "compose down" notes whether that
# process is still alive at that moment. Everything else goes to Docker. No containers are created.
up_finished() { [ -s "$W/up-pid" ] && ! kill -0 "$(cat "$W/up-pid")" 2>/dev/null; }
kill_leftover() {
  [ -s "$W/up-pid" ] && kill -KILL "$(cat "$W/up-pid")" 2>/dev/null
  rm -f "$W/up-pid" "$W/down-too-early"
}
# Starts in the background in its own process group and sends the signal as soon as "compose up" runs.
abort_with() { # Signal, group|script, VAR=VALUE ...
  local sig=$1 target=$2 pid i=0
  shift 2
  kill_leftover
  set -m
  env "$@" PATH="$W/bin-abort:$PATH" bash "$SCRIPT" start --skip-host-check >"$W/abort.log" 2>&1 &
  pid=$!
  set +m
  while [ ! -s "$W/up-pid" ] && kill -0 "$pid" 2>/dev/null && [ "$i" -lt 600 ]; do sleep 0.1; i=$((i + 1)); done
  # Ctrl+C hits the whole group; TERM and HUP only the script here, otherwise they would hit docker directly.
  if [ "$target" = group ]; then kill -"$sig" -- -"$pid" 2>/dev/null; else kill -"$sig" "$pid" 2>/dev/null; fi
  wait "$pid"
  ABORT_STATUS=$?
}
with_fake() { PATH="$W/bin-abort:$PATH" bash "$SCRIPT" start --skip-host-check 2>&1; }

abort_during_start() {
  local out sig target
  mkdir "$W/bin-abort"
  cat >"$W/bin-abort/docker" <<EOF
#!/bin/sh
kind=""
if [ "\$1" = compose ]; then
  for a in "\$@"; do case "\$a" in up | down) kind=\$a; break ;; esac; done
fi
case "\$kind" in
  up) echo \$\$ >"$W/up-pid"; [ "\${DEAF:-}" = 1 ] && trap '' TERM; exec sleep 60 ;;
  down)
    [ -s "$W/up-pid" ] && kill -0 "\$(cat "$W/up-pid")" 2>/dev/null && : >"$W/down-too-early"
    [ "\${DOWN_ERROR:-}" = 1 ] && { echo "simulated error while removing" >&2; exit 1; }
    exit 0 ;;
esac
exec "$(command -v docker)" "\$@"
EOF
  chmod 700 "$W/bin-abort/docker"

  kill_leftover
  DEMO_START_TIMEOUT=3 with_fake >/dev/null
  assert_equal "REQ-050: time limit: error status" "$?" 1
  assert_true "REQ-050: time limit: docker compose up has ended" up_finished
  assert_false "REQ-050: time limit: down only after the end of up" test -e "$W/down-too-early"

  for sig in INT TERM HUP; do
    target=script
    [ "$sig" = INT ] && target=group
    abort_with "$sig" "$target"
    assert_equal "REQ-050: abort with $sig: status 130" "$ABORT_STATUS" 130
    assert_true "REQ-050: abort with $sig: docker compose up has ended" up_finished
    assert_false "REQ-050: abort with $sig: down only after the end of up" test -e "$W/down-too-early"
  done

  abort_with TERM script DEAF=1
  assert_true "REQ-050: if up does not react to TERM, it is killed" up_finished
  assert_false "REQ-050: then too, down only after the end of up" test -e "$W/down-too-early"

  abort_with TERM script DOWN_ERROR=1
  out=$(cat "$W/abort.log")
  assert_contains "REQ-050: abort: a failed down is reported" "$out" "ließen sich nicht entfernen"
  assert_contains "REQ-050: abort: a failed down shows the message" "$out" "simulated error while removing"
  kill_leftover
  out=$(DOWN_ERROR=1 DEMO_START_TIMEOUT=3 with_fake)
  assert_contains "REQ-050: time limit: a failed down is reported" "$out" "ließen sich nicht entfernen"
  kill_leftover
}

# ---------- Renewal while the demo is running ----------
running_demo() {
  local out before sum i=devcafe-demo/bff:local
  before=$(ids | sort)
  sum=$(cksum "$M"/*)
  bash "$SCRIPT" setup --new >/dev/null 2>&1
  assert_equal "REQ-050: setup --new is rejected while the demo is running" "$?" 1
  assert_equal "REQ-050: setup --new replaces nothing while the demo is running" "$(cksum "$M"/*)" "$sum"
  back_up_images || { fail "REQ-050: back up images for the check"; return 1; }
  # A different image under the same name: as if setup had rebuilt it.
  docker tag devcafe-demo/order-api:local "$i"
  out=$(start --skip-host-check)
  assert_equal "REQ-050: running demo with older images: error status" "$?" 1
  assert_contains "REQ-050: older images: names the service" "$out" "älteren Images: bff"
  assert_contains "REQ-050: older images: names the remedy" "$out" "demo/demo.sh stop"
  assert_equal "REQ-050: older images: nothing changed" "$(ids | sort)" "$before"
  docker tag "$(backup_name "$i")" "$i"
  restore_images
}

# ---------- Start ----------
first_start() {
  local out code started events_since
  : >"$W/docker-calls"
  events_since=$(date +%s)
  started=$SECONDS
  out=$(start --skip-host-check)
  code=$?
  START_DURATION=$((SECONDS - started))
  assert_equal "REQ-050: one command starts and reports readiness" "$code" 0
  if [ "$code" -ne 0 ]; then echo "$out" | tail -n 40 | sed 's/^/    /'; return 1; fi
  assert_contains "REQ-050: readiness is reported" "$out" "Bereit nach"
  assert_contains "REQ-050: names the address of the application" "$out" "Anwendung: https://app.example.com"
  assert_true "REQ-050: ready within 120 s (NFR-009)" test "$START_DURATION" -le 120
  assert_no_text "NFR-012: output of start without client secret" "$out" "$CLIENT_SECRET"
  assert_no_text "NFR-012: output of start without admin password" "$out" "$ADMIN_PASSWORD"
  assert_false "REQ-050: start without network: no pull and no build attempted" test -e "$W/network-attempt"
  assert_true "REQ-050: start without network: up with --pull never --no-build" \
    grep -qE 'compose .* up .*--pull never .*--no-build' "$W/docker-calls"
  assert_equal "REQ-050: start without network: Docker has not pulled any image" \
    "$(docker events --since "$events_since" --until "$(($(date +%s) + 1))" --filter type=image --filter event=pull --format x)" ""
}

repeated_start() {
  local out code before
  before=$(ids | sort)
  out=$(start --skip-host-check)
  code=$?
  assert_equal "REQ-050: start with running demo succeeds" "$code" 0
  assert_contains "REQ-050: start with running demo: says that it is running" "$out" "läuft bereits"
  assert_no_text "REQ-050: own port does not count as occupied" "$out" "belegt"
  assert_equal "REQ-050: start with running demo changes nothing" "$(ids | sort)" "$before"
  out=$(DEMO_ACCESS_TOKEN_SECONDS=90 start --skip-host-check)
  assert_equal "REQ-054: new value with running demo: error status" "$?" 1
  assert_contains "REQ-054: new value with running demo: requires restart" "$out" "demo/demo.sh stop"
}

# ---------- Network, ports, hardening ----------
# Request from an own container in the app network (where BFF and order API run).
in_network() {
  docker run --rm --network "${P}_app" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --mount "type=bind,src=$M/ca.crt,dst=/ca.crt,readonly" --entrypoint curl "$NGINX" \
    --silent --show-error --max-time 10 "$@"
}

networks() {
  local k n ports
  k=$(service_id keycloak)
  assert_equal "NFR-014: exactly four services" "$(ids | wc -l | tr -d ' ')" 4
  ports=$(docker inspect -f '{{range $p, $b := .NetworkSettings.Ports}}{{range $b}}{{.HostIp}}:{{.HostPort}}->{{$p}} {{end}}{{end}}' $(ids) | tr -d '\n' | sed 's/ *$//')
  assert_equal "NFR-014: only 127.0.0.1:443 is published" "$ports" "127.0.0.1:443->443/tcp"
  assert_equal "NFR-014: no service uses the network of the machine" "$(docker inspect -f '{{.HostConfig.NetworkMode}}' $(ids) | grep -cx host)" 0
  for n in $(docker inspect -f '{{range $n, $v := .NetworkSettings.Networks}}{{$n}} {{end}}' "$k"); do
    assert_equal "NFR-014: Keycloak is only attached to internal networks (${n#"$P"_})" "$(docker network inspect -f '{{.Internal}}' "$n")" true
  done
  assert_false "REQ-050: Keycloak reaches no network outside" docker exec "$k" bash -c 'exec 3<>/dev/tcp/1.1.1.1/443'
  assert_equal "REQ-050: issuer from a container is exactly the public one" \
    "$(in_network --cacert /ca.crt "$ISSUER/.well-known/openid-configuration" | helper json issuer)" "$ISSUER"
  assert_false "NFR-014: Keycloak is not directly reachable in the app network" in_network http://keycloak:8080/
}

hardening() {
  local c n sum=0 m
  for c in $(ids); do
    n=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c")
    case "$(docker info -f '{{.SecurityOptions}}')" in
      *rootless*) ok "NFR-014: $n runs without root rights on the machine (rootless Docker)" ;;
      *) assert_false "NFR-014: $n does not run as root" sh -c "docker inspect -f '{{.Config.User}}' $c | grep -qE '^(0|root)?(:.*)?\$'" ;;
    esac
    assert_equal "NFR-014: $n: read-only, without capabilities, without privileges, without restart loop" \
      "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}} {{.HostConfig.CapAdd}} {{.HostConfig.Privileged}} {{.HostConfig.RestartPolicy.Name}}' "$c")" \
      "true [ALL] [] false no"
    assert_contains "NFR-014: $n: no-new-privileges" "$(docker inspect -f '{{.HostConfig.SecurityOpt}}' "$c")" "no-new-privileges"
    assert_equal "NFR-014: $n: container log limited in size" \
      "$(docker inspect -f '{{with .HostConfig.LogConfig}}{{.Type}} {{index .Config "max-size"}} {{index .Config "max-file"}}{{end}}' "$c")" \
      "json-file 10m 3"
    assert_equal "NFR-014: $n: mounted files read-only" "$(docker inspect -f '{{range .Mounts}}{{if eq .Type "bind"}}{{.RW}} {{end}}{{end}}' "$c" | grep -c true)" 0
    assert_equal "REQ-050: $n is healthy and never restarted" "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}}' "$c")" "healthy 0"
    m=$(docker inspect -f '{{.HostConfig.Memory}}' "$c")
    assert_true "NFR-010: $n has a memory limit" test "$m" -gt 0
    sum=$((sum + m))
  done
  # All four services, including the two Java services, stay clearly below the 4 GB of NFR-010.
  assert_true "NFR-010: sum of the limits at most 2 GB" test "$sum" -le $((2048 * 1024 * 1024))
}

memory() {
  local c lines total peak
  lines=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
  assert_equal "NFR-010: consumption measurable for every service" "$(echo "$lines" | grep -c .)" 4
  total=$(echo "$lines" | awk '{ w = $2; f = 0; if (w ~ /GiB/) f = 1024; else if (w ~ /MiB/) f = 1; else if (w ~ /KiB/) f = 1 / 1024
    if (f == 0) { print 0; bad = 1; exit } sub(/[A-Za-z]+$/, "", w); s += w * f } END { if (!bad) printf "%d", s + 0.5 }')
  MEASUREMENT=$(echo "$lines" | sed "s/^$P-/  /")
  MEASUREMENT="$MEASUREMENT
  total ${total} MiB"
  for c in $(ids); do
    # A stopped container has no peak. Arithmetic on the empty value would abort all following groups.
    peak=$(docker exec "$c" cat /sys/fs/cgroup/memory.peak 2>/dev/null)
    if [ -n "$peak" ]; then peak="$((peak / 1048576)) MiB"; else peak=unavailable; fi
    MEASUREMENT="$MEASUREMENT
  peak $(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c"): $peak"
  done
  assert_true "NFR-010: total consumption at most 4 GB" test "$total" -gt 0 -a "$total" -le 4096
}

# ---------- Gateway ----------
gateway() {
  local headers p out
  headers=$(web -D - -o /dev/null "https://app.example.com/")
  assert_contains "NFR-014: app.example.com delivers the client" "$headers" " 200"
  for p in "Strict-Transport-Security:" "X-Content-Type-Options: nosniff" "Referrer-Policy:" "Content-Security-Policy: default-src 'none'" "Cache-Control: no-store"; do
    assert_contains "NFR-014: app.example.com sends ${p%%:*}" "$headers" "$p"
  done
  headers=$(web -D - -o /dev/null "$ISSUER/.well-known/openid-configuration")
  for p in "Strict-Transport-Security:" "X-Content-Type-Options: nosniff" "Referrer-Policy:"; do
    assert_contains "NFR-014: login.example.com sends ${p%%:*}" "$headers" "$p"
  done
  assert_equal "NFR-014: HSTS exactly once" "$(echo "$headers" | grep -ci '^strict-transport-security')" 1
  # SECLEVEL=0 so that the client really offers the old protocol and the server has to reject it.
  out=$(web -S --tlsv1.1 --tls-max 1.1 --ciphers 'DEFAULT@SECLEVEL=0' "https://app.example.com/" 2>&1)
  assert_contains "NFR-014: the server rejects TLS 1.1" "$out" "alert protocol version"
  assert_equal "NFR-014: TLS 1.2 works" "$(status --tlsv1.2 --tls-max 1.2 https://app.example.com/)" 200
  assert_equal "NFR-014: TLS 1.3 works" "$(status --tlsv1.3 https://app.example.com/)" 200
  assert_false "NFR-014: no TLS without a known name" curl --silent --max-time 10 --cacert "$M/ca.crt" https://127.0.0.1/
  assert_equal "NFR-014: forged forwarding headers do not change the issuer" \
    "$(web -H 'X-Forwarded-Host: evil.example' -H 'X-Forwarded-Proto: http' -H 'Forwarded: host=evil.example' \
      "$ISSUER/.well-known/openid-configuration" | helper json issuer)" "$ISSUER"
  assert_equal "REQ-050: issuer from the machine is exactly the public one" \
    "$(web "$ISSUER/.well-known/openid-configuration" | helper json issuer)" "$ISSUER"
}

admin_blocked() {
  local p open_paths=""
  for p in /admin /admin/ /admin/master/console/ /admin/realms /admin/serverinfo /ADMIN_PASSWORD/ //admin/ /%61dmin/ /admin%2Fmaster%2Fconsole%2F \
    / /realms/master /realms/master/.well-known/openid-configuration /realms/master/protocol/openid-connect/token \
    /realms/devcafe /realms/devcafe/ /realms/devcafe/account /realms/devcafe/clients-registrations/default \
    /health /health/ready /metrics /q/health /management /resources/abc/admin/keycloak.v2/index.html \
    /realms/devcafe/protocol/openid-connect/certs/../../../../../admin/ \
    /realms/devcafe/protocol/openid-connect/%2e%2e/%2e%2e/%2e%2e/%2e%2e/admin/ \
    /realms/devcafe/protocol/openid-connect/..%2f..%2f..%2f..%2fadmin/ \
    /realms/devcafe/login-actions/..%2F..%2F..%2Fadmin/ \
    "/realms/devcafe/protocol/openid-connect/certs;/../../../../../admin/" "/admin;x=1/" \
    /resources/x/login/../../../admin/ /resources/x/common/..%2f..%2f..%2fadmin/ "/resources/x/login/..;/..;/..;/admin/" \
    /admin/%2e%2e/realms/devcafe/protocol/openid-connect/certs "/realms/devcafe/protocol/openid-connect/certs%3F/../admin"; do
    case "$(status "https://login.example.com$p")" in 404) ;; *) open_paths="$open_paths $p" ;; esac
  done
  assert_equal "NFR-014: administration, other realms and management are not reachable via the gateway, also not encoded" "$open_paths" ""
  assert_equal "NFR-014: administration not reachable via app.example.com either" "$(status https://app.example.com/admin/)" 404
}

# ---------- Login ----------
pkce() { # Directory: verifier and challenge
  node -e 'const c=require("node:crypto"),f=require("node:fs");const v=c.randomBytes(32).toString("base64url");
    f.writeFileSync(process.argv[1]+"/verifier",v,{mode:0o600});
    f.writeFileSync(process.argv[1]+"/challenge",c.createHash("sha256").update(v).digest("base64url"))' "$1"
}

# Authorization request; prints "status redirect-target", the page ends up in the file.
authorize() { # Target file, cookie file, parameters ...
  local target=$1 jar=$2 p
  local args=()
  shift 2
  for p in "$@"; do args+=(--data-urlencode "$p"); done
  web -G "${args[@]}" -c "$jar" -b "$jar" -o "$target" -w '%{http_code} %{redirect_url}' "$OIDC/auth"
}
request() { # Target file, cookie file, additional parameters ...
  authorize "$1" "$2" response_type=code "client_id=$CLIENT" "redirect_uri=$REDIRECT_URI" scope=openid state=check "${@:3}"
}

authorization() {
  local d=$W/auth out u kind not_rejected c
  mkdir "$d"
  pkce "$d"
  c="code_challenge=$(cat "$d/challenge")"
  out=$(request "$d/page" "$d/jar")
  assert_contains "REQ-050: rejected without PKCE" "$out" "$REDIRECT_URI?error=invalid_request"
  out=$(request "$d/page" "$d/jar" "$c" code_challenge_method=plain)
  assert_contains "REQ-050: PKCE method plain rejected" "$out" "$REDIRECT_URI?error=invalid_request"
  not_rejected=""
  for u in "$REDIRECT_URI/" "$REDIRECT_URI?x=1" "${REDIRECT_URI}x" http://app.example.com/bff/callback \
    https://app.example.com.evil.example/bff/callback https://app.example.com/bff/CALLBACK https://app.example.com/ \
    https://login.example.com/bff/callback; do
    out=$(authorize "$d/page" "$d/jar" response_type=code "client_id=$CLIENT" "redirect_uri=$u" scope=openid "$c" code_challenge_method=S256)
    [ "${out% }" = 400 ] || not_rejected="$not_rejected $u"
  done
  assert_equal "NFR-014: deviating and similar redirect URIs rejected, without redirect" "$not_rejected" ""
  for kind in token id_token "code id_token"; do
    out=$(authorize "$d/page" "$d/jar" "response_type=$kind" "client_id=$CLIENT" "redirect_uri=$REDIRECT_URI" scope=openid nonce=n "$c" code_challenge_method=S256)
    case "$out" in
      *access_token=* | *id_token=*) fail "NFR-014: no implicit flow ($kind)" "token in the response" ;;
      *error=* | "400 ") ok "NFR-014: no implicit flow ($kind)" ;;
      *) fail "NFR-014: no implicit flow ($kind)" "Status ${out%% *}" ;;
    esac
  done
  out=$(request "$d/page" "$d/jar" "$c" code_challenge_method=S256)
  assert_equal "REQ-050: valid request shows the login page" "${out% }" 200
  assert_true "REQ-050: login page has the form" grep -q 'name="password"' "$d/page"
  u=$(sed -n 's/.*href="\(\/resources\/[^"]*\.css\)".*/\1/p' "$d/page" | head -n 1)
  assert_equal "REQ-050: styling of the login page is delivered" "$(status "https://login.example.com${u:-/missing}")" 200
}

# Sign-in by form. Puts code, verifier and cookies into the directory.
sign_in() { # Directory
  local d=$1 out target
  [ -d "$d" ] || mkdir "$d"
  pkce "$d"
  request "$d/page" "$d/jar" "code_challenge=$(cat "$d/challenge")" code_challenge_method=S256 >/dev/null
  target=$(helper form <"$d/page")
  [ -n "$target" ] || return 1
  printf 'url = "%s"\n' "$target" >"$d/target"
  out=$(web -K "$d/target" -c "$d/jar" -b "$d/jar" -o "$d/after" -w '%{redirect_url}' \
    --data-urlencode "username=$USER_NAME" --data-urlencode "password=$PASSWORD")
  case "$out" in "$REDIRECT_URI?"*) ;; *) return 1 ;; esac
  case "$out" in *state=check*) ;; *) return 1 ;; esac
  printf '%s' "$out" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' | tr -d '\n' >"$d/code"
  [ -s "$d/code" ]
}

# Token endpoint with client authentication; secrets only from files. Prints the status, response into a file.
token_request() { # Response file, parameters for curl ...
  local target=$1
  shift
  web -o "$target" -w '%{http_code}' --data-urlencode "client_id=$CLIENT" --data-urlencode "client_secret@$M/client-secret" "$@" "$OIDC/token"
}
redeem() { # Directory, verifier file
  token_request "$1/response" --data-urlencode grant_type=authorization_code --data-urlencode "code@$1/code" \
    --data-urlencode "redirect_uri=$REDIRECT_URI" --data-urlencode "code_verifier@$2"
}
refresh() { # Refresh token file, response file
  token_request "$2" --data-urlencode grant_type=refresh_token --data-urlencode "refresh_token@$1"
}
error_code() { helper json error <"$1"; }
logout_url() { # encoded return address, ID token file
  printf 'url = "%s/logout?post_logout_redirect_uri=%s&id_token_hint=' "$OIDC" "$1"
  cat "$2"
  printf '"\n'
}

flows() {
  local d=$W/login e=$W/login2 out code
  assert_true "REQ-050: sign-in with the form yields a code at the exact address" sign_in "$d"
  assert_equal "REQ-050: code redeemed with PKCE" "$(redeem "$d" "$d/verifier")" 200
  assert_equal "REQ-050: access, refresh and ID token present" "$(helper store "$d" access_token refresh_token id_token <"$d/response")" ""
  assert_equal "REQ-054: access token runs for 60 s by default" "$(helper lifetime <"$d/access_token")" 60
  # Keycloak computes expiry minus now here: across a second boundary it is 59. The line before checks exactly.
  out=$(helper json expires_in <"$d/response")
  assert_true "REQ-054: expires_in is 60 (or 59 due to rounding)" test "$out" = 60 -o "$out" = 59
  assert_equal "NFR-014: the audience of the access token is exactly the order API" "$(helper claim aud <"$d/access_token")" "order-api"
  assert_equal "REQ-050: issuer in the access token" "$(helper claim iss <"$d/access_token")" "$ISSUER"
  assert_equal "REQ-050: ID token is for the BFF" "$(helper claim aud <"$d/id_token")" "$CLIENT"
  assert_equal "REQ-050: display name in the ID token" "$(helper claim name <"$d/id_token")" "Anna Beispiel"
  assert_true "REQ-050: session at the identity server is valid for at least 8 h" test "$(helper json refresh_expires_in <"$d/response")" -ge 28800

  # Rotation: every refresh token is valid only once.
  assert_equal "REQ-050: refresh succeeds" "$(refresh "$d/refresh_token" "$d/response2")" 200
  mkdir "$d/new"
  helper store "$d/new" access_token refresh_token <"$d/response2" >/dev/null
  assert_false "REQ-050: refresh token is rotated" cmp -s "$d/refresh_token" "$d/new/refresh_token"

  # Logout with id_token_hint: back to exactly the registered address.
  logout_url https%3A%2F%2Fapp.example.com%2Fgone "$d/id_token" >"$d/wrong"
  out=$(web -K "$d/wrong" -b "$d/jar" -o /dev/null -w '%{http_code} %{redirect_url}')
  assert_equal "REQ-050: logout to a foreign address rejected" "$out" "400 "
  logout_url https%3A%2F%2Fapp.example.com%2F "$d/id_token" >"$d/logout"
  out=$(web -K "$d/logout" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}')
  assert_equal "REQ-050: logout returns to the exact address" "$out" "$LOGOUT_TARGET"
  assert_equal "REQ-050: refresh after logout rejected" "$(refresh "$d/new/refresh_token" "$d/response3")" 400
  out=$(request "$d/page" "$d/jar" "code_challenge=$(cat "$d/challenge")" code_challenge_method=S256)
  assert_equal "REQ-050: after logout the login asks for credentials again" "${out% }" 200

  assert_true "REQ-050: second sign-in" sign_in "$e"
  code=$(redeem "$e" "$d/verifier")
  assert_equal "REQ-050: code without matching verifier rejected" "$code" 400

  # Reuse: an old refresh token ends the session including the new token.
  assert_true "REQ-050: third sign-in" sign_in "$W/login3"
  e=$W/login3
  redeem "$e" "$e/verifier" >/dev/null
  helper store "$e" refresh_token <"$e/response" >/dev/null
  assert_equal "REQ-050: first refresh" "$(refresh "$e/refresh_token" "$e/response2")" 200
  mkdir "$e/new"
  helper store "$e/new" refresh_token <"$e/response2" >/dev/null
  assert_equal "REQ-050: old refresh token is rejected" "$(refresh "$e/refresh_token" "$e/response3") $(error_code "$e/response3")" "400 invalid_grant"
  assert_equal "REQ-050: after reuse the new one is no longer valid either" "$(refresh "$e/new/refresh_token" "$e/response4") $(error_code "$e/response4")" "400 invalid_grant"

  # No other way to a token.
  code=$(token_request "$d/direct" -d grant_type=password -d "username=$USER_NAME" -d "password=$PASSWORD")
  assert_equal "NFR-014: direct grant rejected" "$code $(error_code "$d/direct")" "400 unauthorized_client"
  code=$(token_request "$d/service" -d grant_type=client_credentials)
  assert_false "NFR-014: no service account" test "$code" = 200
  code=$(web -o "$d/cli" -w '%{http_code}' -d grant_type=password -d client_id=admin-cli -d "username=$USER_NAME" -d "password=$PASSWORD" "$OIDC/token")
  assert_false "NFR-014: admin-cli issues no token either" test "$code" = 200
  code=$(web -o "$d/no-secret" -w '%{http_code}' -d grant_type=client_credentials -d "client_id=$CLIENT" "$OIDC/token")
  assert_false "NFR-014: client without secret rejected" test "$code" = 200
}

# ---------- Secrets ----------
secrets() {
  local out name value
  docker inspect $(ids) >"$W/inspect" 2>&1
  docker image inspect $IMAGES >>"$W/inspect" 2>&1
  for name in $IMAGES; do docker history --no-trunc "$name" >>"$W/inspect" 2>&1; done
  DEMO_MATERIAL=$M docker compose -f "$DEMO/compose.yaml" config >"$W/config" 2>&1
  : >"$W/logs"
  : >"$W/processes"
  for name in $(ids); do
    docker logs "$name" >>"$W/logs" 2>&1
    docker top "$name" -eo pid,args >>"$W/processes" 2>&1
  done
  for name in inspect config logs processes; do
    assert_true "NFR-012: $name can be checked" test -s "$W/$name"
    out=""
    for value in "$CLIENT_SECRET" "$ADMIN_PASSWORD" "$(cat "$W/login/access_token")" "$(cat "$W/login/refresh_token")" "$(cat "$W/login/code")" "$PASSWORD"; do
      if [ -z "$value" ]; then out="comparison value missing"; elif grep -qF -- "$value" "$W/$name"; then out=found; fi
    done
    assert_equal "NFR-012: no secrets, tokens or passwords in $name" "$out" ""
  done
  assert_false "NFR-012: no private key in inspect" grep -q "PRIVATE KEY" "$W/inspect"
}

# ---------- Restart ----------
# The messages of kcadm are kept in a file; restart() shows them if a change fails.
administer() { # kcadm in the Keycloak container; the password only from the mounted file
  docker exec "$(service_id keycloak)" bash -c 'export KC_CLI_PASSWORD=$(</run/secrets/admin_password)
    /opt/keycloak/bin/kcadm.sh config credentials --config /tmp/kcadm.config --server http://localhost:8080 --realm master \
      --user demo-admin >/dev/null && /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config' kcadm "$@" 2>>"$W/kcadm-errors"
  local code=$?
  [ "$code" -eq 0 ] || echo "kcadm $1 ${2:-}: exit status $code" >>"$W/kcadm-errors"
  return "$code"
}
# Shows why the change of the user failed, if it did.
report_kcadm() {
  [ "$(user_field firstName)" = Changed ] && return 0
  echo "    Messages of kcadm:"
  tail -n 20 "$W/kcadm-errors" 2>/dev/null | redact | sed 's/^/    /'
}
user_field() { administer get users -r devcafe -q "username=$USER_NAME" | helper json "0.$1"; }

restart() {
  local d=$W/new1 n=$W/new2 out code id
  id=$(user_field id)
  assert_true "REQ-050: change state (first name)" administer update "users/$id" -r devcafe -s firstName=Changed
  assert_equal "REQ-050: change is in effect" "$(user_field firstName)" "Changed"
  report_kcadm
  sign_in "$d" && redeem "$d" "$d/verifier" >/dev/null && helper store "$d" refresh_token <"$d/response" >/dev/null
  assert_true "REQ-050: open session before the restart" test -s "$d/refresh_token"

  bash "$SCRIPT" stop >/dev/null 2>&1
  assert_equal "REQ-050: stop succeeds" "$?" 0
  assert_equal "REQ-050: stop removes the containers" "$(ids)" ""
  out=$(DEMO_ACCESS_TOKEN_SECONDS=90 start --skip-host-check)
  code=$?
  assert_equal "REQ-054: restart with a different value, without a code change" "$code" 0
  [ "$code" -eq 0 ] || { echo "$out" | tail -n 40 | sed 's/^/    /'; return 1; }
  assert_equal "REQ-050: initial state again after the restart" "$(user_field firstName)" "Anna"
  assert_equal "REQ-050: no old session is valid after the restart" "$(refresh "$d/refresh_token" "$d/response2")" 400
  sign_in "$n" && redeem "$n" "$n/verifier" >/dev/null && helper store "$n" access_token <"$n/response" >/dev/null
  assert_equal "REQ-054: the changed value applies" "$(helper lifetime <"$n/access_token" 2>/dev/null)" 90
}

# ---------- Removal ----------
removal() {
  local i
  back_up_images || { fail "REQ-050: back up images for the check"; return 1; }
  bash "$SCRIPT" remove >/dev/null 2>&1
  assert_equal "REQ-050: remove succeeds even with a running demo" "$?" 0
  assert_equal "REQ-050: remove removes the containers" "$(ids)" ""
  assert_equal "REQ-050: remove removes the networks" "$(network_ids)" ""
  for i in $IMAGES; do assert_false "REQ-050: remove removes $i" docker image inspect "$i"; done
  assert_false "NFR-012: remove deletes the material" test -e "$DEMO_LOCAL_DIR"
  restore_images
}

STARTED=$SECONDS
START_DURATION=0
MEASUREMENT=""
assert_true "REQ-050: demo.sh is valid shell" bash -n "$SCRIPT"
if prepare; then
  host_check_cases
  missing_image
  startup_timeout
  abort_during_start
  if first_start; then
    repeated_start
    running_demo
    networks
    hardening
    gateway
    admin_blocked
    authorization
    flows
    memory
    secrets
    restart
    removal
  fi
fi

echo
echo "Setup duration: ${SETUP_DURATION:-?}s, start until ready: ${START_DURATION}s, total: $((SECONDS - STARTED))s"
[ -n "$MEASUREMENT" ] && printf 'Memory:\n%s\n' "$MEASUREMENT"
echo "$PASSED passed, $FAILED failed, expected $EXPECTED"
if [ "$FAILED" -ne 0 ] || [ "$PASSED" -ne "$EXPECTED" ]; then
  echo "Check FAILED."
  exit 1
fi
echo "All checks passed."
