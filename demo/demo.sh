#!/usr/bin/env bash
# Set up, start, stop and remove the demo system. Runs with bash 3.2 (macOS), on Linux and in WSL2 and needs
# nothing but standard shell commands besides Docker.
#
# This script never changes the hosts file or a certificate store and never calls sudo. It shows the necessary
# commands and checks the result.
#
# Variables:
#   DEMO_LOCAL_DIR          location of certificate and secrets (default: demo/.local). Caution: only the default
#                           location is excluded from Git.
#   DEMO_TEST_MODE=1        only for demo/checks: permits the substitute values DEMO_TEST_HOSTS,
#                           DEMO_TEST_WINDOWS_HOSTS, DEMO_TEST_PLATFORM, DEMO_TEST_PORT,
#                           DEMO_TEST_TRUST_FILE and DEMO_TEST_TRUST_KIND. In test mode services are never
#                           started, stopped or removed.
#   DEMO_ACCESS_TOKEN_SECONDS  lifetime of the access token in seconds (default 60, allowed 15 to 3600).
#   DEMO_START_TIMEOUT      seconds that start waits for readiness (default 120).
#
# Status: 0 done, 1 prerequisite missing or error, 2 wrong call,
#         3 test mode: prerequisites met, nothing was started.
set -u
umask 077

DEMO_DIR=$(cd "$(dirname "$0")" && pwd) || exit 1
CERT_DIR=$DEMO_DIR/certificate
IMAGE=devcafe-demo/certificate:local
SERVICE_IMAGES="devcafe-demo/keycloak:local devcafe-demo/gateway:local devcafe-demo/bff:local devcafe-demo/order-api:local"
# Order for messages: the gateway waits for all others, it comes last.
SERVICES="keycloak bff order-api gateway"
PROJECT=${COMPOSE_PROJECT_NAME:-devcafe-demo}
TOKEN_SECONDS=${DEMO_ACCESS_TOKEN_SECONDS:-60}
START_TIMEOUT=${DEMO_START_TIMEOUT:-120}
HOSTNAMES="app.example.com login.example.com"
MARKER="# devcafe-demo"
HOSTS_ENTRY="127.0.0.1 $HOSTNAMES $MARKER"

LOCAL_DIR=${DEMO_LOCAL_DIR:-$DEMO_DIR/.local}
case "$LOCAL_DIR" in /*) ;; *) LOCAL_DIR=$PWD/$LOCAL_DIR ;; esac
MATERIAL=$LOCAL_DIR/material
# Public certificates that the teardown on Arch still needs; never keys.
TEARDOWN_DIR=$LOCAL_DIR/teardown
# Corresponds to MATERIAL_FILES in certificate/functions.sh.
MATERIAL_FILES="ca.crt ca-name server.crt server.key truststore.p12 client-secret admin-password"

# ---------- Test mode ----------
TEST_MODE=no
HOSTS_FILE=/etc/hosts
WINDOWS_HOSTS=/mnt/c/Windows/System32/drivers/etc/hosts
PORT=443
PLATFORM=""
TRUST_FILE=""
TRUST_KIND=""
if [ "${DEMO_TEST_MODE:-}" = 1 ]; then
  TEST_MODE=yes
  HOSTS_FILE=${DEMO_TEST_HOSTS:-$HOSTS_FILE}
  WINDOWS_HOSTS=${DEMO_TEST_WINDOWS_HOSTS:-$WINDOWS_HOSTS}
  PORT=${DEMO_TEST_PORT:-$PORT}
  PLATFORM=${DEMO_TEST_PLATFORM:-}
  TRUST_FILE=${DEMO_TEST_TRUST_FILE:-}
  TRUST_KIND=${DEMO_TEST_TRUST_KIND:-}
  echo "TESTMODUS: Prüfungen laufen gegen ersetzte Quellen. Nichts davon gilt für den echten Betrieb." >&2
elif [ -n "${DEMO_TEST_HOSTS:-}${DEMO_TEST_WINDOWS_HOSTS:-}${DEMO_TEST_PORT:-}${DEMO_TEST_PLATFORM:-}${DEMO_TEST_TRUST_FILE:-}${DEMO_TEST_TRUST_KIND:-}" ]; then
  echo "Hinweis: DEMO_TEST_*-Variablen gelten nur im Testmodus und werden ignoriert." >&2
fi
if [ -z "$PLATFORM" ]; then
  if [ "$(uname -s)" = Darwin ]; then
    PLATFORM=macos
  elif grep -qi microsoft /proc/version 2>/dev/null; then
    PLATFORM=wsl
  else
    PLATFORM=linux
  fi
fi

usage() {
  cat <<'EOF'
Aufruf: demo/demo.sh <befehl>
  setup [--new]  Zertifikat und Geheimnisse für diesen Rechner erzeugen; --new ersetzt vorhandene
  start [--skip-host-check]
                 Voraussetzungen prüfen, alle Dienste starten und auf Bereitschaft warten.
                 Die Option lässt nur die Prüfung von Hosts-Eintrag und Vertrauen aus (für automatische Tests).
  stop           Dienste anhalten und Container entfernen
  remove         Container, Netze, Images, Zertifikat und Geheimnisse löschen und den Rückbau erklären
EOF
}

# ---------- Causes ----------
CAUSE_COUNT=0
cause() { # cause, remedy lines ...
  CAUSE_COUNT=$((CAUSE_COUNT + 1))
  printf 'URSACHE: %s\n' "$1" >&2
  shift
  local prefix="  ABHILFE:" line
  for line in "$@"; do
    printf '%s %s\n' "$prefix" "$line" >&2
    prefix="          "
  done
}

# ---------- Docker ----------
DOCKER_DA=no
check_docker() {
  local message
  if ! command -v docker >/dev/null 2>&1; then
    cause "Docker ist nicht installiert." \
      "Docker Desktop (macOS, Windows mit WSL2) oder Docker Engine (Linux) installieren: https://docs.docker.com/get-docker/"
    return
  fi
  if ! message=$(docker version --format '{{.Server.Version}}' 2>&1); then
    case "$message" in
      *"permission denied"*)
        cause "Docker läuft, aber dein Benutzer darf nicht darauf zugreifen." \
          "Benutzer in die Gruppe docker aufnehmen und neu anmelden: https://docs.docker.com/engine/install/linux-postinstall/"
        ;;
      *)
        cause "Docker läuft nicht oder ist nicht erreichbar." \
          "Docker Desktop starten beziehungsweise den Docker-Dienst starten; unter WSL2 die Integration in Docker Desktop einschalten." \
          "Prüfen mit: docker version"
        ;;
    esac
    return
  fi
  DOCKER_DA=yes
}

COMPOSE_DA=no
check_compose() {
  command -v docker >/dev/null 2>&1 || return 0
  if docker compose version >/dev/null 2>&1; then
    COMPOSE_DA=yes
  else
    cause "Docker Compose fehlt." "Das Compose-Plugin installieren: https://docs.docker.com/compose/install/"
  fi
}

image_exists() { docker image inspect "$IMAGE" >/dev/null 2>&1; }

# Common restrictions of all containers of this script: no root, read-only, no privileges.
RUN_USER="$(id -u):$(id -g)"
detect_user() {
  # Docker operated without root privileges maps root in the container to the own user.
  case "$(docker info --format '{{.SecurityOptions}}' 2>/dev/null)" in
    *rootless*) RUN_USER=0:0 ;;
  esac
}
restricted_run() {
  docker run --rm --read-only --cap-drop ALL --security-opt no-new-privileges --pids-limit 256 \
    --user "$RUN_USER" "$@"
}

# Always call Compose with the same values. The services run as the user who owns the files. dc_exec replaces the
# calling shell with docker: started in the background, $! is then the PID of docker itself.
dc_exec() {
  export DEMO_MATERIAL="$MATERIAL" DEMO_UID="${RUN_USER%:*}" DEMO_GID="${RUN_USER#*:}" DEMO_ACCESS_TOKEN_SECONDS="$TOKEN_SECONDS"
  exec docker compose -p "$PROJECT" -f "$DEMO_DIR/compose.yaml" "$@"
}
dc() { (dc_exec "$@"); }
container_of() { # service: containers of this project, including stopped ones
  docker ps -aq --filter "label=com.docker.compose.project=$PROJECT" --filter "label=com.docker.compose.service=$1"
}
service_state() { # service: healthy, starting, unhealthy, exited, created or missing
  local id
  id=$(container_of "$1")
  [ -n "$id" ] || { echo missing_state; return; }
  docker inspect -f '{{if and .State.Running .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null ||
    echo missing_state
}

# ---------- Hosts file ----------
addresses() { # name, file: addresses of all effective lines with this name
  awk -v n="$1" '{ sub(/\r$/, ""); sub(/^\357\273\277/, ""); sub(/#.*/, "")
    for (i = 2; i <= NF; i++) if (tolower($i) == n) { print $1; next } }' "$2"
}

