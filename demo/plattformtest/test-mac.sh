#!/bin/bash
# Plattformtest für macOS. Aufruf:  bash test-mac.sh             Test ausführen
#                                   bash test-mac.sh aufraeumen  Änderungen am Mac entfernen
# Läuft mit der alten Bash 3.2 von macOS. Änderungen am System erst nach Rückfrage.
set -u
cd "$(dirname "$0")" || exit 2

BILD=devcafe-plattformtest
CN="DevCafe BFF Plattformtest (lokal)"
HOSTS="${HOSTS_DATEI:-/etc/hosts}"
MARKE="# bff-plattformtest"
EINTRAG="127.0.0.1 app.example.com login.example.com $MARKE"
SCHLUESSELBUND="$HOME/Library/Keychains/login.keychain-db"
WARTEZEIT="${WARTEZEIT:-180}"
TMP=$(mktemp -d)
LAUF=$(date +%Y-%m-%d_%H%M%S)
CSV="ergebnisse/$LAUF-macos.csv"
FEHLER=0
BROWSER_OK=0

beenden() { docker rm -f "$BILD" >/dev/null 2>&1; rm -rf "$TMP"; }
trap beenden EXIT
trap 'exit 130' INT TERM

frage() { # Text; Rückgabe 0 bei Ja
  local antwort=""
  printf '%s [j/N] ' "$1"
  read -r antwort || return 1
  case "$antwort" in j|J|ja|Ja) return 0;; *) return 1;; esac
}

