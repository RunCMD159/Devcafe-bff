#!/usr/bin/env bash
# Gate of task T-020: demo.sh setup and the check of the prerequisites (REQ-051, NFR-012, NFR-013).
# Needs only Docker and the locally present images, no administrator rights. Changes nothing on the machine and does not
# touch demo/.local/: everything is created in an own directory (DEMO_LOCAL_DIR).
# The hosts file, the port, the platform and the trust store are replaced in test mode.
set -u
umask 077

HERE=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HERE/.." && pwd)
SCRIPT=$DEMO/demo.sh
IMAGE=devcafe-demo/certificate:local
JDK=eclipse-temurin@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78
BASE=eclipse-temurin@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
EXPECTED=160 # Number of checks: a group that was aborted must not turn green.

for image in "$BASE" "$JDK"; do
  docker image inspect "$image" >/dev/null 2>&1 || {
    echo "ERROR: Image not present locally or Docker is not running: $image"
    echo "The checks download nothing and skip nothing."
    exit 1
  }
done
IMAGE_EXISTED=no
docker image inspect "$IMAGE" >/dev/null 2>&1 && IMAGE_EXISTED=yes

W=$(mktemp -d "${TMPDIR:-/tmp}/devcafe-setup.XXXXXX") || exit 1
W=$(cd "$W" && pwd -P)
BLOCKER=devcafe-test-port-$$
clean_up() {
  docker rm -f "$BLOCKER" "$LEFTOVER" >/dev/null 2>&1
  rm -rf "$W"
  [ "$IMAGE_EXISTED" = no ] && docker image rm "$IMAGE" >/dev/null 2>&1
}
trap clean_up EXIT
trap 'exit 130' INT TERM

ok() { echo "OK $1"; }
fail() { echo "FAIL $1${2:+: $2}"; }
assert_equal() { if [ "$2" = "$3" ]; then ok "$1"; else fail "$1" "expected '$3', got '$2'"; fi; }
assert_contains() { case "$2" in *"$3"*) ok "$1" ;; *) fail "$1" "'$3' is missing in: $(echo "$2" | tr '\n' ' ')" ;; esac; }
# Never names the searched value: it can be a secret.
assert_absent() { case "$2" in *"$3"*) fail "$1" "the searched value is in the output" ;; *) ok "$1" ;; esac; }
permissions() { ls -ld "$1" | cut -c1-10; }
checksum() { (cd "$1" && cksum ./* 2>/dev/null); }
count_causes() { echo "$1" | grep -c '^URSACHE:'; }
count_entries() { ls -A "$1" 2>/dev/null | wc -l | tr -d ' '; }

# Free port for the check of "Port 443": tries until no connection can be established.
free_port() {
  local p
  while :; do
    p=$((20000 + RANDOM % 20000))
    (exec 3<>"/dev/tcp/127.0.0.1/$p") 2>/dev/null || break
  done
  echo "$p"
}
PORT=$(free_port)
# Replacement for sudo: if demo.sh ever calls it, a trace stays behind.
mkdir -p "$W/bin-sudo"
for f in sudo doas; do
  printf '#!/bin/sh\ntouch "%s"\nexit 1\n' "$W/sudo-called" >"$W/bin-sudo/$f"
  chmod 700 "$W/bin-sudo/$f"
done
export PATH="$W/bin-sudo:$PATH"
export DEMO_LOCAL_DIR="$W/local"
# Own project name: a running demo shall not influence the checks.
export COMPOSE_PROJECT_NAME=devcafe-test-$$
LEFTOVER=devcafe-test-rest-$$

HOSTNAMES="app.example.com login.example.com"
printf '127.0.0.1 localhost\n127.0.0.1 %s # test\n' "$HOSTNAMES" >"$W/hosts"
printf '127.0.0.1 localhost\n' >"$W/hosts-empty"

# demo.sh in test mode, everything replaced explicitly. Usage: demo [VAR=VALUE ...] -- command ...
demo() {
  local extra=""
  while [ "$1" != -- ]; do
    extra="$extra $1"
    shift
  done
  shift
  # shellcheck disable=SC2086
  env DEMO_TEST_MODE=1 DEMO_TEST_PLATFORM=linux DEMO_TEST_HOSTS="$W/hosts" DEMO_TEST_PORT="$PORT" \
    DEMO_TEST_TRUST_FILE="$W/trust" $extra bash "$SCRIPT" "$@" 2>&1
}

static_checks() {
  if bash -n "$SCRIPT" 2>/dev/null; then ok "REQ-051: demo.sh is valid shell"; else fail "REQ-051: demo.sh is valid shell"; fi
  assert_equal "REQ-051: unknown command ends with a usage hint" "$(bash "$SCRIPT" doesnotexist >/dev/null 2>&1; echo $?)" 2
}

# ---------- Setup: generate once, all reading checks use this material ----------
set_up() {
  local out code started=$SECONDS
  out=$(demo -- setup)
  code=$?
  echo "$((SECONDS - started))" >"$W/duration-setup"
  assert_equal "NFR-012: setup succeeds" "$code" 0
  [ "$code" -eq 0 ] || echo "$out" | sed 's/^/    /'
  M=$DEMO_LOCAL_DIR/material
  assert_equal "NFR-012: directory only for the user (0700)" "$(permissions "$DEMO_LOCAL_DIR") $(permissions "$M")" "drwx------ drwx------"
  local open_files="" f
  for f in "$M"/*; do [ "$(permissions "$f")" = "-rw-------" ] || open_files="$open_files ${f##*/}"; done
  assert_equal "NFR-012: all files only for the user (0600)" "$open_files" ""
  assert_equal "NFR-012: exactly the expected files, no key of the certificate authority" \
    "$(ls -A "$M" | LC_ALL=C sort | tr '\n' ' ')" "admin-password ca-name ca.crt client-secret server.crt server.key truststore.p12 "
  assert_absent "NFR-012: output of setup without client secret" "$out" "$(cat "$M/client-secret" 2>/dev/null || echo MISSING)"
  assert_absent "NFR-012: output of setup without admin password" "$out" "$(cat "$M/admin-password" 2>/dev/null || echo MISSING)"
  assert_absent "NFR-012: output of setup without key" "$out" "PRIVATE KEY"
  assert_contains "REQ-051: setup names the commands to trust" "$out" "update-ca-certificates"
  assert_contains "REQ-051: setup names the commands for Firefox" "$out" "Firefox"
  assert_contains "REQ-051: setup names the hosts entry" "$out" "tee -a /etc/hosts"
  assert_contains "NFR-013: setup names the teardown" "$out" "Rückbau"
  cp "$M/ca.crt" "$W/trust" 2>/dev/null
}