hosts_remedy() { # linux|macos|windows
  if [ "$1" = windows ]; then
    printf '%s\n' "In einer PowerShell als Administrator: Add-Content -Path \"\$env:SystemRoot\\System32\\drivers\\etc\\hosts\" -Value \"\`r\`n$HOSTS_ENTRY\""
    return
  fi
  local suffix=""
  [ "$1" = macos ] && suffix=" && sudo dscacheutil -flushcache && sudo killall -HUP mDNSResponder"
  printf '%s\n' "printf '\\n%s\\n' '$HOSTS_ENTRY' | sudo tee -a /etc/hosts$suffix"
}

check_hosts_file() { # file, linux|macos|windows
  local file=$1 kind=$2 name found wrong
  if [ ! -r "$file" ]; then
    cause "Hosts-Datei $file ist nicht lesbar, die Einträge lassen sich nicht prüfen." \
      "Pfad und Leserechte prüfen. Unter WSL2 muss das Windows-Laufwerk C: unter /mnt/c eingebunden sein."
    return
  fi
  for name in $HOSTNAMES; do
    found=$(addresses "$name" "$file")
    if [ -z "$found" ]; then
      cause "Hosts-Eintrag für $name fehlt in $file." \
        "$(hosts_remedy "$kind")" \
        "Zweck: Der Name zeigt auf diesen Rechner; die echte Adresse ist solange nicht erreichbar."
      continue
    fi
    # Only 127.0.0.1 counts: the demo listens there. ::1 may be present in addition, but not alone.
    wrong=$(echo "$found" | grep -vxE '127\.0\.0\.1|::1' | head -n 1)
    if [ -n "$wrong" ] || ! echo "$found" | grep -qx '127\.0\.0\.1'; then
      cause "Hosts-Eintrag für $name in $file zeigt auf ${wrong:-::1} statt auf 127.0.0.1." \
        "Die vorhandene Zeile mit $name in $file korrigieren oder entfernen, danach: $(hosts_remedy "$kind")"
    fi
  done
}

check_hosts() {
  case "$PLATFORM" in
    macos) check_hosts_file "$HOSTS_FILE" macos ;;
    wsl)
      # The browser runs on Windows, tools in WSL2 use the file of the distribution.
      check_hosts_file "$HOSTS_FILE" linux
      check_hosts_file "$WINDOWS_HOSTS" windows
      ;;
    *) check_hosts_file "$HOSTS_FILE" linux ;;
  esac
}

