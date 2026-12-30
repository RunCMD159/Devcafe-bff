#!/usr/bin/env bash
# Gate der Aufgabe T-020: demo.sh setup und die Prüfung der Voraussetzungen (REQ-051, NFR-012, NFR-013).
# Braucht nur Docker und die lokal vorhandenen Images, keine Administratorrechte. Ändert nichts am Rechner
# und fasst demo/.lokal/ nicht an: Alles entsteht in einem eigenen Verzeichnis (DEMO_LOKAL_VERZEICHNIS).
# Die Hosts-Datei, der Port, die Plattform und der Vertrauensspeicher werden im Testmodus ersetzt.
set -u
umask 077

HIER=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HIER/.." && pwd)
SKRIPT=$DEMO/demo.sh
IMAGE=devcafe-demo/zertifikat:lokal
JDK=eclipse-temurin@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78
BASIS=eclipse-temurin@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
ERWARTET=160 # Anzahl der Prüfungen: eine abgebrochene Gruppe darf nicht grün werden.

for image in "$BASIS" "$JDK"; do
  docker image inspect "$image" >/dev/null 2>&1 || {
    echo "FEHLER: Image nicht lokal vorhanden oder Docker läuft nicht: $image"
    echo "Die Prüfungen laden nichts nach und überspringen nichts."
    exit 1
  }
done
IMAGE_WAR_DA=nein
docker image inspect "$IMAGE" >/dev/null 2>&1 && IMAGE_WAR_DA=ja

W=$(mktemp -d "${TMPDIR:-/tmp}/devcafe-setup.XXXXXX") || exit 1
W=$(cd "$W" && pwd -P)
BLOCKER=devcafe-test-port-$$
aufraeumen() {
  docker rm -f "$BLOCKER" "$REST" >/dev/null 2>&1
  rm -rf "$W"
  [ "$IMAGE_WAR_DA" = nein ] && docker image rm "$IMAGE" >/dev/null 2>&1
}
trap aufraeumen EXIT
trap 'exit 130' INT TERM

