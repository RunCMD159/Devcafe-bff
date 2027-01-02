#!/usr/bin/env bash
# Gate of task T-022: login and one API call end to end over real HTTPS, browser -> gateway -> BFF ->
# Keycloak and -> order API (REQ-025, REQ-032, REQ-037).
#
# Needs Docker, curl and Node, but no hosts entries, no trust on the machine and no administrator rights.
# Own material, own Compose project name; demo/.local/material stays untouched. If a demo is already running, the
# check aborts. No output names tokens, codes, cookies or passwords.
#
# Limit: curl does not enforce SameSite. Attributes and flow are proven here; whether a browser sends the cookie
# __Host-login (SameSite=Strict) along with the callback only a real browser shows.
set -u
umask 077

HERE=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HERE/.." && pwd)
SCRIPT=$DEMO/demo.sh
HELPER=$HERE/oidc.mjs
NGINX=nginx@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
IMAGES="devcafe-demo/keycloak:local devcafe-demo/gateway:local devcafe-demo/bff:local devcafe-demo/order-api:local"
EXPECTED=130 # Number of checks: a group that was aborted must not turn green.
ISSUER=https://login.example.com/realms/devcafe
OIDC=$ISSUER/protocol/openid-connect
APP=https://app.example.com
REDIRECT_URI=$APP/bff/callback
CLIENT=bestell-bff
# Invented user with documented password (demo/keycloak/README.md).
USER_NAME=anna
PASSWORD=anna-demo-2026

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "ERROR: $p is missing; the check skips nothing."; exit 1; }
done
# Dummy in the shape of a JWT for the injected Authorization header, generated anew for each run.
FOREIGN_TOKEN=$(node -e 'const r=()=>require("node:crypto").randomBytes(12).toString("base64url");process.stdout.write(`eyJ${r()}.eyJ${r()}.${r()}`)')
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

cd "$DEMO/.." || exit 1
[ -d demo/.local ] || mkdir -m 700 demo/.local || exit 1
rm -rf demo/.local/check-walking-skeleton
mkdir demo/.local/check-walking-skeleton || exit 1
W=$DEMO/.local/check-walking-skeleton
export COMPOSE_PROJECT_NAME=devcafe-walking-skeleton-$$
export DEMO_LOCAL_DIR=$W/local
unset DEMO_START_TIMEOUT DEMO_TEST_MODE
# Longer than the default so that the session lasts through all groups; the expiry itself is tested in Java.
export DEMO_ACCESS_TOKEN_SECONDS=300
M=$DEMO_LOCAL_DIR/material
P=$COMPOSE_PROJECT_NAME
ECHO=$P-echo

clean_up() {
  local rest
  docker rm -f "$ECHO" >/dev/null 2>&1
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  cd "$DEMO/.." && rm -rf demo/.local/check-walking-skeleton
  rmdir demo/.local 2>/dev/null
}
trap clean_up EXIT
trap 'exit 130' INT TERM

PASSED=0
FAILED=0
ok() { echo "OK $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL $1${2:+: $2}"; FAILED=$((FAILED + 1)); }
# assert_equal only for values without secrets: they appear in the output on a failure.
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
service_id() { docker ps -aq --filter "label=com.docker.compose.project=$P" --filter "label=com.docker.compose.service=$1"; }
header_value() { grep -i "^$2:" "$1" | tr -d '\r' | sed 's/^[^:]*: *//'; }
cookie_line() { header_value "$1" set-cookie | grep "^$2="; }
cookie_value() { awk -v n="$2" '$6 == n { print $7 }' "$1"; } # Cookie file, name

# Request from an own container in the app network, as a service there could make it.
in_network() {
  docker run --rm --network "${P}_app" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --mount "type=bind,src=$M/ca.crt,dst=/ca.crt,readonly" \
    --mount "type=bind,src=$W/net,dst=/net,readonly" --entrypoint curl "$NGINX" \
    --silent --max-time 10 "$@"
}