# ---------- Group: properties of the certificates (one container after the other) ----------
certificates() {
  mkdir -p "$W/out"
  docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --tmpfs /tmp:rw,mode=1777 \
    --mount "type=bind,src=$DEMO_LOCAL_DIR/material,dst=/material,readonly" \
    --mount "type=bind,src=$W/out,dst=/out" \
    --mount "type=bind,src=$HERE/certificate-in-container.sh,dst=/check.sh,readonly" \
    "$IMAGE" /check.sh 2>&1
}

java_tls() {
  docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --tmpfs /tmp:rw,mode=1777 -e HOME=/tmp \
    --mount "type=bind,src=$DEMO_LOCAL_DIR/material,dst=/material,readonly" \
    --mount "type=bind,src=$W/out/extra,dst=/extra,readonly" \
    --mount "type=bind,src=$HERE/CheckTls.java,dst=/check/CheckTls.java,readonly" \
    "$JDK" java -XX:-UsePerfData /check/CheckTls.java /material /extra 2>&1 && echo "EOF java"
}

# ---------- Group: prerequisites (REQ-051) ----------
# Expects exactly one cause with remedy and error status. Usage: assert_single_cause NAME TEXT [VAR=VALUE ...]
assert_single_cause() {
  local name=$1 text=$2 out code
  shift 2
  out=$(demo "$@" -- start)
  code=$?
  assert_equal "REQ-051: $name: error status" "$code" 1
  assert_contains "REQ-051: $name: names the cause" "$out" "$text"
  assert_equal "REQ-051: $name: no further cause" "$(count_causes "$out")" 1
  assert_contains "REQ-051: $name: names the remedy" "$out" "ABHILFE:"
}

