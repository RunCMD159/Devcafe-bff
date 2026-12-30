#!/bin/bash
# Platform test for macOS. Usage:  bash test-mac.sh          run the test
#                                  bash test-mac.sh cleanup  remove the changes to the Mac
# Runs with the old Bash 3.2 of macOS. Changes to the system only after asking.
set -u
cd "$(dirname "$0")" || exit 2

IMAGE=devcafe-platform-test
CN="DevCafe BFF Platform Test (local)"
HOSTS="${HOSTS_FILE:-/etc/hosts}"
MARKER="# bff-platform-test"
ENTRY="127.0.0.1 app.example.com login.example.com $MARKER"
KEYCHAIN="$HOME/Library/Keychains/login.keychain-db"
WAIT_SECONDS="${WAIT_SECONDS:-180}"
TMP=$(mktemp -d)
RUN_ID=$(date +%Y-%m-%d_%H%M%S)
CSV="results/$RUN_ID-macos.csv"
FAILURES=0
BROWSERS_OK=0

on_exit() { docker rm -f "$IMAGE" >/dev/null 2>&1; rm -rf "$TMP"; }
trap on_exit EXIT
trap 'exit 130' INT TERM

ask() { # text; returns 0 for yes
  local answer=""
  printf '%s [j/N] ' "$1"
  read -r answer || return 1
  case "$answer" in j|J|ja|Ja) return 0;; *) return 1;; esac
}