# ---------- Preparation and start ----------
prepare() {
  local out code
  mkdir "$W/net"
  out=$(bash "$SCRIPT" setup 2>&1)
  code=$?
  assert_equal "REQ-050: setup builds all images" "$code" 0
  [ "$code" -eq 0 ] || { echo "$out" | tail -n 30 | sed 's/^/    /'; return 1; }
  for i in $IMAGES; do assert_true "REQ-050: image $i present" docker image inspect "$i"; done
  # Second material with an own certificate authority: a valid but wrong truststore for the counter check.
  DEMO_LOCAL_DIR=$W/foreign bash "$SCRIPT" setup >/dev/null 2>&1
  assert_equal "NFR-013: second material for the counter check generated" "$?" 0
  CLIENT_SECRET=$(cat "$M/client-secret")
  ADMIN=$(cat "$M/admin-password")
}

start_demo() {
  local out code started=$SECONDS
  out=$(bash "$SCRIPT" start --skip-host-check 2>&1)
  code=$?
  START_DURATION=$((SECONDS - started))
  assert_equal "REQ-050: one command starts all services" "$code" 0
  if [ "$code" -ne 0 ]; then
    echo "$out" | tail -n 40 | sed 's/^/    /'
    docker compose -p "$P" logs --no-color --tail 30 bff order-api 2>&1 | sed 's/^/    /'
    return 1
  fi
  assert_true "NFR-009: ready within 120 s" test "$START_DURATION" -le 120
  assert_equal "REQ-050: four services are running" "$(ids | wc -l | tr -d ' ')" 4
}

# ---------- Hardening and networks of the Java services ----------
hardening() {
  local d c uid
  for d in bff order-api; do
    c=$(service_id $d)
    uid=$(docker exec "$c" id -u)
    case "$(docker info -f '{{.SecurityOptions}}')" in
      *rootless*) ok "NFR-014: $d runs without root rights on the machine (rootless Docker)" ;;
      *) assert_true "NFR-014: $d does not run as root" test "$uid" -gt 0 ;;
    esac
    assert_equal "NFR-014: $d: read-only, without capabilities, without privileges" \
      "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}} {{.HostConfig.CapAdd}} {{.HostConfig.Privileged}}' "$c")" \
      "true [ALL] [] false"
    assert_false "NFR-014: $d: writing to the file system fails" docker exec "$c" touch /anwendung/schreibprobe
    assert_equal "NFR-014: $d publishes no port" "$(docker port "$c")" ""
    assert_equal "NFR-014: $d is only attached to the internal app network" \
      "$(docker inspect -f '{{range $n, $v := .NetworkSettings.Networks}}{{$n}} {{end}}' "$c")" "${P}_app "
    assert_false "NFR-014: $d does not reach Keycloak bypassing the gateway" docker exec "$c" wget -q -T 3 -O /dev/null http://keycloak:8080/
    assert_true "NFR-010: $d has a memory limit" test "$(docker inspect -f '{{.HostConfig.Memory}}' "$c")" -gt 0
    assert_equal "REQ-050: $d is healthy and never restarted" "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}}' "$c")" "healthy 0"
  done
}