prerequisites() {
  local out code bin f
  out=$(demo -- start)
  code=$?
  assert_equal "REQ-051: all met: own status because the test mode starts nothing" "$code" 3
  assert_equal "REQ-051: all met: no cause" "$(count_causes "$out")" 0
  assert_contains "REQ-051: all met: no faked success" "$out" "keine Dienste gestartet"
  assert_contains "REQ-051: test mode is announced loudly" "$out" "TESTMODUS"

  # Without DEMO_TEST_MODE the replacement values have no effect: they cannot be used to bypass checks silently.
  out=$(env DEMO_TEST_HOSTS="$W/hosts" DEMO_TEST_PLATFORM=wsl DEMO_TEST_TRUST_FILE="$W/trust" \
    bash "$SCRIPT" start 2>&1)
  assert_contains "REQ-051: replacement values without test mode are reported and ignored" "$out" "werden ignoriert"
  assert_absent "REQ-051: replacement values without test mode do not change the checked file" "$out" "$W/hosts"

  printf '127.0.0.1 login.example.com\n' >"$W/h1"
  assert_single_cause "hosts entry for app missing" "app.example.com fehlt" DEMO_TEST_HOSTS="$W/h1"
  printf '127.0.0.1 app.example.com\n# 127.0.0.1 login.example.com\n' >"$W/h2"
  assert_single_cause "hosts entry for login only commented out" "login.example.com fehlt" DEMO_TEST_HOSTS="$W/h2"
  printf '192.0.2.7 app.example.com\r\n127.0.0.1 login.example.com\r\n' >"$W/h3"
  assert_single_cause "hosts entry points elsewhere" "192.0.2.7" DEMO_TEST_HOSTS="$W/h3"

  docker run -d --name "$BLOCKER" --read-only --cap-drop ALL -p "127.0.0.1:$PORT:8443" \
    "$IMAGE" -c 'exec sleep 120' >/dev/null 2>&1 || fail "REQ-051: occupy port for the check"
  assert_single_cause "port in use" "Port $PORT auf 127.0.0.1 ist belegt"
  docker rm -f "$BLOCKER" >/dev/null 2>&1

  assert_single_cause "certificate not trusted" "nicht als vertrauenswürdig" DEMO_TEST_TRUST_FILE="$W/hosts-empty"

  mkdir -p "$W/empty"
  assert_single_cause "certificate missing" "Zertifikat fehlt" DEMO_LOCAL_DIR="$W/empty"
  copy() { rm -rf "$W/$1" && mkdir -p "$W/$1" && cp -Rp "$2" "$W/$1/material"; }
  copy incomplete "$DEMO_LOCAL_DIR/material"
  rm -f "$W/incomplete/material/client-secret"
  assert_single_cause "secret missing" "client-secret" DEMO_LOCAL_DIR="$W/incomplete"
  copy old "$W/out/expired"
  assert_single_cause "certificate expired" "abgelaufen" DEMO_LOCAL_DIR="$W/old" DEMO_TEST_TRUST_FILE="$W/old/material/ca.crt"
  copy tight "$W/out/soon"
  assert_single_cause "certificate expires soon" "weniger als 24 Stunden" DEMO_LOCAL_DIR="$W/tight" DEMO_TEST_TRUST_FILE="$W/tight/material/ca.crt"
  copy key "$DEMO_LOCAL_DIR/material"
  cp "$W/out/extra/foreign.key" "$W/key/material/server.key"
  assert_single_cause "key does not match" "passen nicht zusammen" DEMO_LOCAL_DIR="$W/key"
  copy authority "$DEMO_LOCAL_DIR/material"
  cp "$W/out/soon/ca.crt" "$W/out/soon/ca-name" "$W/out/expired/truststore.p12" "$W/authority/material/"
  cp "$W/out/extra/ca.crt" "$W/authority/material/ca.crt"
  assert_single_cause "certificate does not match the certificate authority" "passt nicht zur Zertifizierungsstelle" DEMO_LOCAL_DIR="$W/authority"
  copy permissions "$DEMO_LOCAL_DIR/material"
  chmod 644 "$W/permissions/material/server.key"
  assert_single_cause "permissions too open" "Rechte" DEMO_LOCAL_DIR="$W/permissions"

  # Docker: real cases instead of replacement values, only via PATH and DOCKER_HOST.
  assert_single_cause "Docker not running" "Docker läuft nicht" DOCKER_HOST=unix:///not/present.sock
  bin=$W/bin-bare
  mkdir -p "$bin"
  for f in bash sh env dirname basename cat ls cut grep sed awk tr id uname mkdir rm mv chmod find sort head tail mktemp wc sleep cksum rmdir; do
    ln -s "$(command -v $f)" "$bin/$f"
  done
  assert_single_cause "Docker missing" "Docker ist nicht installiert" PATH="$bin"
  mkdir -p "$W/bin-compose"
  cat >"$W/bin-compose/docker" <<EOF
#!/bin/sh
[ "\$1" = compose ] && { echo "docker: 'compose' is not a docker command." >&2; exit 1; }
exec "$(command -v docker)" "\$@"
EOF
  chmod 700 "$W/bin-compose/docker"
  assert_single_cause "Compose missing" "Docker Compose fehlt" PATH="$W/bin-compose:$PATH"

  # Several causes together: all are named.
  out=$(demo DEMO_LOCAL_DIR="$W/empty" DEMO_TEST_HOSTS="$W/hosts-empty" PATH="$W/bin-compose:$PATH" -- start)
  code=$?
  assert_equal "REQ-051: several causes: error status" "$code" 1
  assert_equal "REQ-051: several causes: all four" "$(count_causes "$out")" 4
  for f in "app.example.com fehlt" "login.example.com fehlt" "Zertifikat fehlt" "Docker Compose fehlt"; do
    assert_contains "REQ-051: several causes: '$f'" "$out" "$f"
  done

  # WSL2: the browser runs under Windows, therefore the hosts file of Windows counts as well.
  mkdir -p "$W/bin-wsl"
  cat >"$W/bin-wsl/certutil.exe" <<EOF
#!/bin/sh
for a in "\$@"; do [ "\$a" = "\$(cat "$DEMO_LOCAL_DIR/material/ca-name")" ] && exit 0; done
exit 1
EOF
  chmod 700 "$W/bin-wsl/certutil.exe"
  printf '127.0.0.1 login.example.com\r\n' >"$W/hosts-win"
  assert_single_cause "WSL2 without entry under Windows (app)" "app.example.com fehlt in $W/hosts-win" \
    DEMO_TEST_PLATFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/hosts-win" PATH="$W/bin-wsl:$PATH"
  cp "$W/hosts" "$W/hosts-win"
  out=$(demo DEMO_TEST_PLATFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/hosts-win" PATH="$W/bin-wsl:$PATH" -- start)
  assert_equal "REQ-051: WSL2 with both entries is met" "$?" 3
  assert_single_cause "WSL2 without readable Windows hosts file" "nicht lesbar" \
    DEMO_TEST_PLATFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/doesnotexist" PATH="$W/bin-wsl:$PATH"
  echo "EOF prerequisites"
}

# ---------- Group: repetition, replacing, abort, removal ----------
repetition() {
  local out code before after d=$W/repeat
  mkdir -p "$d" && cp -Rp "$DEMO_LOCAL_DIR/material" "$d/material"
  before=$(checksum "$d/material")
  out=$(demo DEMO_LOCAL_DIR="$d" -- setup)
  assert_equal "NFR-012: second run succeeds" "$?" 0
  assert_contains "NFR-012: second run says that it keeps the material" "$out" "bleibt erhalten"
  assert_equal "NFR-012: second run changes nothing" "$(checksum "$d/material")" "$before"

  cp "$W/out/expired/"* "$d/material/"
  before=$(checksum "$d/material")
  out=$(demo DEMO_LOCAL_DIR="$d" -- setup)
  assert_equal "NFR-013: expired material: setup without option aborts" "$?" 1
  assert_contains "NFR-013: expired material: names the option" "$out" "setup --new"
  assert_contains "NFR-013: expired material: names that trust has to be renewed" "$out" "erneut"
  assert_equal "NFR-013: expired material stays unchanged without the option" "$(checksum "$d/material")" "$before"

  out=$(demo DEMO_LOCAL_DIR="$d" -- setup --new)
  assert_equal "NFR-012: setup --new succeeds" "$?" 0
  after=$(checksum "$d/material")
  if [ "$after" != "$before" ] && ! cmp -s "$d/material/client-secret" "$W/out/expired/client-secret"; then
    ok "NFR-012: setup --new generates new material"
  else fail "NFR-012: setup --new generates new material"; fi
  assert_contains "NFR-013: setup --new names the teardown of the old authority" "$out" "$(cat "$W/out/expired/ca-name")"
  assert_equal "NFR-012: no leftovers after --new" "$(ls -A "$d" | tr '\n' ' ')" "material "

  # Abort: a replacement for docker leaves half-written files while generating and fails or aborts demo.sh.
  mkdir -p "$W/bin-abort"
  cat >"$W/bin-abort/docker" <<EOF
#!/bin/sh
for a in "\$@"; do
  case "\$a" in
    type=bind,src=*,dst=/output)
      target=\${a#type=bind,src=}; target=\${target%,dst=/output}
      echo half >"\$target/ca.crt"
      [ "\$ABORT" = signal ] && kill -TERM \$PPID
      exit 1 ;;
  esac
done
exec "$(command -v docker)" "\$@"
EOF
  chmod 700 "$W/bin-abort/docker"
  local kind
  for kind in error signal; do
    out=$(demo DEMO_LOCAL_DIR="$W/ab-$kind" PATH="$W/bin-abort:$PATH" ABORT=$kind -- setup)
    code=$?
    if [ "$code" -ne 0 ]; then ok "NFR-012: abort ($kind) ends with error status"; else fail "NFR-012: abort ($kind) ends with error status"; fi
    assert_equal "NFR-012: abort ($kind) leaves nothing half-written" "$(count_entries "$W/ab-$kind")" 0
  done
  before=$(checksum "$d/material")
  demo DEMO_LOCAL_DIR="$d" PATH="$W/bin-abort:$PATH" ABORT=signal -- setup --new >/dev/null
  assert_equal "NFR-012: aborted --new leaves the old material unchanged" "$(checksum "$d/material") $(ls -A "$d" | tr '\n' ' ')" "$before material "

  echo foreign >"$d/own-file"
  out=$(demo DEMO_LOCAL_DIR="$d" -- remove)
  assert_equal "NFR-012: remove reports unknown files with error status" "$?" 1
  assert_equal "NFR-012: remove only deletes its own files" "$(ls -A "$d" | tr '\n' ' ')" "own-file "
  assert_contains "NFR-012: remove lists what it deletes" "$out" "server.key"
  assert_contains "NFR-013: remove explains the teardown of the hosts entries" "$out" "/etc/hosts"
  assert_contains "NFR-013: remove explains the teardown of the trust" "$out" "update-ca-certificates --fresh"
  rm "$d/own-file" && cp -Rp "$DEMO_LOCAL_DIR/material" "$d/material"
  demo DEMO_LOCAL_DIR="$d" -- remove >/dev/null
  assert_equal "NFR-012: remove deletes the directory" "$?$([ -e "$d" ] && echo " present")" 0
  echo "EOF repetition"
}

# ---------- Group: renewal while containers exist ----------
with_containers() {
  local out before d=$W/running
  mkdir -p "$d" && cp -Rp "$DEMO_LOCAL_DIR/material" "$d/material"
  # A created, never started container is enough: it carries the project name.
  docker create --name "$LEFTOVER" --label "com.docker.compose.project=$COMPOSE_PROJECT_NAME" "$IMAGE" >/dev/null 2>&1 ||
    fail "REQ-050: create container for the check"
  before=$(checksum "$d/material")
  out=$(demo DEMO_LOCAL_DIR="$d" -- setup --new)
  assert_equal "REQ-050: setup --new with existing containers: error status" "$?" 1
  assert_contains "REQ-050: setup --new with existing containers: names the cause" "$out" "Container der Demo"
  assert_contains "REQ-050: setup --new with existing containers: names the remedy" "$out" "demo/demo.sh stop"
  assert_equal "REQ-050: setup --new with existing containers replaces nothing" \
    "$(checksum "$d/material") $(ls -A "$d" | tr '\n' ' ')" "$before material "
  demo DEMO_LOCAL_DIR="$d/empty" -- setup >/dev/null
  assert_equal "REQ-050: without material setup generates nothing while containers exist" "$?$([ -e "$d/empty" ] && echo " created")" 1
  demo DEMO_LOCAL_DIR="$d" -- setup >/dev/null
  assert_equal "REQ-050: setup with valid material remains possible with existing containers" "$?" 0
  docker rm -f "$LEFTOVER" >/dev/null 2>&1
  echo "EOF with_containers"
}

# ---------- Group: teardown per platform (NFR-013) ----------
# Files that the shown removal commands (Arch) refer to.
command_files() { echo "$1" | sed -n 's/.*trust anchor --remove "\([^"]*\)".*/\1/p'; }
# Number of named files that exist, and number of named files.
all_present() {
  local f present=0 n=0
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    n=$((n + 1))
    [ -s "$f" ] && present=$((present + 1))
  done <<EOF
$(command_files "$1" | LC_ALL=C sort -u)
EOF
  echo "$present of $n"
}
assert_same_file() { if cmp -s "$2" "$3"; then ok "$1"; else fail "$1"; fi; }

teardown() {
  local out d=$W/arch
  mkdir -p "$d" && cp -Rp "$DEMO_LOCAL_DIR/material" "$d/material"
  cp "$d/material/ca.crt" "$W/old-ca.crt"
  out=$(demo DEMO_LOCAL_DIR="$d" DEMO_TEST_TRUST_KIND=arch -- setup --new)
  assert_equal "NFR-013: Arch: setup --new succeeds" "$?" 0
  cp "$d/material/ca.crt" "$W/new-ca.crt"
  assert_same_file "NFR-013: Arch: after --new the first command removes the old authority" \
    "$(command_files "$out" | head -n 1)" "$W/old-ca.crt"
  assert_same_file "NFR-013: Arch: the teardown of the instructions removes the new authority" \
    "$(command_files "$out" | tail -n 1)" "$W/new-ca.crt"
  out=$(demo DEMO_LOCAL_DIR="$d" DEMO_TEST_TRUST_KIND=arch -- remove)
  assert_equal "NFR-013: Arch: remove succeeds" "$?" 0
  assert_equal "NFR-013: Arch: after remove the commands for old and new authority work" "$(all_present "$out")" "2 of 2"
  assert_equal "NFR-012: Arch: remove keeps only the store for the teardown" "$(ls -A "$d" | tr '\n' ' ')" "teardown "
  assert_equal "NFR-012: Arch: the store holds only certificates, no key" \
    "$(ls -A "$d/teardown" | grep -c '\.crt$') $(ls -A "$d/teardown" | wc -l | tr -d ' ') $(cat "$d/teardown"/* | grep -c 'PRIVATE KEY')" "2 2 0"
  assert_contains "NFR-013: Arch: remove says what stays" "$out" "Es bleibt"
  assert_contains "NFR-013: Arch: remove names how to delete the rest" "$out" "rmdir '$d'"
  out=$(demo DEMO_LOCAL_DIR="$d" DEMO_TEST_TRUST_KIND=arch -- remove)
  assert_equal "NFR-013: Arch: repeated remove still names the commands" "$? $(all_present "$out")" "0 2 of 2"

  d=$W/fedora
  mkdir -p "$d" && cp -Rp "$DEMO_LOCAL_DIR/material" "$d/material"
  out=$(demo DEMO_LOCAL_DIR="$d" DEMO_TEST_TRUST_KIND=fedora -- setup)
  assert_contains "NFR-013: Fedora: teardown without file" "$out" \
    "sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust"
  assert_contains "NFR-013: teardown names the deletion of the hosts file backup" "$out" "sudo rm /etc/hosts.devcafe-backup"
  demo DEMO_LOCAL_DIR="$d" DEMO_TEST_TRUST_KIND=fedora -- remove >/dev/null
  assert_equal "NFR-012: Fedora: remove deletes the directory" "$?$([ -e "$d" ] && echo " present")" 0
  echo "EOF teardown"
}

started=$SECONDS
static_checks >"$W/1.log"
set_up >>"$W/1.log"
certificates >"$W/2.log"
# At most three containers at the same time: the prerequisites need up to two (occupied port and check), so Java and
# the repetition run one after the other next to them.
{ java_tls >"$W/3.log"; repetition >"$W/5.log"; with_containers >"$W/6.log"; teardown >"$W/7.log"; } &
prerequisites >"$W/4.log" &
wait
if [ -e "$W/sudo-called" ]; then fail "REQ-051: demo.sh never calls sudo"; else ok "REQ-051: demo.sh never calls sudo"; fi >>"$W/1.log"

cat "$W"/[1-7].log | grep -v '^EOF '
passed=$(cat "$W"/[1-7].log | grep -c '^OK ')
failed_count=$(cat "$W"/[1-7].log | grep -c '^FAIL ')
for group in certificate java prerequisites repetition with_containers teardown; do
  cat "$W"/[2-7].log | grep -qx "EOF $group" || {
    echo "FAIL group $group did not run to the end"
    failed_count=$((failed_count + 1))
  }
done
echo
echo "Duration setup: $(cat "$W/duration-setup")s, total: $((SECONDS - started))s"
echo "$passed passed, $failed_count failed, expected $EXPECTED"
if [ "$failed_count" -ne 0 ] || [ "$passed" -ne "$EXPECTED" ]; then
  echo "Check FAILED."
  exit 1
fi
echo "All checks passed."