# ---------- Port ----------
PROBE=devcafe-demo-port-probe-$$
check_port() {
  local in_use=no message=""
  if (exec 3<>"/dev/tcp/127.0.0.1/$PORT") 2>/dev/null; then
    in_use=yes
  elif [ "$DOCKER_DA" = yes ] && image_exists; then
    # Additionally open it the way the demo does: also finds programs on Windows and missing permissions.
    if ! message=$(restricted_run -d --name "$PROBE" -p "127.0.0.1:$PORT:8443" "$IMAGE" -c 'sleep 5' 2>&1); then
      in_use=unclear
      case "$message" in
        *"already allocated"* | *"already in use"*) in_use=yes ;;
      esac
    fi
    docker rm -f "$PROBE" >/dev/null 2>&1
  fi
  case "$in_use" in
    yes)
      local search="sudo lsof -nP -iTCP:$PORT -sTCP:LISTEN"
      [ "$PLATFORM" = wsl ] && search="$search (in WSL2), Get-NetTCPConnection -LocalPort $PORT (PowerShell unter Windows)"
      cause "Port $PORT auf 127.0.0.1 ist belegt." "Das Programm, das den Port nutzt, beenden. Finden mit: $search"
      ;;
    unclear)
      cause "Docker kann Port $PORT auf 127.0.0.1 nicht öffnen: $(echo "$message" | tail -n 1)" \
        "Meldung oben beheben; unter Windows prüfen, ob der Port reserviert ist: netsh interface ipv4 show excludedportrange protocol=tcp"
      ;;
  esac
}

# Is our own gateway already running on this port? Then the port is not taken by someone else.
own_gateway() {
  [ "$DOCKER_DA" = yes ] && [ -n "$(docker ps -q --filter "label=com.docker.compose.project=$PROJECT" \
    --filter label=com.docker.compose.service=gateway --filter "publish=$PORT")" ]
}

# ---------- Settings and images ----------
check_settings() {
  local valid=yes
  case "$TOKEN_SECONDS" in
    "" | *[!0-9]* | 0* | ?????*) valid=no ;;
    *) [ "$TOKEN_SECONDS" -ge 15 ] && [ "$TOKEN_SECONDS" -le 3600 ] || valid=no ;;
  esac
  [ "$valid" = yes ] ||
    cause "DEMO_ACCESS_TOKEN_SECONDS ist keine ganze Zahl von 15 bis 3600." "Die Variable anpassen oder weglassen (Standard 60)."
  case "$START_TIMEOUT" in
    "" | *[!0-9]* | 0* | ?????*) cause "DEMO_START_TIMEOUT ist keine Zahl von Sekunden." "Die Variable weglassen (Standard 120)." ;;
  esac
}

# start downloads and builds nothing (REQ-050): everything has to be present from the preparation.
check_images() {
  local image
  [ "$DOCKER_DA" = yes ] && [ "$COMPOSE_DA" = yes ] || return 0
  for image in $SERVICE_IMAGES; do
    docker image inspect "$image" >/dev/null 2>&1 ||
      cause "Das Image $image fehlt." "demo/demo.sh setup (mit Internetverbindung; behält vorhandenes Material)"
  done
}

# ---------- Certificate and secrets ----------
permissions() { ls -ld "$1" | cut -c1-10; }

# Writes the cause to MATERIAL_CAUSE; empty means fine or not checkable without Docker.
MATERIAL_CAUSE=""
MATERIAL_CHECKED=no
inspect_material() {
  local file missing="" open_files="" output status
  MATERIAL_CAUSE=""
  MATERIAL_CHECKED=no
  if [ ! -d "$MATERIAL" ]; then
    MATERIAL_CAUSE="Zertifikat fehlt: Die Demo ist noch nicht eingerichtet."
    return
  fi
  for file in $MATERIAL_FILES; do
    [ -s "$MATERIAL/$file" ] || missing="$missing $file"
  done
  if [ -n "$missing" ]; then
    MATERIAL_CAUSE="Einrichtung unvollständig, es fehlt:$missing"
    return
  fi
  [ "$(permissions "$LOCAL_DIR")" = drwx------ ] || open_files=" $LOCAL_DIR"
  [ "$(permissions "$MATERIAL")" = drwx------ ] || open_files="$open_files $MATERIAL"
  for file in $MATERIAL_FILES; do
    [ "$(permissions "$MATERIAL/$file")" = -rw------- ] || open_files="$open_files $file"
  done
  if [ -n "$open_files" ]; then
    MATERIAL_CAUSE="Rechte zu offen, nur dein Benutzer darf lesen:$open_files"
    return
  fi
  [ "$DOCKER_DA" = yes ] && image_exists || return 0
  output=$(restricted_run --network none \
    --mount "type=bind,src=$MATERIAL,dst=/material,readonly" "$IMAGE" /opt/devcafe/verify.sh 2>&1)
  status=$?
  case "$status" in
    0) MATERIAL_CHECKED=yes ;;
    10) MATERIAL_CAUSE=$output ;;
    *) MATERIAL_CAUSE="Das Zertifikat ließ sich nicht prüfen: $(echo "$output" | tail -n 1)" ;;
  esac
}

report_material() {
  case "$MATERIAL_CAUSE" in
    "Zertifikat fehlt"*) cause "$MATERIAL_CAUSE" "demo/demo.sh setup" ;;
    "Rechte zu offen"*) cause "$MATERIAL_CAUSE" "chmod 700 '$LOCAL_DIR' '$MATERIAL' && chmod 600 '$MATERIAL'/*" ;;
    *)
      cause "$MATERIAL_CAUSE" "demo/demo.sh setup --new ersetzt alles." \
        "Die neue Zertifizierungsstelle muss danach erneut als vertrauenswürdig eingetragen werden."
      ;;
  esac
}