# ---------- Gateway: client and allow list ----------
gateway() {
  local k p open_paths="" script style
  k=$W/page.headers
  assert_equal "REQ-050: client under /" "$(web -D "$k" -o "$W/page.html" -w '%{http_code} %{content_type}' $APP/)" "200 text/html; charset=utf-8"
  assert_contains "NFR-015: client with strict CSP" "$(header_value "$k" content-security-policy)" "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; frame-ancestors 'none'"
  assert_no_text "NFR-015: CSP without unsafe-inline and unsafe-eval" "$(header_value "$k" content-security-policy)" "unsafe"
  assert_false "NFR-015: no script and no style inside the page" grep -qE '<script[^>]*>[^<]|<style|style=| on[a-z]+=' "$W/page.html"
  assert_false "NFR-015: the client loads no external resource" grep -qiE '(src|href)=.?(https?:)?//' "$W/page.html"
  script=$(sed -n 's/.*<script src="\([^"]*\.js\)".*/\1/p' "$W/page.html")
  style=$(sed -n 's/.*<link rel="stylesheet" href="\([^"]*\.css\)".*/\1/p' "$W/page.html")
  assert_equal "REQ-050: script of the client" "$(web -D "$W/script.headers" -o /dev/null -w '%{http_code} %{content_type}' "$APP/${script:-missing}")" "200 text/javascript"
  assert_equal "NFR-015: the script carries the CSP exactly once" "$(grep -ci '^content-security-policy:' "$W/script.headers")" 1
  assert_equal "REQ-050: stylesheet of the client" "$(web -o /dev/null -w '%{http_code} %{content_type}' "$APP/${style:-missing}")" "200 text/css"
  for p in /internal/ready /actuator /actuator/health /login /oauth2/authorization/keycloak /logout /api /bff /index.html /error /app.js /main.js /3rdpartylicenses.txt \
    '/api//bestellungen' '/api/x/../bestellungen' '/api/%62estellungen' '/api/bestellungen;x=1' '/api/..%2finternal/ready' \
    '/bff/%6cogin' '/bff/../internal/ready' '/bff/login;jsessionid=1' '/api/%2e%2e/internal/ready'; do
    case "$(status "$APP$p")" in 404 | 401) ;; *) open_paths="$open_paths $p" ;; esac
  done
  assert_equal "REQ-035: nothing but the client, /bff/ and /api/ is reachable" "$open_paths" ""
  assert_equal "REQ-035: internal path results in 404" "$(status $APP/internal/ready)" 404
  assert_equal "REQ-035: encoded path results in 404" "$(status $APP/api/%62estellungen)" 404
  web -D "$k" -o /dev/null -H 'X-CSRF: 1' $APP/api/bestellungen
  for p in strict-transport-security x-content-type-options cache-control referrer-policy content-security-policy; do
    assert_equal "NFR-015: /api sends $p exactly once" "$(grep -ci "^$p:" "$k")" 1
  done
  assert_equal "NFR-015: /api with Cache-Control: no-store" "$(header_value "$k" cache-control)" "no-store"
  web -D "$k" -o /dev/null -X OPTIONS -H 'Origin: https://evil.example.com' -H 'Access-Control-Request-Method: GET' \
    -H 'Access-Control-Request-Headers: x-csrf' $APP/api/bestellungen
  assert_equal "REQ-034: preflight of a neighbouring subdomain without CORS approval" "$(grep -ci '^access-control-' "$k")" 0
}

# ---------- Login ----------
login_start() {
  local d=$W/start target line value
  mkdir "$d"
  assert_equal "REQ-025: /bff/login answers with 302" "$(web -D "$d/headers" -o "$d/body" -w '%{http_code}' $APP/bff/login)" 302
  target=$(header_value "$d/headers" location)
  assert_true "REQ-025: redirect to login.example.com" test "${target#"$OIDC/auth?"}" != "$target"
  assert_contains "REQ-025: response_type=code" "$target" "response_type=code&"
  assert_true "REQ-025: state present" grep -qE '[?&]state=[^&]{20,}' <<<"$target"
  assert_true "REQ-025: code_challenge present" grep -qE '[?&]code_challenge=[A-Za-z0-9_-]{43}(&|$)' <<<"$target"
  assert_contains "REQ-025: code_challenge_method=S256" "$target" "code_challenge_method=S256"
  assert_contains "REQ-025: fixed redirect URI" "$target" "redirect_uri=$REDIRECT_URI"
  line=$(cookie_line "$d/headers" __Host-login)
  assert_true "REQ-025: sets the cookie __Host-login" test -n "$line"
  for p in "; Path=/" "; Secure" "; HttpOnly" "; SameSite=Strict" "; Max-Age=600"; do
    assert_contains "REQ-025: __Host-login with ${p#; }" "$line" "$p"
  done
  assert_no_text "REQ-025: __Host-login without Domain" "$line" "Domain="
  assert_equal "REQ-025: only this one cookie" "$(header_value "$d/headers" set-cookie | grep -c .)" 1
  value=${line#__Host-login=}
  value=${value%%;*}
  # The verifier would be exactly the value whose SHA-256 yields the challenge.
  assert_false "REQ-025: the cookie value is not the PKCE verifier" \
    grep -qF "code_challenge=$(printf '%s' "$value" | node -e 'const c=require("node:crypto"),f=require("node:fs");process.stdout.write(c.createHash("sha256").update(f.readFileSync(0)).digest("base64url"))')" <<<"$target"
  assert_false "REQ-025: no code_verifier in the response" grep -qi verifier "$d/headers" "$d/body"
}

# Complete login as a browser without SameSite: login, form of Keycloak, callback. Everything in the directory.
sign_in() {
  local d=$1 target out
  [ -d "$d" ] || mkdir "$d"
  web -D "$d/headers1" -o /dev/null -c "$d/jar" -b "$d/jar" $APP/bff/login
  printf 'url = "%s"\n' "$(header_value "$d/headers1" location)" >"$d/auth"
  cookie_value "$d/jar" __Host-login >"$d/login-cookie"
  web -K "$d/auth" -c "$d/jar" -b "$d/jar" -o "$d/form"
  target=$(helper form <"$d/form")
  [ -n "$target" ] || return 1
  printf 'url = "%s"\n' "$target" >"$d/target"
  out=$(web -K "$d/target" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$USER_NAME" --data-urlencode "password=$PASSWORD")
  case "$out" in "$REDIRECT_URI?"*) ;; *) return 1 ;; esac
  printf 'url = "%s"\n' "$out" >"$d/callback"
  printf '%s' "$out" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' >"$d/code"
  cp "$d/jar" "$d/jar-before-callback"
  web -K "$d/callback" -c "$d/jar" -b "$d/jar" -D "$d/headers2" -o "$d/body2" -w '%{http_code}' >"$d/status"
  cookie_value "$d/jar" __Host-session >"$d/session-cookie"
}