ok() { echo "OK $1"; }
fehlt() { echo "FEHLER $1${2:+: $2}"; }
gleich() { if [ "$2" = "$3" ]; then ok "$1"; else fehlt "$1" "erwartet '$3', erhalten '$2'"; fi; }
enthaelt() { case "$2" in *"$3"*) ok "$1" ;; *) fehlt "$1" "'$3' fehlt in: $(echo "$2" | tr '\n' ' ')" ;; esac; }
# Nennt den gesuchten Wert nie: Er kann ein Geheimnis sein.
ohne() { case "$2" in *"$3"*) fehlt "$1" "der gesuchte Wert steht in der Ausgabe" ;; *) ok "$1" ;; esac; }
rechte() { ls -ld "$1" | cut -c1-10; }
pruefsumme() { (cd "$1" && cksum ./* 2>/dev/null); }
ursachen() { echo "$1" | grep -c '^URSACHE:'; }
zahl_eintraege() { ls -A "$1" 2>/dev/null | wc -l | tr -d ' '; }

# Freier Port für die Prüfung von "Port 443": probiert, bis keine Verbindung zustande kommt.
freier_port() {
  local p
  while :; do
    p=$((20000 + RANDOM % 20000))
    (exec 3<>"/dev/tcp/127.0.0.1/$p") 2>/dev/null || break
  done
  echo "$p"
}
PORT=$(freier_port)
# Ersatz für sudo: Ruft demo.sh es je auf, bleibt eine Spur zurück.
mkdir -p "$W/bin-sudo"
for f in sudo doas; do
  printf '#!/bin/sh\ntouch "%s"\nexit 1\n' "$W/sudo-aufgerufen" >"$W/bin-sudo/$f"
  chmod 700 "$W/bin-sudo/$f"
done
export PATH="$W/bin-sudo:$PATH"
export DEMO_LOKAL_VERZEICHNIS="$W/lokal"
# Eigener Projektname: Eine laufende Demo soll die Prüfungen nicht beeinflussen.
export COMPOSE_PROJECT_NAME=devcafe-test-$$
REST=devcafe-test-rest-$$

NAMEN="app.example.com login.example.com"
printf '127.0.0.1 localhost\n127.0.0.1 %s # test\n' "$NAMEN" >"$W/hosts"
printf '127.0.0.1 localhost\n' >"$W/hosts-leer"

# demo.sh im Testmodus, alles Ersetzte ausdrücklich. Aufruf: demo [VAR=WERT ...] -- befehl ...
demo() {
  local zusatz=""
  while [ "$1" != -- ]; do
    zusatz="$zusatz $1"
    shift
  done
  shift
  # shellcheck disable=SC2086
  env DEMO_TESTMODUS=1 DEMO_TEST_PLATTFORM=linux DEMO_TEST_HOSTS="$W/hosts" DEMO_TEST_PORT="$PORT" \
    DEMO_TEST_VERTRAUENSDATEI="$W/vertrauen" $zusatz bash "$SKRIPT" "$@" 2>&1
}

statisch() {
  if bash -n "$SKRIPT" 2>/dev/null; then ok "REQ-051: demo.sh ist gültige Shell"; else fehlt "REQ-051: demo.sh ist gültige Shell"; fi
  gleich "REQ-051: unbekannter Befehl endet mit Aufrufhinweis" "$(bash "$SKRIPT" gibtesnicht >/dev/null 2>&1; echo $?)" 2
}

# ---------- Einrichtung: einmal erzeugen, alle lesenden Prüfungen nutzen dieses Material ----------
einrichten() {
  local aus code beginn=$SECONDS
  aus=$(demo -- setup)
  code=$?
  echo "$((SECONDS - beginn))" >"$W/dauer-setup"
  gleich "NFR-012: setup gelingt" "$code" 0
  [ "$code" -eq 0 ] || echo "$aus" | sed 's/^/    /'
  M=$DEMO_LOKAL_VERZEICHNIS/material
  gleich "NFR-012: Verzeichnis nur für den Benutzer (0700)" "$(rechte "$DEMO_LOKAL_VERZEICHNIS") $(rechte "$M")" "drwx------ drwx------"
  local offen="" f
  for f in "$M"/*; do [ "$(rechte "$f")" = "-rw-------" ] || offen="$offen ${f##*/}"; done
  gleich "NFR-012: alle Dateien nur für den Benutzer (0600)" "$offen" ""
  gleich "NFR-012: genau die erwarteten Dateien, kein Schlüssel der Zertifizierungsstelle" \
    "$(ls -A "$M" | LC_ALL=C sort | tr '\n' ' ')" "admin-passwort ca-name ca.crt client-secret server.crt server.key truststore.p12 "
  ohne "NFR-012: Ausgabe von setup ohne Client-Secret" "$aus" "$(cat "$M/client-secret" 2>/dev/null || echo FEHLT)"
  ohne "NFR-012: Ausgabe von setup ohne Admin-Passwort" "$aus" "$(cat "$M/admin-passwort" 2>/dev/null || echo FEHLT)"
  ohne "NFR-012: Ausgabe von setup ohne Schlüssel" "$aus" "PRIVATE KEY"
  enthaelt "REQ-051: setup nennt die Befehle zum Vertrauen" "$aus" "update-ca-certificates"
  enthaelt "REQ-051: setup nennt die Befehle für Firefox" "$aus" "Firefox"
  enthaelt "REQ-051: setup nennt den Hosts-Eintrag" "$aus" "tee -a /etc/hosts"
  enthaelt "NFR-013: setup nennt den Rückbau" "$aus" "Rückbau"
  cp "$M/ca.crt" "$W/vertrauen" 2>/dev/null
}

# ---------- Gruppe: Eigenschaften der Zertifikate (ein Container nach dem anderen) ----------
zertifikate() {
  mkdir -p "$W/aus"
  docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --tmpfs /tmp:rw,mode=1777 \
    --mount "type=bind,src=$DEMO_LOKAL_VERZEICHNIS/material,dst=/material,readonly" \
    --mount "type=bind,src=$W/aus,dst=/aus" \
    --mount "type=bind,src=$HIER/zertifikat-im-container.sh,dst=/pruefung.sh,readonly" \
    "$IMAGE" /pruefung.sh 2>&1
}

java_tls() {
  docker run --rm --network none --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --tmpfs /tmp:rw,mode=1777 -e HOME=/tmp \
    --mount "type=bind,src=$DEMO_LOKAL_VERZEICHNIS/material,dst=/material,readonly" \
    --mount "type=bind,src=$W/aus/zusatz,dst=/zusatz,readonly" \
    --mount "type=bind,src=$HIER/PruefeTls.java,dst=/pruefung/PruefeTls.java,readonly" \
    "$JDK" java -XX:-UsePerfData /pruefung/PruefeTls.java /material /zusatz 2>&1 && echo "ENDE java"
}