check_material() {
  inspect_material
  if [ -n "$MATERIAL_CAUSE" ]; then
    report_material
  elif [ "$DOCKER_DA" = yes ] && ! image_exists; then
    cause "Das Image zum Prüfen des Zertifikats fehlt ($IMAGE)." "demo/demo.sh setup (behält vorhandenes Material)"
  fi
}

# ---------- Trust ----------
trust_kind() { # Linux: how the system store is managed: fedora, arch or debian
  if [ -n "$TRUST_KIND" ]; then echo "$TRUST_KIND"
  elif [ -d /etc/pki/ca-trust/source/anchors ]; then echo fedora
  elif [ -d /etc/ca-certificates/trust-source/anchors ]; then echo arch
  else echo debian
  fi
}
needs_ca_copy() { [ "$PLATFORM" = linux ] && [ "$(trust_kind)" = arch ]; }
ca_copy() { # name of the certificate authority: location of its public certificate
  printf '%s/%s.crt' "$TEARDOWN_DIR" "$(printf '%s' "$1" | tr -c 'A-Za-z0-9.-' '_')"
}
# Arch removes trust only by means of the certificate file. It has to survive "setup --new" and "remove".
remember_ca() {
  needs_ca_copy || return 0
  [ -s "$MATERIAL/ca.crt" ] && [ -s "$MATERIAL/ca-name" ] || return 0
  local target
  target=$(ca_copy "$(cat "$MATERIAL/ca-name")")
  if ! { mkdir -p "$TEARDOWN_DIR" && chmod 700 "$TEARDOWN_DIR" && cp "$MATERIAL/ca.crt" "$target" && chmod 600 "$target"; }; then
    cause "Das Zertifikat für den Rückbau ließ sich nicht nach $TEARDOWN_DIR kopieren." "Schreibrechte und Platz in $LOCAL_DIR prüfen."
    exit 1
  fi
}

pem_lines() { # file: one line per certificate
  awk '/BEGIN CERTIFICATE/ { b = ""; f = 1; next } /END CERTIFICATE/ { if (f) print b; f = 0; next }
    f { gsub(/[ \t\r]/, ""); b = b $0 }' "$1"
}

show_trust() { # Shows the commands for adding it, with purpose and effect.
  local ca=$MATERIAL/ca.crt name
  name=$(cat "$MATERIAL/ca-name" 2>/dev/null)
  echo "Zweck: Browser und Werkzeuge nehmen das Zertifikat der Demo ohne Warnung an."
  echo "Wirkung: Dein Rechner vertraut der Stelle \"$name\", nur für app.example.com und login.example.com"
  echo "(samt Unterdomänen), höchstens 90 Tage. Ihr Schlüssel ist bereits gelöscht."
  case "$PLATFORM" in
    macos)
      echo "  macOS (Safari, Chrome, Edge, Firefox):"
      echo "    security add-trusted-cert -r trustRoot -p ssl -k \"\$HOME/Library/Keychains/login.keychain-db\" \"$ca\""
      ;;
    wsl)
      local windows
      windows=$(wslpath -w "$ca" 2>/dev/null) || windows='\\wsl.localhost\'"${WSL_DISTRO_NAME:-<Distribution>}$(printf '%s' "$ca" | tr '/' '\\')"
      echo "  Windows (Edge, Chrome, Firefox), in PowerShell ohne Administratorrechte, Rückfrage bestätigen:"
      printf '    certutil -user -addstore Root "%s"\n' "$windows"
      ;;
    *)
      echo "  Linux, Speicher des Systems (curl und andere Werkzeuge):"
      case "$(trust_kind)" in
        fedora) echo "    sudo cp \"$ca\" /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust" ;;
        arch) echo "    sudo trust anchor --store \"$ca\"" ;;
        *) echo "    sudo cp \"$ca\" /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates" ;;
      esac
      echo "  Chrome und Chromium nutzen einen eigenen Speicher (Paket libnss3-tools für certutil):"
      echo "    mkdir -p \"\$HOME/.pki/nssdb\" && certutil -d sql:\"\$HOME/.pki/nssdb\" -A -t C,, -n \"$name\" -i \"$ca\""
      echo "    Ohne certutil: chrome://certificate-manager öffnen und $ca als vertrauenswürdige Zertifizierungsstelle importieren."
      ;;
  esac
  case "$PLATFORM" in
    linux)
      echo "  Firefox nutzt einen eigenen Speicher: Einstellungen > Datenschutz & Sicherheit > Zertifikate anzeigen >"
      echo "    Zertifizierungsstellen > Importieren: $ca, \"Dieser CA vertrauen, um Websites zu identifizieren\"."
      ;;
    *)
      echo "  Firefox übernimmt den Speicher des Systems. Falls nicht: Einstellungen > Datenschutz & Sicherheit >"
      echo "    Zertifikate anzeigen > Zertifizierungsstellen > Importieren: $ca"
      ;;
  esac
}

show_trust_teardown() { # name of the certificate authority
  local name=$1
  echo "  Vertrauen entfernen (Stelle \"$name\"):"
  case "$PLATFORM" in
    macos)
      echo "    security delete-certificate -c \"$name\" -t \"\$HOME/Library/Keychains/login.keychain-db\""
      ;;
    wsl)
      echo "    PowerShell unter Windows: certutil -user -delstore Root \"$name\""
      ;;
    *)
      case "$(trust_kind)" in
        fedora) echo "    sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust" ;;
        arch)
          if [ -s "$(ca_copy "$name")" ]; then
            echo "    sudo trust anchor --remove \"$(ca_copy "$name")\""
          else
            echo "    Die Zertifikatsdatei liegt nicht mehr vor. Mit \"trust list\" die Adresse (pkcs11:...) der Stelle suchen,"
            echo "    dann: sudo trust anchor --remove \"<Adresse>\""
          fi
          ;;
        *) echo "    sudo rm /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates --fresh" ;;
      esac
      echo "    Chrome: certutil -d sql:\"\$HOME/.pki/nssdb\" -D -n \"$name\"   (oder chrome://certificate-manager)"
      echo "    Firefox: Einstellungen > Zertifikate anzeigen > Zertifizierungsstellen > \"$name\" löschen"
      ;;
  esac
}