login() {
  local d=$W/login line out
  assert_true "REQ-026: sign-in as anna with the Keycloak form" sign_in "$d"
  assert_equal "REQ-026: callback answers with 303" "$(cat "$d/status")" 303
  assert_equal "REQ-026: to the start page" "$(header_value "$d/headers2" location)" "/"
  line=$(cookie_line "$d/headers2" __Host-session)
  assert_true "REQ-026: callback sets __Host-session" test -n "$line"
  for p in "; Path=/" "; Secure" "; HttpOnly" "; SameSite=Strict"; do
    assert_contains "REQ-028: __Host-session with ${p#; }" "$line" "$p"
  done
  assert_no_text "REQ-028: __Host-session without Domain" "$line" "Domain="
  assert_contains "REQ-026: __Host-login is deleted" "$(cookie_line "$d/headers2" __Host-login)" "Max-Age=0"
  assert_true "REQ-026: cookie file contains the session" test -s "$d/session-cookie"
  assert_equal "REQ-029: no further cookies from the BFF" "$(header_value "$d/headers2" set-cookie | grep -c .)" 2
  assert_false "REQ-029: responses of the BFF contain no token" grep -q 'eyJ' "$d/headers1" "$d/headers2" "$d/body2"
  out=$(web -K "$d/callback" -b "$d/jar-before-callback" -D "$d/headers3" -o /dev/null -w '%{http_code}')
  assert_equal "REQ-027: the same callback a second time results in 400" "$out" 400
  assert_equal "REQ-027: without a new session" "$(cookie_line "$d/headers3" __Host-session)" ""
}