feld() { printf '"%s"' "$(printf '%s' "$1" | tr '\n\r' '  ' | sed 's/"/""/g')"; }

melde() { # Prüfung, Ergebnis, Detail: sofort speichern, damit auch ein Abbruch Spuren hinterlässt
  printf '  %-14s %s%s\n' "$2" "$1" "${3:+ ($3)}"
  printf '%s;%s;%s;%s\r\n' "$(feld "$(date '+%Y-%m-%d %H:%M:%S')")" "$(feld "$1")" "$(feld "$2")" "$(feld "${3:-}")" >> "$CSV"
  [ "$2" = FEHLSCHLAG ] && FEHLER=$((FEHLER + 1))
  return 0
}

abschluss() {
  echo
  if [ "$FEHLER" -gt 0 ]; then melde "GESAMT" FEHLSCHLAG "$FEHLER Prüfung(en) fehlgeschlagen"; code=1
  elif [ "$BROWSER_OK" -eq 0 ]; then melde "GESAMT" UNVOLLSTÄNDIG "kein Browser vollständig geprüft"; code=2
  else melde "GESAMT" ERFOLG "$BROWSER_OK Browser erfolgreich"; code=0; fi
  echo; echo "Protokoll: $PWD/$CSV"
  exit "$code"
}

zertifikat_entfernen() {
  # -t entfernt auch die Vertrauenseinstellung. Mehrere Reste früherer Läufe sind möglich.
  local n=0
  while [ $n -lt 10 ] && security find-certificate -c "$CN" "$SCHLUESSELBUND" >/dev/null 2>&1; do
    security delete-certificate -c "$CN" -t "$SCHLUESSELBUND" >/dev/null 2>&1 || return 1
    n=$((n + 1))
  done
  ! security find-certificate -c "$CN" "$SCHLUESSELBUND" >/dev/null 2>&1
}

hosts_entfernen() {
  grep -q "$MARKE" "$HOSTS" || return 0
  grep -v "$MARKE" "$HOSTS" > "$TMP/hosts"
  # Nie eine leere Datei zurückschreiben. cp erhält Besitzer und Rechte der vorhandenen Datei.
  [ -s "$TMP/hosts" ] || return 1
  sudo cp "$HOSTS" "$HOSTS.bff-sicherung" && sudo cp "$TMP/hosts" "$HOSTS" && ! grep -q "$MARKE" "$HOSTS"
}

aufraeumen() {
  local ok=0
  docker rm -f "$BILD" >/dev/null 2>&1
  zertifikat_entfernen || { echo "  Zertifikat bitte in der Schlüsselbundverwaltung löschen: $CN"; ok=1; }
  hosts_entfernen || { echo "  Bitte die Zeile mit '$MARKE' aus $HOSTS entfernen."; ok=1; }
  if docker image inspect "$BILD" >/dev/null 2>&1; then docker image rm "$BILD" >/dev/null 2>&1 || ok=1; fi
  return $ok
}

if [ "$(uname -s)" != Darwin ]; then echo "Dieses Skript ist für macOS. Für Windows: test-windows.ps1"; exit 2; fi
if [ "${1:-}" = aufraeumen ]; then
  echo "Entferne Zertifikat, Hosts-Eintrag, Container und Image des Tests ..."
  if aufraeumen; then echo "Fertig."; exit 0; else echo "Nicht alles entfernt, siehe oben."; exit 1; fi
fi

mkdir -p ergebnisse
printf '\357\273\277Zeit;Prüfung;Ergebnis;Detail\r\n' > "$CSV"
echo "Plattformtest für die BFF-Demo. Alles wird in $CSV protokolliert."; echo

melde "System" INFO "macOS $(sw_vers -productVersion), $(uname -m)"

# 1. Docker
if ! docker info >/dev/null 2>&1; then
  melde "Docker läuft" FEHLSCHLAG "Docker Desktop installieren oder starten"; abschluss
fi
melde "Docker läuft" ERFOLG "$(docker version --format '{{.Server.Version}} {{.Server.Arch}}' 2>/dev/null)"

# 2. Testserver bauen und starten
echo "  Baue den Testserver (beim ersten Mal mit Download) ..."
if ! docker build -q -t "$BILD" server > "$TMP/bau.log" 2>&1; then
  melde "Testserver bauen" FEHLSCHLAG "$(tail -n 3 "$TMP/bau.log")"; abschluss
fi
melde "Testserver bauen" ERFOLG
docker rm -f "$BILD" >/dev/null 2>&1
if ! docker run -d --name "$BILD" -p 127.0.0.1:443:443 "$BILD" > "$TMP/start.log" 2>&1; then
  melde "Port 443 nutzbar" FEHLSCHLAG "$(grep -iE 'error|already|denied' "$TMP/start.log" | tail -n 1)"; abschluss
fi
bereit=1
for _ in $(seq 1 30); do
  if curl -sk --max-time 2 -o /dev/null --resolve app.example.com:443:127.0.0.1 https://app.example.com/bereit; then bereit=0; break; fi
  sleep 1
done
if [ $bereit -ne 0 ]; then melde "Port 443 nutzbar" FEHLSCHLAG "Testserver antwortet nicht"; abschluss; fi
melde "Port 443 nutzbar" ERFOLG
for f in ca server verboten; do docker exec "$BILD" cat "/zert/$f.crt" > "$TMP/$f.crt"; done

# 3. Hostnamen
loest_auf() { dscacheutil -q host -a name "$1" | grep -q '^ip_address: 127\.0\.0\.1$'; }
if ! { loest_auf app.example.com && loest_auf login.example.com; }; then
  echo; echo "Der Test braucht diese Zeile in $HOSTS:"; echo "  $EINTRAG"
  if frage "Jetzt eintragen? macOS fragt nach deinem Passwort."; then
    # Fehlt am Dateiende der Zeilenumbruch, zuerst einen ergänzen.
    { [ -z "$(tail -c 1 "$HOSTS")" ] || echo; echo "$EINTRAG"; } | sudo tee -a "$HOSTS" >/dev/null
    sudo dscacheutil -flushcache; sudo killall -HUP mDNSResponder 2>/dev/null
    sleep 1
  fi
fi
if loest_auf app.example.com && loest_auf login.example.com; then melde "Hostnamen zeigen auf diesen Mac" ERFOLG
else melde "Hostnamen zeigen auf diesen Mac" FEHLSCHLAG "Eintrag in $HOSTS fehlt oder wirkt nicht"; abschluss; fi

# 4. Zertifikat
echo; echo "Der Test braucht ein lokales Zertifikat. Es gilt 7 Tage und nur für app.example.com und login.example.com."
if frage "Als vertrauenswürdig eintragen? macOS fragt nach deinem Passwort."; then
  zertifikat_entfernen
  security add-trusted-cert -r trustRoot -p ssl -k "$SCHLUESSELBUND" "$TMP/ca.crt" 2> "$TMP/trust.log"
fi
if security verify-cert -c "$TMP/server.crt" -p ssl -s app.example.com >/dev/null 2>&1 &&
   security verify-cert -c "$TMP/server.crt" -p ssl -s login.example.com >/dev/null 2>&1; then
  melde "Zertifikat wird vertraut" ERFOLG
  if security verify-cert -c "$TMP/verboten.crt" -p ssl -s verboten.example.org >/dev/null 2>&1; then
    melde "Fremder Name wird abgelehnt" FEHLSCHLAG "macOS beachtet die Einschränkung nicht"
  else melde "Fremder Name wird abgelehnt" ERFOLG; fi
else
  melde "Zertifikat wird vertraut" FEHLSCHLAG "$(cat "$TMP/trust.log" 2>/dev/null)"
  melde "Fremder Name wird abgelehnt" ÜBERSPRUNGEN "ohne vertrautes Zertifikat nicht aussagekräftig"
fi

# 5. Browser: Das Ergebnis meldet die Testseite selbst, das Skript liest es aus dem Log.
meldungen() { docker logs "$BILD" 2>/dev/null | grep '^MELDUNG|'; }

pruefe_browser() { # Name der App, Fehlerstufe
  local app="$1" stufe="$2" vorher zeile="" start warnung=nein
  if [ ! -d "/Applications/$app.app" ] && [ ! -d "$HOME/Applications/$app.app" ] && [ ! -d "/System/Volumes/Preboot/Cryptexes/App/System/Applications/$app.app" ]; then
    melde "Browser $app" ÜBERSPRUNGEN "nicht installiert"; return
  fi
  echo
  if ! frage "$app jetzt testen? (offene Fenster bleiben erhalten)"; then melde "Browser $app" ÜBERSPRUNGEN "auf Wunsch"; return; fi
  vorher=$(meldungen | wc -l)
  open -a "$app" https://app.example.com/
  echo "  Bitte im Browser auf 'Test starten' und dann auf 'Anmelden' klicken (höchstens $WARTEZEIT Sekunden) ..."
  start=$(date +%s)
  while [ $(($(date +%s) - start)) -lt "$WARTEZEIT" ]; do
    if [ "$(meldungen | wc -l)" -gt "$vorher" ]; then zeile=$(meldungen | tail -n 1); break; fi
    sleep 1
  done
  if [ -z "$zeile" ]; then melde "Browser $app" "$stufe" "keine Rückmeldung innerhalb von $WARTEZEIT Sekunden"; return; fi
  frage "Kam in $app eine Zertifikatswarnung?" && warnung=ja
  local login session js sicher agent
  IFS='|' read -r _ login session js sicher agent <<< "$zeile"
  local detail="Warnung=$warnung, Login-Cookie=$login, Session-Cookie=$session, für JavaScript unsichtbar=$js, HTTPS sicher=$sicher, $agent"
  if [ "$warnung$login$session$js$sicher" = neinjajajaja ]; then
    melde "Browser $app" ERFOLG "$detail"
    [ "$stufe" = FEHLSCHLAG ] && BROWSER_OK=$((BROWSER_OK + 1))
  else melde "Browser $app" "$stufe" "$detail"; fi
}
pruefe_browser "Google Chrome" FEHLSCHLAG
pruefe_browser "Microsoft Edge" FEHLSCHLAG
pruefe_browser "Firefox" FEHLSCHLAG
pruefe_browser "Safari" HINWEIS # laut Spezifikation nicht zugesichert, zählt nicht als Fehler

# 6. Rückbau
echo
if frage "Zertifikat, Hosts-Eintrag und Image jetzt wieder entfernen?"; then
  if aufraeumen; then melde "Rückbau" ERFOLG; else melde "Rückbau" FEHLSCHLAG "siehe Hinweise oben"; fi
else
  melde "Rückbau" ÜBERSPRUNGEN "später: bash test-mac.sh aufraeumen"
fi
abschluss