show_hosts_teardown() {
  echo "  Hosts-Eintrag entfernen:"
  case "$PLATFORM" in
    macos | linux)
      echo "    sudo sed -i.devcafe-backup '/$MARKER\$/d' /etc/hosts"
      echo "    sudo rm /etc/hosts.devcafe-backup   (die dabei angelegte Sicherung)"
      ;;
    wsl)
      echo "    sudo sed -i.devcafe-backup '/$MARKER\$/d' /etc/hosts"
      echo "    sudo rm /etc/hosts.devcafe-backup   (die dabei angelegte Sicherung)"
      echo "    PowerShell als Administrator: \$h=\"\$env:SystemRoot\\System32\\drivers\\etc\\hosts\"; (Get-Content \$h) | Where-Object { \$_ -notmatch '$MARKER\$' } | Set-Content \$h"
      ;;
  esac
}

check_trust() {
  # If the certificate is missing or unusable, the cause has already been named.
  [ -z "$MATERIAL_CAUSE" ] && [ -r "$MATERIAL/ca.crt" ] || return 0
  local name file="" candidate result=unknown
  name=$(cat "$MATERIAL/ca-name" 2>/dev/null)
  case "$PLATFORM" in
    macos)
      if command -v security >/dev/null 2>&1; then
        result=no
        security verify-cert -c "$MATERIAL/server.crt" -p ssl -s app.example.com >/dev/null 2>&1 && result=yes
      fi
      ;;
    wsl)
      if command -v certutil.exe >/dev/null 2>&1; then
        result=no
        { certutil.exe -user -store Root "$name" || certutil.exe -store Root "$name"; } >/dev/null 2>&1 && result=yes
      fi
      ;;
    *)
      for candidate in "$TRUST_FILE" /etc/ssl/certs/ca-certificates.crt /etc/pki/tls/certs/ca-bundle.crt; do
        if [ -n "$candidate" ] && [ -r "$candidate" ]; then
          file=$candidate
          break
        fi
      done
      if [ -n "$file" ]; then
        result=no
        pem_lines "$file" | grep -qxF "$(pem_lines "$MATERIAL/ca.crt")" && result=yes
      fi
      ;;
  esac
  case "$result" in
    no)
      cause "Das Zertifikat ist im Speicher des Systems nicht als vertrauenswürdig eingetragen." \
        "Die folgenden Befehle selbst ausführen:"
      show_trust >&2
      ;;
    unknown)
      echo "Hinweis: Ob der Rechner dem Zertifikat vertraut, lässt sich hier nicht prüfen." >&2
      show_trust >&2
      ;;
  esac
}

# ---------- setup ----------
NEW_DIR=""
OLD_DIR=""
CREATED=no
cleanup_setup() {
  # Aborted between the two renames: bring back the old material.
  if [ -n "$OLD_DIR" ] && [ -d "$OLD_DIR" ] && [ ! -e "$MATERIAL" ]; then mv "$OLD_DIR" "$MATERIAL"; fi
  [ -n "$NEW_DIR" ] && rm -rf "$NEW_DIR"
  [ -n "$OLD_DIR" ] && rm -rf "$OLD_DIR"
  [ "$CREATED" = yes ] && rmdir "$LOCAL_DIR" 2>/dev/null
  return 0
}

build_image() {
  local output
  if ! output=$(docker build --pull=false -q -t "$IMAGE" "$CERT_DIR" 2>&1); then
    printf '%s\n' "$output" | tail -n 15 >&2
    cause "Das Image zum Erzeugen des Zertifikats ließ sich nicht bauen." \
      "Meldung oben prüfen. Beim ersten Mal braucht setup eine Internetverbindung."
    exit 1
  fi
}

build_services() {
  local output
  # The gateway builds the Angular client: on its own after the others, so that a machine with 8 GB is enough.
  if ! output=$({ dc build keycloak bff order-api && dc build gateway; } 2>&1); then
    printf '%s\n' "$output" | tail -n 20 >&2
    cause "Die Images der Dienste ließen sich nicht bauen." \
      "Meldung oben prüfen. Beim ersten Mal braucht setup eine Internetverbindung."
    exit 1
  fi
}

require_no_containers() {
  local ids
  if ! ids=$(docker ps -aq --filter "label=com.docker.compose.project=$PROJECT"); then
    cause "Docker konnte die Container der Demo nicht auflisten." "Meldung oben beheben und erneut versuchen."
    exit 1
  fi
  [ -z "$ids" ] && return 0
  cause "Es gibt noch Container der Demo. Sie würden weiter das bisherige Zertifikat ausliefern." \
    "demo/demo.sh stop, danach setup erneut ausführen."
  exit 1
}