# ---------- API via the BFF ----------
api() {
  local d=$W/login out
  out=$(web -b "$d/jar" -H 'X-CSRF: 1' -D "$d/headers-api" -o "$d/orders" -w '%{http_code}' $APP/api/bestellungen)
  assert_equal "REQ-032: GET /api/bestellungen with session and X-CSRF: 1 results in 200" "$out" 200
  assert_contains "REQ-032: the orders arrive" "$(cat "$d/orders")" '"nummer":"B-1001"'
  assert_false "REQ-029: response without token and without cookie" grep -qiE 'eyJ|^set-cookie' "$d/orders" "$d/headers-api"
  assert_equal "REQ-033: without session 401" "$(status -H 'X-CSRF: 1' $APP/api/bestellungen)" 401
  assert_equal "REQ-033: without session and without header 401" "$(status $APP/api/bestellungen)" 401
  assert_equal "REQ-033: with invented session 401" "$(status -H 'X-CSRF: 1' -H 'Cookie: __Host-session=0123456789ABCDEF' $APP/api/bestellungen)" 401
  assert_equal "REQ-034: without header 403" "$(status -b "$d/jar" $APP/api/bestellungen)" 403
  assert_equal "REQ-034: with another value 403" "$(status -b "$d/jar" -H 'X-CSRF: true' $APP/api/bestellungen)" 403
  assert_equal "REQ-035: other target 404" "$(status -b "$d/jar" -H 'X-CSRF: 1' $APP/api/benutzer)" 404
  assert_equal "REQ-035: other method 404" "$(status -b "$d/jar" -H 'X-CSRF: 1' -X DELETE $APP/api/bestellungen)" 404
  # If the foreign header arrived as well, the order API would reject.
  out=$(web -b "$d/jar" -H 'X-CSRF: 1' -H "Authorization: Bearer $FOREIGN_TOKEN" -o /dev/null -w '%{http_code}' $APP/api/bestellungen)
  assert_equal "REQ-032: a foreign Authorization header changes nothing" "$out" 200
}