# ---------- Gruppe: Voraussetzungen (REQ-051) ----------
# Erwartet genau eine Ursache mit Abhilfe und Fehlerstatus. Aufruf: nur NAME TEXT [VAR=WERT ...]
nur() {
  local name=$1 text=$2 aus code
  shift 2
  aus=$(demo "$@" -- start)
  code=$?
  gleich "REQ-051: $name: Fehlerstatus" "$code" 1
  enthaelt "REQ-051: $name: nennt die Ursache" "$aus" "$text"
  gleich "REQ-051: $name: keine weitere Ursache" "$(ursachen "$aus")" 1
  enthaelt "REQ-051: $name: nennt die Abhilfe" "$aus" "ABHILFE:"
}

voraussetzungen() {
  local aus code bin f
  aus=$(demo -- start)
  code=$?
  gleich "REQ-051: alles erfüllt: eigener Status, weil der Testmodus nichts startet" "$code" 3
  gleich "REQ-051: alles erfüllt: keine Ursache" "$(ursachen "$aus")" 0
  enthaelt "REQ-051: alles erfüllt: kein vorgetäuschter Erfolg" "$aus" "keine Dienste gestartet"
  enthaelt "REQ-051: Testmodus wird laut angekündigt" "$aus" "TESTMODUS"

  # Ohne DEMO_TESTMODUS wirken die Ersatzwerte nicht: Sie taugen nicht, um Prüfungen still zu umgehen.
  aus=$(env DEMO_TEST_HOSTS="$W/hosts" DEMO_TEST_PLATTFORM=wsl DEMO_TEST_VERTRAUENSDATEI="$W/vertrauen" \
    bash "$SKRIPT" start 2>&1)
  enthaelt "REQ-051: Ersatzwerte ohne Testmodus werden gemeldet und ignoriert" "$aus" "werden ignoriert"
  ohne "REQ-051: Ersatzwerte ohne Testmodus ändern die geprüfte Datei nicht" "$aus" "$W/hosts"

  printf '127.0.0.1 login.example.com\n' >"$W/h1"
  nur "Hosts-Eintrag für app fehlt" "app.example.com fehlt" DEMO_TEST_HOSTS="$W/h1"
  printf '127.0.0.1 app.example.com\n# 127.0.0.1 login.example.com\n' >"$W/h2"
  nur "Hosts-Eintrag für login nur auskommentiert" "login.example.com fehlt" DEMO_TEST_HOSTS="$W/h2"
  printf '192.0.2.7 app.example.com\r\n127.0.0.1 login.example.com\r\n' >"$W/h3"
  nur "Hosts-Eintrag zeigt woanders hin" "192.0.2.7" DEMO_TEST_HOSTS="$W/h3"

  docker run -d --name "$BLOCKER" --read-only --cap-drop ALL -p "127.0.0.1:$PORT:8443" \
    "$IMAGE" -c 'exec sleep 120' >/dev/null 2>&1 || fehlt "REQ-051: Port für die Prüfung belegen"
  nur "Port belegt" "Port $PORT auf 127.0.0.1 ist belegt"
  docker rm -f "$BLOCKER" >/dev/null 2>&1

  nur "Zertifikat nicht vertraut" "nicht als vertrauenswürdig" DEMO_TEST_VERTRAUENSDATEI="$W/hosts-leer"

  mkdir -p "$W/leer"
  nur "Zertifikat fehlt" "Zertifikat fehlt" DEMO_LOKAL_VERZEICHNIS="$W/leer"
  kopie() { rm -rf "$W/$1" && mkdir -p "$W/$1" && cp -Rp "$2" "$W/$1/material"; }
  kopie unvollstaendig "$DEMO_LOKAL_VERZEICHNIS/material"
  rm -f "$W/unvollstaendig/material/client-secret"
  nur "Geheimnis fehlt" "client-secret" DEMO_LOKAL_VERZEICHNIS="$W/unvollstaendig"
  kopie alt "$W/aus/abgelaufen"
  nur "Zertifikat abgelaufen" "abgelaufen" DEMO_LOKAL_VERZEICHNIS="$W/alt" DEMO_TEST_VERTRAUENSDATEI="$W/alt/material/ca.crt"
  kopie knapp "$W/aus/bald"
  nur "Zertifikat läuft bald ab" "weniger als 24 Stunden" DEMO_LOKAL_VERZEICHNIS="$W/knapp" DEMO_TEST_VERTRAUENSDATEI="$W/knapp/material/ca.crt"
  kopie schluessel "$DEMO_LOKAL_VERZEICHNIS/material"
  cp "$W/aus/zusatz/fremd.key" "$W/schluessel/material/server.key"
  nur "Schlüssel passt nicht" "passen nicht zusammen" DEMO_LOKAL_VERZEICHNIS="$W/schluessel"
  kopie stelle "$DEMO_LOKAL_VERZEICHNIS/material"
  cp "$W/aus/bald/ca.crt" "$W/aus/bald/ca-name" "$W/aus/abgelaufen/truststore.p12" "$W/stelle/material/"
  cp "$W/aus/zusatz/ca.crt" "$W/stelle/material/ca.crt"
  nur "Zertifikat passt nicht zur Zertifizierungsstelle" "passt nicht zur Zertifizierungsstelle" DEMO_LOKAL_VERZEICHNIS="$W/stelle"
  kopie rechte "$DEMO_LOKAL_VERZEICHNIS/material"
  chmod 644 "$W/rechte/material/server.key"
  nur "Rechte zu offen" "Rechte" DEMO_LOKAL_VERZEICHNIS="$W/rechte"

  # Docker: echte Fälle statt Ersatzwerte, nur über PATH und DOCKER_HOST.
  nur "Docker läuft nicht" "Docker läuft nicht" DOCKER_HOST=unix:///nicht/vorhanden.sock
  bin=$W/bin-ohne
  mkdir -p "$bin"
  for f in bash sh env dirname basename cat ls cut grep sed awk tr id uname mkdir rm mv chmod find sort head tail mktemp wc sleep cksum rmdir; do
    ln -s "$(command -v $f)" "$bin/$f"
  done
  nur "Docker fehlt" "Docker ist nicht installiert" PATH="$bin"
  mkdir -p "$W/bin-compose"
  cat >"$W/bin-compose/docker" <<ENDE
#!/bin/sh
[ "\$1" = compose ] && { echo "docker: 'compose' is not a docker command." >&2; exit 1; }
exec "$(command -v docker)" "\$@"
ENDE
  chmod 700 "$W/bin-compose/docker"
  nur "Compose fehlt" "Docker Compose fehlt" PATH="$W/bin-compose:$PATH"

  # Mehrere Ursachen zusammen: alle werden genannt.
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$W/leer" DEMO_TEST_HOSTS="$W/hosts-leer" PATH="$W/bin-compose:$PATH" -- start)
  code=$?
  gleich "REQ-051: mehrere Ursachen: Fehlerstatus" "$code" 1
  gleich "REQ-051: mehrere Ursachen: alle vier" "$(ursachen "$aus")" 4
  for f in "app.example.com fehlt" "login.example.com fehlt" "Zertifikat fehlt" "Docker Compose fehlt"; do
    enthaelt "REQ-051: mehrere Ursachen: '$f'" "$aus" "$f"
  done

  # WSL2: Der Browser läuft unter Windows, deshalb zählt auch die Hosts-Datei von Windows.
  mkdir -p "$W/bin-wsl"
  cat >"$W/bin-wsl/certutil.exe" <<ENDE
#!/bin/sh
for a in "\$@"; do [ "\$a" = "\$(cat "$DEMO_LOKAL_VERZEICHNIS/material/ca-name")" ] && exit 0; done
exit 1
ENDE
  chmod 700 "$W/bin-wsl/certutil.exe"
  printf '127.0.0.1 login.example.com\r\n' >"$W/hosts-win"
  nur "WSL2 ohne Eintrag unter Windows (app)" "app.example.com fehlt in $W/hosts-win" \
    DEMO_TEST_PLATTFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/hosts-win" PATH="$W/bin-wsl:$PATH"
  cp "$W/hosts" "$W/hosts-win"
  aus=$(demo DEMO_TEST_PLATTFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/hosts-win" PATH="$W/bin-wsl:$PATH" -- start)
  gleich "REQ-051: WSL2 mit beiden Einträgen ist erfüllt" "$?" 3
  nur "WSL2 ohne lesbare Windows-Hosts-Datei" "nicht lesbar" \
    DEMO_TEST_PLATTFORM=wsl DEMO_TEST_WINDOWS_HOSTS="$W/gibtesnicht" PATH="$W/bin-wsl:$PATH"
  echo "ENDE voraussetzungen"
}

# ---------- Gruppe: Wiederholung, Ersetzen, Abbruch, Entfernen ----------
wiederholung() {
  local aus code vorher nachher d=$W/wdh
  mkdir -p "$d" && cp -Rp "$DEMO_LOKAL_VERZEICHNIS/material" "$d/material"
  vorher=$(pruefsumme "$d/material")
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" -- setup)
  gleich "NFR-012: zweiter Lauf gelingt" "$?" 0
  enthaelt "NFR-012: zweiter Lauf sagt, dass er das Material behält" "$aus" "bleibt erhalten"
  gleich "NFR-012: zweiter Lauf ändert nichts" "$(pruefsumme "$d/material")" "$vorher"

  cp "$W/aus/abgelaufen/"* "$d/material/"
  vorher=$(pruefsumme "$d/material")
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" -- setup)
  gleich "NFR-013: abgelaufenes Material: setup ohne Option bricht ab" "$?" 1
  enthaelt "NFR-013: abgelaufenes Material: nennt die Option" "$aus" "setup --neu"
  enthaelt "NFR-013: abgelaufenes Material: nennt das erneute Vertrauen" "$aus" "erneut"
  gleich "NFR-013: abgelaufenes Material bleibt ohne Option unverändert" "$(pruefsumme "$d/material")" "$vorher"

  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" -- setup --neu)
  gleich "NFR-012: setup --neu gelingt" "$?" 0
  nachher=$(pruefsumme "$d/material")
  if [ "$nachher" != "$vorher" ] && ! cmp -s "$d/material/client-secret" "$W/aus/abgelaufen/client-secret"; then
    ok "NFR-012: setup --neu erzeugt neues Material"
  else fehlt "NFR-012: setup --neu erzeugt neues Material"; fi
  enthaelt "NFR-013: setup --neu nennt den Rückbau der alten Stelle" "$aus" "$(cat "$W/aus/abgelaufen/ca-name")"
  gleich "NFR-012: nach --neu keine Reste" "$(ls -A "$d" | tr '\n' ' ')" "material "

  # Abbruch: Ein Ersatz für docker hinterlässt beim Erzeugen halbe Dateien und scheitert oder bricht demo.sh ab.
  mkdir -p "$W/bin-abbruch"
  cat >"$W/bin-abbruch/docker" <<ENDE
#!/bin/sh
for a in "\$@"; do
  case "\$a" in
    type=bind,src=*,dst=/ausgabe)
      ziel=\${a#type=bind,src=}; ziel=\${ziel%,dst=/ausgabe}
      echo halb >"\$ziel/ca.crt"
      [ "\$ABBRUCH" = signal ] && kill -TERM \$PPID
      exit 1 ;;
  esac
done
exec "$(command -v docker)" "\$@"
ENDE
  chmod 700 "$W/bin-abbruch/docker"
  local art
  for art in fehler signal; do
    aus=$(demo DEMO_LOKAL_VERZEICHNIS="$W/ab-$art" PATH="$W/bin-abbruch:$PATH" ABBRUCH=$art -- setup)
    code=$?
    if [ "$code" -ne 0 ]; then ok "NFR-012: Abbruch ($art) endet mit Fehlerstatus"; else fehlt "NFR-012: Abbruch ($art) endet mit Fehlerstatus"; fi
    gleich "NFR-012: Abbruch ($art) hinterlässt nichts Halbes" "$(zahl_eintraege "$W/ab-$art")" 0
  done
  vorher=$(pruefsumme "$d/material")
  demo DEMO_LOKAL_VERZEICHNIS="$d" PATH="$W/bin-abbruch:$PATH" ABBRUCH=signal -- setup --neu >/dev/null
  gleich "NFR-012: abgebrochenes --neu lässt das alte Material unverändert" "$(pruefsumme "$d/material") $(ls -A "$d" | tr '\n' ' ')" "$vorher material "

  echo fremd >"$d/eigene-datei"
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" -- remove)
  gleich "NFR-012: remove meldet unbekannte Dateien mit Fehlerstatus" "$?" 1
  gleich "NFR-012: remove löscht nur das Eigene" "$(ls -A "$d" | tr '\n' ' ')" "eigene-datei "
  enthaelt "NFR-012: remove listet, was es löscht" "$aus" "server.key"
  enthaelt "NFR-013: remove erklärt den Rückbau der Hosts-Einträge" "$aus" "/etc/hosts"
  enthaelt "NFR-013: remove erklärt den Rückbau des Vertrauens" "$aus" "update-ca-certificates --fresh"
  rm "$d/eigene-datei" && cp -Rp "$DEMO_LOKAL_VERZEICHNIS/material" "$d/material"
  demo DEMO_LOKAL_VERZEICHNIS="$d" -- remove >/dev/null
  gleich "NFR-012: remove löscht das Verzeichnis" "$?$([ -e "$d" ] && echo " vorhanden")" 0
  echo "ENDE wiederholung"
}

# ---------- Gruppe: Erneuern, während Container da sind ----------
laufend() {
  local aus vorher d=$W/lauf
  mkdir -p "$d" && cp -Rp "$DEMO_LOKAL_VERZEICHNIS/material" "$d/material"
  # Ein angelegter, nie gestarteter Container genügt: Er trägt den Projektnamen.
  docker create --name "$REST" --label "com.docker.compose.project=$COMPOSE_PROJECT_NAME" "$IMAGE" >/dev/null 2>&1 ||
    fehlt "REQ-050: Container für die Prüfung anlegen"
  vorher=$(pruefsumme "$d/material")
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" -- setup --neu)
  gleich "REQ-050: setup --neu bei vorhandenen Containern: Fehlerstatus" "$?" 1
  enthaelt "REQ-050: setup --neu bei vorhandenen Containern: nennt die Ursache" "$aus" "Container der Demo"
  enthaelt "REQ-050: setup --neu bei vorhandenen Containern: nennt die Abhilfe" "$aus" "demo/demo.sh stop"
  gleich "REQ-050: setup --neu bei vorhandenen Containern ersetzt nichts" \
    "$(pruefsumme "$d/material") $(ls -A "$d" | tr '\n' ' ')" "$vorher material "
  demo DEMO_LOKAL_VERZEICHNIS="$d/leer" -- setup >/dev/null
  gleich "REQ-050: ohne Material erzeugt setup bei vorhandenen Containern nichts" "$?$([ -e "$d/leer" ] && echo " angelegt")" 1
  demo DEMO_LOKAL_VERZEICHNIS="$d" -- setup >/dev/null
  gleich "REQ-050: setup mit gültigem Material bleibt bei vorhandenen Containern möglich" "$?" 0
  docker rm -f "$REST" >/dev/null 2>&1
  echo "ENDE laufend"
}

# ---------- Gruppe: Rückbau je Plattform (NFR-013) ----------
# Dateien, auf die die angezeigten Befehle zum Entfernen (Arch) verweisen.
befehlsdateien() { echo "$1" | sed -n 's/.*trust anchor --remove "\([^"]*\)".*/\1/p'; }
# Zahl der genannten Dateien, die es gibt, und Zahl der genannten Dateien.
alle_vorhanden() {
  local f da=0 n=0
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    n=$((n + 1))
    [ -s "$f" ] && da=$((da + 1))
  done <<ENDE
$(befehlsdateien "$1" | LC_ALL=C sort -u)
ENDE
  echo "$da von $n"
}
gleiche_datei() { if cmp -s "$2" "$3"; then ok "$1"; else fehlt "$1"; fi; }

rueckbau() {
  local aus d=$W/arch
  mkdir -p "$d" && cp -Rp "$DEMO_LOKAL_VERZEICHNIS/material" "$d/material"
  cp "$d/material/ca.crt" "$W/alt-ca.crt"
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" DEMO_TEST_VERTRAUENSART=arch -- setup --neu)
  gleich "NFR-013: Arch: setup --neu gelingt" "$?" 0
  cp "$d/material/ca.crt" "$W/neu-ca.crt"
  gleiche_datei "NFR-013: Arch: nach --neu entfernt der erste Befehl die alte Stelle" \
    "$(befehlsdateien "$aus" | head -n 1)" "$W/alt-ca.crt"
  gleiche_datei "NFR-013: Arch: der Rückbau der Anleitung entfernt die neue Stelle" \
    "$(befehlsdateien "$aus" | tail -n 1)" "$W/neu-ca.crt"
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" DEMO_TEST_VERTRAUENSART=arch -- remove)
  gleich "NFR-013: Arch: remove gelingt" "$?" 0
  gleich "NFR-013: Arch: nach remove funktionieren die Befehle für alte und neue Stelle" "$(alle_vorhanden "$aus")" "2 von 2"
  gleich "NFR-012: Arch: remove behält nur die Ablage für den Rückbau" "$(ls -A "$d" | tr '\n' ' ')" "rueckbau "
  gleich "NFR-012: Arch: die Ablage enthält nur Zertifikate, keinen Schlüssel" \
    "$(ls -A "$d/rueckbau" | grep -c '\.crt$') $(ls -A "$d/rueckbau" | wc -l | tr -d ' ') $(cat "$d/rueckbau"/* | grep -c 'PRIVATE KEY')" "2 2 0"
  enthaelt "NFR-013: Arch: remove sagt, was bleibt" "$aus" "Es bleibt"
  enthaelt "NFR-013: Arch: remove nennt, wie man den Rest löscht" "$aus" "rmdir '$d'"
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" DEMO_TEST_VERTRAUENSART=arch -- remove)
  gleich "NFR-013: Arch: erneutes remove nennt die Befehle weiter" "$? $(alle_vorhanden "$aus")" "0 2 von 2"

  d=$W/fedora
  mkdir -p "$d" && cp -Rp "$DEMO_LOKAL_VERZEICHNIS/material" "$d/material"
  aus=$(demo DEMO_LOKAL_VERZEICHNIS="$d" DEMO_TEST_VERTRAUENSART=fedora -- setup)
  enthaelt "NFR-013: Fedora: Rückbau ohne Datei" "$aus" \
    "sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust"
  enthaelt "NFR-013: Rückbau nennt das Löschen der Sicherung der Hosts-Datei" "$aus" "sudo rm /etc/hosts.devcafe-sicherung"
  demo DEMO_LOKAL_VERZEICHNIS="$d" DEMO_TEST_VERTRAUENSART=fedora -- remove >/dev/null
  gleich "NFR-012: Fedora: remove löscht das Verzeichnis" "$?$([ -e "$d" ] && echo " vorhanden")" 0
  echo "ENDE rueckbau"
}

beginn=$SECONDS
statisch >"$W/1.log"
einrichten >>"$W/1.log"
zertifikate >"$W/2.log"
# Höchstens drei Container gleichzeitig: Die Voraussetzungen brauchen bis zu zwei (belegter Port und Prüfung),
# Java und die Wiederholung laufen deshalb nacheinander daneben.
{ java_tls >"$W/3.log"; wiederholung >"$W/5.log"; laufend >"$W/6.log"; rueckbau >"$W/7.log"; } &
voraussetzungen >"$W/4.log" &
wait
if [ -e "$W/sudo-aufgerufen" ]; then fehlt "REQ-051: demo.sh ruft nie sudo auf"; else ok "REQ-051: demo.sh ruft nie sudo auf"; fi >>"$W/1.log"

cat "$W"/[1-7].log | grep -v '^ENDE '
bestanden=$(cat "$W"/[1-7].log | grep -c '^OK ')
gescheitert=$(cat "$W"/[1-7].log | grep -c '^FEHLER ')
for gruppe in zertifikat java voraussetzungen wiederholung laufend rueckbau; do
  cat "$W"/[2-7].log | grep -qx "ENDE $gruppe" || {
    echo "FEHLER Gruppe $gruppe ist nicht vollständig durchgelaufen"
    gescheitert=$((gescheitert + 1))
  }
done
echo
echo "Dauer setup: $(cat "$W/dauer-setup")s, gesamt: $((SECONDS - beginn))s"
echo "$bestanden bestanden, $gescheitert fehlgeschlagen, erwartet $ERWARTET"
if [ "$gescheitert" -ne 0 ] || [ "$bestanden" -ne "$ERWARTET" ]; then
  echo "Prüfung FEHLGESCHLAGEN."
  exit 1
fi
echo "Alle Prüfungen bestanden."