command_setup() {
  local new=no old_name="" rest
  case "$#:${1:-}" in
    0:) ;;
    1:--new) new=yes ;;
    *) usage >&2; exit 2 ;;
  esac
  check_docker
  check_compose
  [ "$CAUSE_COUNT" -eq 0 ] || exit 1
  detect_user
  # New material under existing containers: they would keep serving the old certificate.
  if [ "$new" = yes ] || [ ! -d "$MATERIAL" ]; then
    require_no_containers
  fi
  [ "$(id -u)" -eq 0 ] && echo "Hinweis: Als root ausgeführt. Die Dateien gehören dann root; besser als normaler Benutzer." >&2
  echo "Baue das Image für die Zertifikate ..."
  build_image
  # Now, with network: start downloads and builds nothing afterwards.
  echo "Baue die Images der Dienste (beim ersten Mal einige Minuten) ..."
  build_services

  # Leftovers of a hard aborted run whose process is no longer alive.
  for rest in "$LOCAL_DIR"/.new.* "$LOCAL_DIR"/.old.*; do
    [ -d "$rest" ] && ! kill -0 "${rest##*.}" 2>/dev/null && rm -rf "$rest"
  done

  if [ -d "$MATERIAL" ] && [ "$new" = no ]; then
    inspect_material
    if [ -z "$MATERIAL_CAUSE" ]; then
      echo "Zertifikat und Geheimnisse sind vorhanden und gültig; alles bleibt erhalten ($MATERIAL)."
      remember_ca
      show_instructions
      return 0
    fi
    report_material
    exit 1
  fi
  [ -r "$MATERIAL/ca-name" ] && old_name=$(cat "$MATERIAL/ca-name")

  trap cleanup_setup EXIT
  trap 'exit 130' INT TERM HUP
  [ -d "$LOCAL_DIR" ] || CREATED=yes
  mkdir -p "$LOCAL_DIR" && chmod 700 "$LOCAL_DIR" || exit 1
  NEW_DIR=$LOCAL_DIR/.new.$$
  rm -rf "$NEW_DIR"
  mkdir "$NEW_DIR" || exit 1
  # Some file systems (such as Windows drives in WSL2) ignore permissions: then generate nothing at all.
  if [ "$(permissions "$LOCAL_DIR")" != drwx------ ]; then
    cause "In $LOCAL_DIR lassen sich die Dateirechte nicht einschränken." \
      "Das Projekt in ein Linux-Dateisystem legen (unter WSL2 nicht unter /mnt/c)."
    exit 1
  fi

  echo "Erzeuge Zertifikat und Geheimnisse (ohne Netzwerk) ..."
  if ! restricted_run --network none \
    --tmpfs "/work:rw,noexec,nosuid,nodev,size=16m,mode=0700,uid=${RUN_USER%:*},gid=${RUN_USER#*:}" -w /work \
    --mount "type=bind,src=$NEW_DIR,dst=/output" "$IMAGE" /opt/devcafe/generate.sh; then
    cause "Zertifikat und Geheimnisse ließen sich nicht erzeugen." "Meldung oben prüfen und demo/demo.sh setup erneut ausführen."
    exit 1
  fi
  for rest in $MATERIAL_FILES; do
    if [ ! -s "$NEW_DIR/$rest" ]; then
      cause "Die Erzeugung ist unvollständig, es fehlt $rest." "demo/demo.sh setup erneut ausführen."
      exit 1
    fi
  done

  # Keep the old certificate before replacing it, in case the teardown needs it.
  remember_ca
  # Only now to the destination: a directory is renamed in one step.
  if [ -e "$MATERIAL" ]; then
    OLD_DIR=$LOCAL_DIR/.old.$$
    mv "$MATERIAL" "$OLD_DIR" || exit 1
  fi
  [ ! -e "$MATERIAL" ] && mv "$NEW_DIR" "$MATERIAL" || exit 1
  CREATED=no
  echo "Fertig: $MATERIAL (nur für deinen Benutzer lesbar). Geheimnisse werden nicht angezeigt."
  if [ -n "$old_name" ]; then
    echo
    echo "Ersetzt. Die neue Zertifizierungsstelle muss erneut als vertrauenswürdig eingetragen werden."
    echo "Die alte zuvor entfernen, falls sie eingetragen ist:"
    show_trust_teardown "$old_name"
  fi
  remember_ca
  show_instructions
}

show_instructions() {
  echo
  echo "Diese Schritte führst du selbst aus; demo.sh ändert weder Hosts-Datei noch Zertifikatsspeicher."
  echo
  echo "1. Hosts-Eintrag (Zweck: die zwei Namen zeigen auf diesen Rechner; die echten Adressen sind solange nicht erreichbar)"
  case "$PLATFORM" in
    wsl)
      echo "  In WSL2: $(hosts_remedy linux)"
      echo "  Unter Windows: $(hosts_remedy windows)"
      ;;
    *) echo "  $(hosts_remedy "$PLATFORM")" ;;
  esac
  echo
  echo "2. Zertifikat als vertrauenswürdig eintragen"
  show_trust
  echo
  echo "Rückbau, wenn du die Demo nicht mehr brauchst:"
  show_hosts_teardown
  show_trust_teardown "$(cat "$MATERIAL/ca-name")"
  echo "  Danach: demo/demo.sh remove"
}