# ---------- Order API directly and issuer ----------
# An own token only for this check, bypassing the BFF, with client authentication and PKCE.
own_token() {
  local d=$W/token target out
  mkdir "$d"
  node -e 'const c=require("node:crypto"),f=require("node:fs");const v=c.randomBytes(32).toString("base64url");
    f.writeFileSync(process.argv[1]+"/verifier",v,{mode:0o600});
    f.writeFileSync(process.argv[1]+"/challenge",c.createHash("sha256").update(v).digest("base64url"))' "$d"
  web -G -c "$d/jar" -b "$d/jar" -o "$d/form" --data-urlencode response_type=code --data-urlencode "client_id=$CLIENT" \
    --data-urlencode "redirect_uri=$REDIRECT_URI" --data-urlencode scope=openid --data-urlencode "code_challenge=$(cat "$d/challenge")" \
    --data-urlencode code_challenge_method=S256 "$OIDC/auth"
  target=$(helper form <"$d/form")
  [ -n "$target" ] || return 1
  printf 'url = "%s"\n' "$target" >"$d/target"
  out=$(web -K "$d/target" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$USER_NAME" --data-urlencode "password=$PASSWORD")
  printf '%s' "$out" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' | tr -d '\n' >"$d/code"
  web -o "$d/response" --data-urlencode grant_type=authorization_code --data-urlencode "client_id=$CLIENT" \
    --data-urlencode "client_secret@$M/client-secret" --data-urlencode "code@$d/code" \
    --data-urlencode "redirect_uri=$REDIRECT_URI" --data-urlencode "code_verifier@$d/verifier" "$OIDC/token"
  [ -z "$(helper store "$d" access_token id_token refresh_token <"$d/response")" ]
}
bearer_config() { # Name, token file: curl configuration with the token so that it does not appear on any command line
  { printf 'header = "Authorization: Bearer '; cat "$2"; printf '"\n'; } >"$W/net/$1"
}
call_direct() { in_network -o /dev/null -w '%{http_code}' -K "/net/$1" http://order-api:8080/api/bestellungen; }

order_api() {
  local d=$W/token t
  assert_false "NFR-014: order API not reachable on the machine on port 8080" curl --silent --max-time 3 http://127.0.0.1:8080/api/bestellungen
  assert_true "REQ-037: own token for the check obtained" own_token
  bearer_config valid "$d/access_token"
  t=$(cat "$d/access_token")
  # Change the signature: one character in the middle, the last one only carries padding bits.
  node -e 'const f=require("node:fs");const [h,i,s]=f.readFileSync(process.argv[1],"utf8").split(".");
    f.writeFileSync(process.argv[2],[h,i,s.slice(0,20)+(s[20]==="A"?"B":"A")+s.slice(21)].join("."),{mode:0o600})' "$d/access_token" "$d/tampered"
  bearer_config tampered "$d/tampered"
  bearer_config id_token "$d/id_token"
  : >"$W/net/none"
  assert_equal "REQ-037: from the network without token 401" "$(call_direct none)" 401
  assert_equal "REQ-037: from the network with valid token 200" "$(call_direct valid)" 200
  assert_equal "REQ-037: tampered token 401" "$(call_direct tampered)" 401
  assert_equal "REQ-037: token for another audience (ID token) 401" "$(call_direct id_token)" 401
  assert_equal "REQ-037: issuer from the machine, as in the browser" \
    "$(web "$ISSUER/.well-known/openid-configuration" | helper json issuer)" "$ISSUER"
  assert_equal "REQ-037: issuer from a container is the same" \
    "$(in_network --cacert /ca.crt "$ISSUER/.well-known/openid-configuration" | helper json issuer)" "$ISSUER"
  assert_equal "REQ-037: issuer in the access token is the same" "$(helper claim iss <"$d/access_token")" "$ISSUER"
}

# ---------- Measurement ----------
measurement() {
  local c lines total
  lines=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
  total=$(echo "$lines" | awk '{ w = $2; f = 0; if (w ~ /GiB/) f = 1024; else if (w ~ /MiB/) f = 1; else if (w ~ /KiB/) f = 1 / 1024
    if (f == 0) { print 0; bad = 1; exit } sub(/[A-Za-z]+$/, "", w); s += w * f } END { if (!bad) printf "%d", s + 0.5 }')
  MEASUREMENT=$(echo "$lines" | sed "s/^$P-/  /")
  MEASUREMENT="$MEASUREMENT
  total ${total} MiB"
  for c in $(ids); do
    MEASUREMENT="$MEASUREMENT
  peak $(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c"): $(($(docker exec "$c" cat /sys/fs/cgroup/memory.peak) / 1048576)) MiB"
  done
  assert_true "NFR-010: total consumption at most 4 GB" test "$total" -gt 0 -a "$total" -le 4096
}

# ---------- Secrets ----------
secrets() {
  local name file value out
  docker inspect $(ids) $IMAGES >"$W/inspect" 2>&1
  for name in $IMAGES; do docker history --no-trunc "$name" >>"$W/inspect" 2>&1; done
  DEMO_MATERIAL=$M docker compose -f "$DEMO/compose.yaml" config >"$W/config" 2>&1
  : >"$W/logs"
  for name in $(ids); do docker logs "$name" >>"$W/logs" 2>&1; done
  : >"$W/values"
  for file in "$M/client-secret" "$M/admin-password" "$W/token/access_token" "$W/token/refresh_token" "$W/token/code" \
    "$W/login/code" "$W/login/session-cookie" "$W/login/login-cookie"; do
    value=$(cat "$file" 2>/dev/null)
    [ -n "$value" ] && printf '%s\n' "$value" >>"$W/values"
  done
  printf '%s\n' "$PASSWORD" >>"$W/values"
  assert_equal "NFR-016: all comparison values are available" "$(grep -c . "$W/values")" 9
  for name in inspect config logs; do
    assert_true "NFR-012: $name can be checked" test -s "$W/$name"
    assert_false "NFR-016: no secrets, tokens, codes, cookies or passwords in $name" grep -qF -f "$W/values" "$W/$name"
  done
  assert_false "NFR-016: no token in the logs" grep -qE 'eyJ[A-Za-z0-9_-]{10,}\.' "$W/logs"
  assert_false "NFR-012: no password generated by Spring" grep -qi 'generated security password' "$W/logs"
  assert_true "NFR-016: rejected CSRF header is in the log" grep -q 'without a valid X-CSRF header' "$W/logs"
  assert_true "NFR-016: failed login is in the log" grep -q 'Login failed' "$W/logs"
}

# ---------- What really arrives at the order API ----------
# A stand-in under the name of the order API only reports whether cookie and token arrived, never their values.
arrival() {
  local d=$W/arrival out="" deadline
  cat >"$W/net/echo.conf" <<EOF
pid /tmp/nginx.pid;
error_log /dev/stderr crit;
events {}
http {
  access_log off;
  # The key of the dummy in the map is longer than the default.
  map_hash_bucket_size 128;
  client_body_temp_path /tmp/body;
  proxy_temp_path /tmp/proxy;
  fastcgi_temp_path /tmp/fastcgi;
  uwsgi_temp_path /tmp/uwsgi;
  scgi_temp_path /tmp/scgi;
  map \$http_cookie \$cookie_state { "" none; default present; }
  map \$http_authorization \$token_state {
    "" missing;
    "Bearer $FOREIGN_TOKEN" foreign;
    "~^Bearer eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\$" exactly-one-jwt;
    default other;
  }
  server {
    listen 8080;
    location / { return 200 "cookie=\$cookie_state token=\$token_state path=\$uri"; }
  }
}
EOF
  docker stop "$(service_id order-api)" >/dev/null
  docker run -d --name "$ECHO" --network "${P}_app" --network-alias order-api --read-only --cap-drop ALL \
    --security-opt no-new-privileges --user "$(id -u):$(id -g)" --tmpfs /tmp:size=8m,mode=1777 \
    --mount "type=bind,src=$W/net/echo.conf,dst=/echo.conf,readonly" --entrypoint nginx "$NGINX" \
    -e /dev/stderr -c /echo.conf -g 'daemon off;' >/dev/null
  assert_true "REQ-032: sign-in for the arrival check" sign_in "$d"
  # Java remembers the address of a name for up to 30 s.
  deadline=$((SECONDS + 45))
  while [ "$SECONDS" -lt "$deadline" ]; do
    out=$(web -b "$d/jar" -b "other=value" -H 'X-CSRF: 1' -H "Authorization: Bearer $FOREIGN_TOKEN" $APP/api/bestellungen)
    case "$out" in cookie=*) break ;; esac
    sleep 1
  done
  assert_equal "REQ-032: no cookie and exactly the token of the session arrive at the order API" \
    "$out" "cookie=none token=exactly-one-jwt path=/api/bestellungen"
  docker rm -f "$ECHO" >/dev/null
  docker start "$(service_id order-api)" >/dev/null
}

# ---------- Request limit of the login ----------
# Late in the run: the limit stays used up for a while. The next group recreates the gateway and with it the counter.
login_limit() {
  local d=$W/limit codes foreign own neighbour unknown more typed rejected
  mkdir "$d"
  # 60 calls one after the other on one connection, far more than the 30 that are allowed at once. The query string,
  # referrer and cookie carry a marker that must not reach the log.
  codes=$(web -D "$d/headers" -o /dev/null -w '%{http_code}\n' -H 'Referer: https://x.example/limit-marker' \
    -H 'Cookie: other=limit-marker' "$APP/bff/login?limit-marker=[1-60]")
  assert_equal "NFR-014: the first login requests pass the limit" "$(head -n 20 <<<"$codes" | grep -cx 302)" 20
  assert_true "NFR-014: excess login requests are answered with 429" grep -qx 429 <<<"$codes"
  assert_equal "NFR-014: the limit answers nothing else" "$(grep -cvxE '302|429' <<<"$codes")" 0
  assert_equal "NFR-015: the 429 answers carry the security headers as well" \
    "$(grep -ci '^content-security-policy:' "$d/headers")" 60
  assert_equal "NFR-014: the limit does not affect other paths" "$(status $APP/)" 200

  # Separate counters by Sec-Fetch-Site. Several calls each: one slot per second becomes free again.
  foreign=$(from_site cross-site 60)
  assert_true "NFR-014: requests from a foreign website are limited" grep -qx 429 <<<"$foreign"
  own=$(from_site same-origin 5)
  assert_equal "NFR-014: after that the own page can still start the login" "$(grep -cx 302 <<<"$own")" 5
  neighbour=$(from_site same-site 5)
  assert_true "NFR-014: a neighbouring subdomain shares the foreign counter" grep -qx 429 <<<"$neighbour"
  unknown=$(from_site invented 5)
  assert_true "NFR-014: an unknown value shares the foreign counter" grep -qx 429 <<<"$unknown"
  more=$(from_site same-origin 60)
  assert_true "NFR-014: requests of the own page are limited as well" grep -qx 429 <<<"$more"
  typed=$(from_site none 5)
  assert_true "NFR-014: an address typed by the user shares the counter of the own page" grep -qx 429 <<<"$typed"

  # The log of the gateway: one line per rejected request and nothing else.
  sleep 1
  docker logs "$(service_id gateway)" >"$d/log" 2>&1
  rejected=$(printf '%s\n' "$codes" "$foreign" "$own" "$neighbour" "$unknown" "$more" "$typed" | grep -cx 429)
  assert_equal "NFR-016: every rejected login request is logged" "$(grep -c ' login-limit$' "$d/log")" "$rejected"
  assert_equal "NFR-016: nothing else is in the log, so no allowed request" \
    "$(grep -cvE '^[0-9T:+-]+ [0-9a-f.:]+ GET /bff/login 429 login-limit$' "$d/log")" 0
  assert_false "NFR-016: the log contains no query string, referrer or cookie" grep -qE 'limit-marker|\?' "$d/log"
}
# Status codes of a number of login starts as a browser with this Sec-Fetch-Site would send them.
from_site() {
  web -o /dev/null -w '%{http_code}\n' -H "Sec-Fetch-Site: $1" "$APP/bff/login?limit-marker=[1-$2]"
}

# ---------- Counter check: truststore ----------
# The same setup with a truststore that does not contain the certificate of the gateway: the connections have to fail
# at the certificate verification.
without_trust() {
  local d=$W/foreign-login out
  cat >"$W/override.yaml" <<EOF
secrets:
  truststore_p12:
    file: $W/foreign/material/truststore.p12
EOF
  # The gateway is recreated as well so that it knows the new addresses of the services.
  DEMO_MATERIAL=$M DEMO_UID=$(id -u) DEMO_GID=$(id -g) docker compose -p "$P" -f "$DEMO/compose.yaml" -f "$W/override.yaml" \
    up -d --no-deps --pull never --no-build --force-recreate --wait --wait-timeout 90 bff order-api gateway >"$W/override.log" 2>&1
  assert_equal "NFR-013: services with a foreign truststore start" "$?" 0
  mkdir "$d"
  # The BFF already fails to load the metadata of the identity server, so the login does not even start.
  out=$(web -D "$d/headers" -o /dev/null -w '%{http_code}' $APP/bff/login)
  assert_equal "NFR-013: without a matching truststore the login at the BFF fails" "$out" 503
  assert_equal "NFR-013: and no session is created" "$(cookie_line "$d/headers" __Host-session)" ""
  assert_true "NFR-013: the cause is the certificate verification" \
    grep -qE 'Login failed: .*\((SunCertPathBuilderException|SSLHandshakeException)\)' <<<"$(docker logs "$(service_id bff)" 2>&1)"
  out=$(call_direct valid)
  assert_false "NFR-013: the order API cannot load keys without truststore" test "$out" = 200
  assert_true "NFR-013: there too at the certificate verification" grep -q 'PKIX path building failed' <<<"$(docker logs "$(service_id order-api)" 2>&1)"
  assert_false "NFR-016: the error logs contain no token either" \
    grep -qE 'eyJ[A-Za-z0-9_-]{10,}\.' <<<"$(docker logs "$(service_id bff)" 2>&1; docker logs "$(service_id order-api)" 2>&1)"
}

STARTED=$SECONDS
START_DURATION=0
MEASUREMENT=""
if prepare && start_demo; then
  hardening
  gateway
  login_start
  login
  api
  order_api
  measurement
  secrets
  arrival
  login_limit
  without_trust
fi

echo
echo "Start until ready: ${START_DURATION}s, total: $((SECONDS - STARTED))s"
[ -n "$MEASUREMENT" ] && printf 'Memory:\n%s\n' "$MEASUREMENT"
echo "$PASSED passed, $FAILED failed, expected $EXPECTED"
if [ "$FAILED" -ne 0 ] || [ "$PASSED" -ne "$EXPECTED" ]; then
  echo "Check FAILED."
  exit 1
fi
echo "All checks passed."