csv_field() { printf '"%s"' "$(printf '%s' "$1" | tr '\n\r' '  ' | sed 's/"/""/g')"; }

record() { # check, result, detail: save immediately so that an abort leaves traces too
  printf '  %-14s %s%s\n' "$2" "$1" "${3:+ ($3)}"
  printf '%s;%s;%s;%s\r\n' "$(csv_field "$(date '+%Y-%m-%d %H:%M:%S')")" "$(csv_field "$1")" "$(csv_field "$2")" "$(csv_field "${3:-}")" >> "$CSV"
  [ "$2" = FEHLSCHLAG ] && FAILURES=$((FAILURES + 1))
  return 0
}

finish() {
  echo
  if [ "$FAILURES" -gt 0 ]; then record "GESAMT" FEHLSCHLAG "$FAILURES Prüfung(en) fehlgeschlagen"; code=1
  elif [ "$BROWSERS_OK" -eq 0 ]; then record "GESAMT" UNVOLLSTÄNDIG "kein Browser vollständig geprüft"; code=2
  else record "GESAMT" ERFOLG "$BROWSERS_OK Browser erfolgreich"; code=0; fi
  echo; echo "Protokoll: $PWD/$CSV"
  exit "$code"
}

remove_certificate() {
  # -t also removes the trust setting. Several leftovers from earlier runs are possible.
  local n=0
  while [ $n -lt 10 ] && security find-certificate -c "$CN" "$KEYCHAIN" >/dev/null 2>&1; do
    security delete-certificate -c "$CN" -t "$KEYCHAIN" >/dev/null 2>&1 || return 1
    n=$((n + 1))
  done
  ! security find-certificate -c "$CN" "$KEYCHAIN" >/dev/null 2>&1
}

remove_hosts_entry() {
  grep -q "$MARKER" "$HOSTS" || return 0
  grep -v "$MARKER" "$HOSTS" > "$TMP/hosts"
  # Never write back an empty file. cp keeps the owner and permissions of the existing file.
  [ -s "$TMP/hosts" ] || return 1
  sudo cp "$HOSTS" "$HOSTS.bff-backup" && sudo cp "$TMP/hosts" "$HOSTS" && ! grep -q "$MARKER" "$HOSTS"
}

cleanup() {
  local ok=0
  docker rm -f "$IMAGE" >/dev/null 2>&1
  remove_certificate || { echo "  Zertifikat bitte in der Schlüsselbundverwaltung löschen: $CN"; ok=1; }
  remove_hosts_entry || { echo "  Bitte die Zeile mit '$MARKER' aus $HOSTS entfernen."; ok=1; }
  if docker image inspect "$IMAGE" >/dev/null 2>&1; then docker image rm "$IMAGE" >/dev/null 2>&1 || ok=1; fi
  return $ok
}

if [ "$(uname -s)" != Darwin ]; then echo "Dieses Skript ist für macOS. Für Windows: test-windows.ps1"; exit 2; fi
if [ "${1:-}" = cleanup ]; then
  echo "Entferne Zertifikat, Hosts-Eintrag, Container und Image des Tests ..."
  if cleanup; then echo "Fertig."; exit 0; else echo "Nicht alles entfernt, siehe oben."; exit 1; fi
fi

mkdir -p results
printf '\357\273\277Zeit;Prüfung;Ergebnis;Detail\r\n' > "$CSV"
echo "Plattformtest für die BFF-Demo. Alles wird in $CSV protokolliert."; echo

record "System" INFO "macOS $(sw_vers -productVersion), $(uname -m)"

# 1. Docker
if ! docker info >/dev/null 2>&1; then
  record "Docker läuft" FEHLSCHLAG "Docker Desktop installieren oder starten"; finish
fi
record "Docker läuft" ERFOLG "$(docker version --format '{{.Server.Version}} {{.Server.Arch}}' 2>/dev/null)"

# 2. Build and start the test server
echo "  Baue den Testserver (beim ersten Mal mit Download) ..."
if ! docker build -q -t "$IMAGE" server > "$TMP/build.log" 2>&1; then
  record "Testserver bauen" FEHLSCHLAG "$(tail -n 3 "$TMP/build.log")"; finish
fi
record "Testserver bauen" ERFOLG
docker rm -f "$IMAGE" >/dev/null 2>&1
if ! docker run -d --name "$IMAGE" -p 127.0.0.1:443:443 "$IMAGE" > "$TMP/start.log" 2>&1; then
  record "Port 443 nutzbar" FEHLSCHLAG "$(grep -iE 'error|already|denied' "$TMP/start.log" | tail -n 1)"; finish
fi
ready=1
for _ in $(seq 1 30); do
  if curl -sk --max-time 2 -o /dev/null --resolve app.example.com:443:127.0.0.1 https://app.example.com/ready; then ready=0; break; fi
  sleep 1
done
if [ $ready -ne 0 ]; then record "Port 443 nutzbar" FEHLSCHLAG "Testserver antwortet nicht"; finish; fi
record "Port 443 nutzbar" ERFOLG
for f in ca server forbidden; do docker exec "$IMAGE" cat "/zert/$f.crt" > "$TMP/$f.crt"; done

# 3. Hostnames
resolves() { dscacheutil -q host -a name "$1" | grep -q '^ip_address: 127\.0\.0\.1$'; }
if ! { resolves app.example.com && resolves login.example.com; }; then
  echo; echo "Der Test braucht diese Zeile in $HOSTS:"; echo "  $ENTRY"
  if ask "Jetzt eintragen? macOS fragt nach deinem Passwort."; then
    # If the file does not end with a newline, add one first.
    { [ -z "$(tail -c 1 "$HOSTS")" ] || echo; echo "$ENTRY"; } | sudo tee -a "$HOSTS" >/dev/null
    sudo dscacheutil -flushcache; sudo killall -HUP mDNSResponder 2>/dev/null
    sleep 1
  fi
fi
if resolves app.example.com && resolves login.example.com; then record "Hostnamen zeigen auf diesen Mac" ERFOLG
else record "Hostnamen zeigen auf diesen Mac" FEHLSCHLAG "Eintrag in $HOSTS fehlt oder wirkt nicht"; finish; fi

# 4. Certificate
echo; echo "Der Test braucht ein lokales Zertifikat. Es gilt 7 Tage und nur für app.example.com und login.example.com."
if ask "Als vertrauenswürdig eintragen? macOS fragt nach deinem Passwort."; then
  remove_certificate
  security add-trusted-cert -r trustRoot -p ssl -k "$KEYCHAIN" "$TMP/ca.crt" 2> "$TMP/trust.log"
fi
if security verify-cert -c "$TMP/server.crt" -p ssl -s app.example.com >/dev/null 2>&1 &&
   security verify-cert -c "$TMP/server.crt" -p ssl -s login.example.com >/dev/null 2>&1; then
  record "Zertifikat wird vertraut" ERFOLG
  if security verify-cert -c "$TMP/forbidden.crt" -p ssl -s forbidden.example.org >/dev/null 2>&1; then
    record "Fremder Name wird abgelehnt" FEHLSCHLAG "macOS beachtet die Einschränkung nicht"
  else record "Fremder Name wird abgelehnt" ERFOLG; fi
else
  record "Zertifikat wird vertraut" FEHLSCHLAG "$(cat "$TMP/trust.log" 2>/dev/null)"
  record "Fremder Name wird abgelehnt" ÜBERSPRUNGEN "ohne vertrautes Zertifikat nicht aussagekräftig"
fi

# 5. Browsers: the test page reports the result itself, the script reads it from the log.
reports() { docker logs "$IMAGE" 2>/dev/null | grep '^REPORT|'; }

test_browser() { # app name, level on failure
  local app="$1" level="$2" before line="" start warning=nein
  if [ ! -d "/Applications/$app.app" ] && [ ! -d "$HOME/Applications/$app.app" ] && [ ! -d "/System/Volumes/Preboot/Cryptexes/App/System/Applications/$app.app" ]; then
    record "Browser $app" ÜBERSPRUNGEN "nicht installiert"; return
  fi
  echo
  if ! ask "$app jetzt testen? (offene Fenster bleiben erhalten)"; then record "Browser $app" ÜBERSPRUNGEN "auf Wunsch"; return; fi
  before=$(reports | wc -l)
  open -a "$app" https://app.example.com/
  echo "  Bitte im Browser auf 'Test starten' und dann auf 'Anmelden' klicken (höchstens $WAIT_SECONDS Sekunden) ..."
  start=$(date +%s)
  while [ $(($(date +%s) - start)) -lt "$WAIT_SECONDS" ]; do
    if [ "$(reports | wc -l)" -gt "$before" ]; then line=$(reports | tail -n 1); break; fi
    sleep 1
  done
  if [ -z "$line" ]; then record "Browser $app" "$level" "keine Rückmeldung innerhalb von $WAIT_SECONDS Sekunden"; return; fi
  ask "Kam in $app eine Zertifikatswarnung?" && warning=ja
  local login session js secure agent
  IFS='|' read -r _ login session js secure agent <<< "$line"
  local detail="Warnung=$warning, Login-Cookie=$login, Session-Cookie=$session, für JavaScript unsichtbar=$js, HTTPS sicher=$secure, $agent"
  if [ "$warning$login$session$js$secure" = neinjajajaja ]; then
    record "Browser $app" ERFOLG "$detail"
    [ "$level" = FEHLSCHLAG ] && BROWSERS_OK=$((BROWSERS_OK + 1))
  else record "Browser $app" "$level" "$detail"; fi
}
test_browser "Google Chrome" FEHLSCHLAG
test_browser "Microsoft Edge" FEHLSCHLAG
test_browser "Firefox" FEHLSCHLAG
test_browser "Safari" HINWEIS # not guaranteed by the specification, does not count as a failure

# 6. Teardown
echo
if ask "Zertifikat, Hosts-Eintrag und Image jetzt wieder entfernen?"; then
  if cleanup; then record "Rückbau" ERFOLG; else record "Rückbau" FEHLSCHLAG "siehe Hinweise oben"; fi
else
  record "Rückbau" ÜBERSPRUNGEN "später: bash test-mac.sh cleanup"
fi
finish