# ---------- start, stop, remove ----------
# Log excerpts without secrets, codes and tokens.
redact() {
  local line secret_one="" secret_two=""
  [ -r "$MATERIAL/client-secret" ] && secret_one=$(<"$MATERIAL/client-secret")
  [ -r "$MATERIAL/admin-password" ] && secret_two=$(<"$MATERIAL/admin-password")
  while IFS= read -r line; do
    [ -n "$secret_one" ] && line=${line//"$secret_one"/***}
    [ -n "$secret_two" ] && line=${line//"$secret_two"/***}
    printf '%s\n' "$line"
  done | sed -E 's/((password|passwort|secret|token|code|session_code|id_token_hint)=)[^&" ]+/\1***/g; s/eyJ[A-Za-z0-9._-]+/***/g'
}

service_states() {
  local service
  for service in $SERVICES; do printf '%s %s  ' "$service" "$(service_state "$service")"; done
}
all_healthy() {
  local service
  for service in $SERVICES; do [ "$(service_state "$service")" = healthy ] || return 1; done
}
existing_containers() {
  local service
  for service in $SERVICES; do container_of "$service"; done
}

# "compose down" with reported failure.
remove_containers() {
  local output
  output=$(dc down --remove-orphans 2>&1) && return 0
  printf '%s\n' "$output" | tail -n 8 | redact | sed 's/^/    /' >&2
  cause "Die Container der Demo ließen sich nicht entfernen." \
    "Meldung oben beheben, dann demo/demo.sh stop ausführen."
  return 1
}

START_PID=""
START_LOG=""
# Ends "compose up" and waits for it: otherwise it would still create containers during "compose down". TERM, because
# background processes of a script ignore INT.
stop_start() {
  [ -n "$START_PID" ] || return 0
  local i=0
  kill -TERM "$START_PID" 2>/dev/null
  while kill -0 "$START_PID" 2>/dev/null && [ "$i" -lt 100 ]; do
    sleep 0.1
    i=$((i + 1))
  done
  kill -0 "$START_PID" 2>/dev/null && kill -KILL "$START_PID" 2>/dev/null
  wait "$START_PID" 2>/dev/null
  START_PID=""
}
abort_start() {
  # A second signal shall not interrupt the cleanup.
  trap '' INT TERM HUP
  echo "Abgebrochen; entferne die gestarteten Container ..." >&2
  stop_start
  remove_containers
  rm -f "$START_LOG"
  exit 130
}

report_start_failure() { # timed_out=yes|no
  local service state named=no
  if [ "$1" = yes ]; then
    echo "URSACHE: Nach $START_TIMEOUT s nicht bereit." >&2
  else
    echo "URSACHE: Die Dienste ließen sich nicht starten." >&2
  fi
  # Name the service it is stuck on first.
  for service in $SERVICES; do
    state=$(service_state "$service")
    [ "$state" = healthy ] && continue
    echo "Dienst $service ist nicht bereit (Zustand: $state)." >&2
    echo "Logauszug (Dienst $service):" >&2
    dc logs --no-color --no-log-prefix --tail 20 "$service" 2>&1 | redact | sed 's/^/    /' >&2
    named=yes
    break
  done
  if [ "$named" = no ] || [ "$1" = no ]; then
    echo "Meldung von Docker Compose:" >&2
    tail -n 8 "$START_LOG" | redact | sed 's/^/    /' >&2
  fi
  echo "  ABHILFE: Meldung oben beheben und demo/demo.sh start erneut ausführen." >&2
}

start_services() {
  local started=$SECONDS reported=0 elapsed timed_out=no status=0
  START_LOG=$(mktemp "${TMPDIR:-/tmp}/devcafe-start.XXXXXX") || exit 1
  trap abort_start INT TERM HUP
  echo "Starte die Dienste (höchstens $START_TIMEOUT s) ..."
  dc_exec up -d --pull never --no-build --remove-orphans --wait --wait-timeout "$START_TIMEOUT" >"$START_LOG" 2>&1 &
  START_PID=$!
  while kill -0 "$START_PID" 2>/dev/null; do
    sleep 1
    elapsed=$((SECONDS - started))
    # --wait-timeout does not apply to waiting for dependent services, therefore an own limit in addition.
    if [ "$elapsed" -ge "$START_TIMEOUT" ]; then
      timed_out=yes
      stop_start
      break
    fi
    if [ $((elapsed - reported)) -ge 5 ]; then
      reported=$elapsed
      echo "  ... $elapsed s: $(service_states)"
    fi
  done
  if [ -n "$START_PID" ]; then
    wait "$START_PID" || status=$?
    START_PID=""
  fi
  if [ "$timed_out" = yes ] || [ "$status" -ne 0 ]; then
    report_start_failure "$timed_out"
    remove_containers
    rm -f "$START_LOG"
    exit 1
  fi
  trap - INT TERM HUP
  rm -f "$START_LOG"
  echo "Bereit nach $((SECONDS - started)) s."
  show_ready
}

# Services whose containers do not use the most recently built image.
outdated_services() {
  local service
  for service in $SERVICES; do
    [ "$(docker inspect -f '{{.Image}}' "$(container_of "$service")" 2>/dev/null)" = \
      "$(docker image inspect -f '{{.Id}}' "devcafe-demo/$service:local" 2>/dev/null)" ] || printf ' %s' "$service"
  done
}

show_ready() {
  echo "  Identity Server: https://login.example.com/realms/devcafe (Benutzer siehe demo/keycloak/README.md)"
  echo "  Anwendung: https://app.example.com"
  echo "  Beenden mit: demo/demo.sh stop"
}

command_start() {
  local host_check=yes running="" outdated=""
  case "$#:${1:-}" in
    0:) ;;
    1:--skip-host-check) host_check=no ;;
    *) usage >&2; exit 2 ;;
  esac
  check_docker
  check_compose
  [ "$DOCKER_DA" = yes ] && detect_user
  check_settings
  if [ "$host_check" = yes ]; then
    check_hosts
  else
    echo "WARNUNG: --skip-host-check: Hosts-Eintrag und Vertrauen in das Zertifikat werden NICHT geprüft." >&2
    echo "WARNUNG: Ein Browser auf diesem Rechner erreicht die Demo so womöglich nicht. Nur für automatische Tests." >&2
  fi
  own_gateway || check_port
  check_material
  check_images
  [ "$host_check" = yes ] && check_trust
  if [ "$CAUSE_COUNT" -gt 0 ]; then
    echo "Start abgebrochen: $CAUSE_COUNT Voraussetzung(en) fehlen." >&2
    exit 1
  fi
  if [ "$MATERIAL_CHECKED" != yes ]; then
    echo "Start abgebrochen: Das Zertifikat wurde nicht geprüft." >&2
    exit 1
  fi
  echo "Alle Voraussetzungen sind erfüllt."
  [ "$host_check" = yes ] && [ "$PLATFORM" = linux ] &&
    echo "Hinweis: Chrome und Firefox nutzen eigene Speicher, die nicht geprüft werden (siehe demo/demo.sh setup)."
  # Test mode replaces check sources: it must never start services.
  if [ "$TEST_MODE" = yes ]; then
    echo "Testmodus: Es werden keine Dienste gestartet." >&2
    exit 3
  fi

  if all_healthy; then
    running=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$(container_of keycloak)" |
      sed -n 's/^DEMO_ACCESS_TOKEN_SECONDS=//p')
    if [ "$running" != "$TOKEN_SECONDS" ]; then
      cause "Die Demo läuft bereits mit einer Laufzeit von $running s statt $TOKEN_SECONDS s." \
        "demo/demo.sh stop, danach erneut starten."
      exit 1
    fi
    outdated=$(outdated_services)
    if [ -n "$outdated" ]; then
      cause "Die Demo läuft bereits, aber mit älteren Images:$outdated. Seit dem Start wurde neu gebaut." \
        "demo/demo.sh stop, danach erneut starten."
      exit 1
    fi
    echo "Die Demo läuft bereits und ist bereit. Neu starten (Ausgangszustand): demo/demo.sh stop, dann start."
    show_ready
    return 0
  fi
  # Remove leftovers of an earlier run so that the initial state is certain.
  if [ -n "$(existing_containers)" ]; then
    remove_containers || exit 1
  fi
  start_services
}

command_stop() {
  if [ "$TEST_MODE" = yes ]; then
    echo "Testmodus: Es werden keine Dienste angehalten."
    return 0
  fi
  check_docker
  check_compose
  [ "$CAUSE_COUNT" -eq 0 ] || exit 1
  if ! dc down --remove-orphans; then
    cause "Die Dienste ließen sich nicht anhalten." "Meldung oben beheben und erneut versuchen."
    exit 1
  fi
  echo "Angehalten. Der nächste Start beginnt wieder im Ausgangszustand."
}

# Remove containers, networks and the self-built images of the demo.
remove_docker() {
  local image
  if [ "$TEST_MODE" = yes ]; then
    echo "  Testmodus: Container und Images bleiben unberührt."
    return 0
  fi
  if ! docker version >/dev/null 2>&1 || ! docker compose version >/dev/null 2>&1; then
    echo "  Docker ist nicht erreichbar. Später selbst entfernen: docker compose -p $PROJECT down; docker image rm $IMAGE $SERVICE_IMAGES"
    return 0
  fi
  dc down --remove-orphans || { echo "Container ließen sich nicht entfernen." >&2; exit 1; }
  for image in $SERVICE_IMAGES $IMAGE; do
    docker image inspect "$image" >/dev/null 2>&1 || continue
    docker image rm "$image" >/dev/null || { echo "Image $image ließ sich nicht entfernen." >&2; exit 1; }
    echo "  Image entfernt: $image"
  done
}

command_remove() {
  local name="" entry
  if [ ! -d "$LOCAL_DIR" ]; then
    echo "Nichts zu löschen: $LOCAL_DIR gibt es nicht."
  fi
  [ -r "$MATERIAL/ca-name" ] && name=$(cat "$MATERIAL/ca-name")
  echo "Container, Netze und Images der Demo:"
  remove_docker
  remember_ca
  echo "Rückbau von Hand; demo.sh ändert weder Hosts-Datei noch Zertifikatsspeicher:"
  show_hosts_teardown
  local copy kept=no
  if needs_ca_copy; then
    # Every authority ever added whose certificate is still kept.
    for copy in "$TEARDOWN_DIR"/*.crt; do
      [ -s "$copy" ] || continue
      kept=yes
      copy=${copy##*/}
      show_trust_teardown "$(printf '%s' "${copy%.crt}" | tr '_' ' ')"
    done
  fi
  [ "$kept" = yes ] || show_trust_teardown "${name:-DevCafe Demo CA ...}"
  [ -d "$LOCAL_DIR" ] || return 0
  echo
  echo "Ich lösche aus $LOCAL_DIR:"
  # Delete only our own: the variable DEMO_LOCAL_DIR may point to a foreign directory.
  for entry in "$MATERIAL" "$LOCAL_DIR"/.new.* "$LOCAL_DIR"/.old.*; do
    [ -e "$entry" ] || continue
    find "$entry" -print | sed 's/^/  /'
    rm -rf "$entry"
  done
  if rmdir "$LOCAL_DIR" 2>/dev/null; then
    echo "  $LOCAL_DIR"
    return 0
  fi
  if [ "$kept" = yes ]; then
    echo
    echo "Es bleibt: $TEARDOWN_DIR (nur öffentliche Zertifikate, keine Schlüssel). Die Befehle oben brauchen sie."
    echo "Nach dem Entfernen des Vertrauens selbst löschen: rm -r '$TEARDOWN_DIR' && rmdir '$LOCAL_DIR'"
    [ "$(ls -A "$LOCAL_DIR")" = teardown ] && return 0
  fi
  echo "Nicht gelöscht, weil nicht von demo.sh angelegt: $(ls -A "$LOCAL_DIR" | grep -vx teardown | tr '\n' ' ')" >&2
  exit 1
}

cmd=${1:-}
[ $# -gt 0 ] && shift
case "$cmd" in
  setup) command_setup "$@" ;;
  start) command_start "$@" ;;
  stop) [ $# -eq 0 ] || { usage >&2; exit 2; }; command_stop ;;
  remove) [ $# -eq 0 ] || { usage >&2; exit 2; }; command_remove ;;
  -h | --help | help) usage ;;
  *) usage >&2; exit 2 ;;
esac
