#!/usr/bin/env bash
# Gate der Aufgabe T-021: "demo.sh start" bringt Keycloak hinter dem HTTPS-Eingang hoch
# (REQ-050, REQ-054, NFR-010, NFR-014, NFR-017). Seit T-022 laufen auch BFF und Bestell-API mit: Start, Härtung und
# Ressourcen werden hier geprüft, Login und API-Aufruf in durchstich.sh.
#
# Braucht Docker, curl und Node auf dem Rechner, aber keine Hosts-Einträge, kein Vertrauen im Rechner und keine
# Administratorrechte: Die Namen löst curl mit --resolve auf, das Zertifikat prüft es mit --cacert.
# Eigenes Material, eigener Compose-Projektname; demo/.lokal/material bleibt unberührt. Läuft bereits eine Demo,
# bricht die Prüfung ab. Keine Ausgabe nennt Tokens, Codes, Cookies oder Passwörter.
set -u
umask 077

HIER=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HIER/.." && pwd)
SKRIPT=$DEMO/demo.sh
HELFER=$HIER/oidc.mjs
NGINX=nginx@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
IMAGES="devcafe-demo/keycloak:lokal devcafe-demo/eingang:lokal devcafe-demo/bff:lokal devcafe-demo/bestell-api:lokal devcafe-demo/zertifikat:lokal"
ERWARTET=182 # Anzahl der Prüfungen: eine abgebrochene Gruppe darf nicht grün werden.
ISSUER=https://login.example.com/realms/devcafe
OIDC=$ISSUER/protocol/openid-connect
RUECKGABE=https://app.example.com/bff/callback
ABMELDEZIEL=https://app.example.com/
CLIENT=bestell-bff
# Erfundener Benutzer mit dokumentiertem Passwort (demo/keycloak/README.md).
BENUTZER=anna
PASSWORT=anna-demo-2026

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "FEHLER: $p fehlt; die Prüfung überspringt nichts."; exit 1; }
done
docker compose version >/dev/null 2>&1 || { echo "FEHLER: Docker Compose fehlt."; exit 1; }
docker image inspect "$NGINX" >/dev/null 2>&1 || { echo "FEHLER: Image nicht lokal vorhanden: $NGINX"; exit 1; }
if [ -n "$(docker ps -aq --filter label=com.docker.compose.project=devcafe-demo)" ]; then
  echo "FEHLER: Es läuft bereits eine Demo (oder Reste davon). Erst mit demo/demo.sh stop beenden."
  exit 1
fi
if (exec 3<>/dev/tcp/127.0.0.1/443) 2>/dev/null; then
  echo "FEHLER: Port 443 auf 127.0.0.1 ist belegt. Läuft noch eine Demo oder ein anderes Programm?"
  exit 1
fi

# Arbeitsverzeichnis an festem, von Git ausgenommenem Ort: So löscht das Aufräumen nur einen wörtlichen Pfad.
cd "$DEMO/.." || exit 1
[ -d demo/.lokal ] || mkdir -m 700 demo/.lokal || exit 1
rm -rf demo/.lokal/pruefung-betrieb
mkdir demo/.lokal/pruefung-betrieb || exit 1
W=$DEMO/.lokal/pruefung-betrieb
export COMPOSE_PROJECT_NAME=devcafe-test-$$
export DEMO_LOKAL_VERZEICHNIS=$W/lokal
unset DEMO_ACCESS_TOKEN_SEKUNDEN DEMO_START_ZEITLIMIT DEMO_TESTMODUS
M=$DEMO_LOKAL_VERZEICHNIS/material
P=$COMPOSE_PROJECT_NAME

sicherung() { echo "devcafe-test/sicherung-$$:$(echo "$1" | tr '/:' '--')"; }
sichere_images() { local i; for i in $IMAGES; do docker tag "$i" "$(sicherung "$i")" || return 1; done; }
stelle_images_her() {
  local i s
  for i in $IMAGES; do
    s=$(sicherung "$i")
    docker image inspect "$s" >/dev/null 2>&1 || continue
    docker image inspect "$i" >/dev/null 2>&1 || docker tag "$s" "$i"
    docker image rm "$s" >/dev/null 2>&1
  done
}
aufraeumen() {
  local rest
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  stelle_images_her
  cd "$DEMO/.." && rm -rf demo/.lokal/pruefung-betrieb
  rmdir demo/.lokal 2>/dev/null
}
trap aufraeumen EXIT
trap 'exit 130' INT TERM

BESTANDEN=0
GESCHEITERT=0
ok() { echo "OK $1"; BESTANDEN=$((BESTANDEN + 1)); }
fehlt() { echo "FEHLER $1${2:+: $2}"; GESCHEITERT=$((GESCHEITERT + 1)); }
gleich() { if [ "$2" = "$3" ]; then ok "$1"; else fehlt "$1" "erwartet '$3', erhalten '$2'"; fi; }
enthaelt() { case "$2" in *"$3"*) ok "$1" ;; *) fehlt "$1" "'$3' fehlt" ;; esac; }
ohne_text() { case "$2" in *"$3"*) fehlt "$1" "unerwarteter Text vorhanden" ;; *) ok "$1" ;; esac; }
wahr() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else fehlt "$name"; fi; }
falsch() { local name=$1; shift; if "$@" >/dev/null 2>&1; then fehlt "$name"; else ok "$name"; fi; }

helfer() { node "$HELFER" "$@"; }
# Jede Anfrage prüft das Zertifikat gegen die erzeugte Zertifizierungsstelle; nie -k.
web() {
  curl --silent --max-time 20 --cacert "$M/ca.crt" \
    --resolve app.example.com:443:127.0.0.1 --resolve login.example.com:443:127.0.0.1 "$@"
}
status() { web -o /dev/null -w '%{http_code}' --path-as-is "$@"; }
ids() { docker ps -aq --filter "label=com.docker.compose.project=$P"; }
netz_ids() { docker network ls -q --filter "label=com.docker.compose.project=$P"; }
dienst_id() { docker ps -aq --filter "label=com.docker.compose.project=$P" --filter "label=com.docker.compose.service=$1"; }

# Ersatz für docker: hält jeden Aufruf fest und verweigert Laden und Bauen.
mkdir "$W/bin-offline"
cat >"$W/bin-offline/docker" <<ENDE
#!/bin/sh
echo "\$*" >>"$W/docker-aufrufe"
for a in "\$@"; do
  case "\$a" in pull | build | buildx | login | search) echo "Netzwerkzugriff verweigert: \$a" >&2; echo "\$*" >>"$W/netzversuch"; exit 1 ;; esac
done
exec "$(command -v docker)" "\$@"
ENDE
chmod 700 "$W/bin-offline/docker"

start() { PATH="$W/bin-offline:$PATH" bash "$SKRIPT" start "$@" 2>&1; }

# ---------- Vorbereitung ----------
vorbereitung() {
  local aus code beginn=$SECONDS i
  aus=$(bash "$SKRIPT" setup 2>&1)
  code=$?
  DAUER_SETUP=$((SECONDS - beginn))
  gleich "REQ-050: setup bereitet alles für den Start vor" "$code" 0
  [ "$code" -eq 0 ] || { echo "$aus" | tail -n 30 | sed 's/^/    /'; return 1; }
  for i in $IMAGES; do wahr "REQ-050: setup hat $i gebaut" docker image inspect "$i"; done
  GEHEIMNIS=$(cat "$M/client-secret")
  ADMIN=$(cat "$M/admin-passwort")
  wahr "NFR-012: Geheimnisse liegen für die Prüfung vor" test "${#GEHEIMNIS}${#ADMIN}" = 6464
}

# ---------- Ohne Option nichts auslassen; Testmodus startet nie ----------
rechnerpruefung() {
  local aus
  printf '127.0.0.1 localhost\n' >"$W/hosts-leer"
  testmodus() {
    DEMO_TESTMODUS=1 DEMO_TEST_PLATTFORM=linux DEMO_TEST_HOSTS="$W/hosts-leer" DEMO_TEST_VERTRAUENSDATEI="$W/hosts-leer" \
      bash "$SKRIPT" start "$@" 2>&1
  }
  aus=$(testmodus)
  gleich "REQ-050: ohne Option wird die Rechnerprüfung nicht ausgelassen" "$?" 1
  enthaelt "REQ-050: ohne Option: Hosts-Eintrag geprüft" "$aus" "Hosts-Eintrag für app.example.com fehlt"
  enthaelt "REQ-050: ohne Option: Vertrauen geprüft" "$aus" "nicht als vertrauenswürdig"
  aus=$(testmodus --ohne-rechnerpruefung)
  gleich "REQ-050: Testmodus endet ohne Dienste" "$?" 3
  enthaelt "REQ-050: --ohne-rechnerpruefung warnt deutlich" "$aus" "WARNUNG"
  ohne_text "REQ-050: --ohne-rechnerpruefung lässt nur Hosts und Vertrauen aus" "$aus" "URSACHE"
  gleich "REQ-050: Testmodus startet nie Container" "$(ids)" ""
  bash "$SKRIPT" start --gibtesnicht >/dev/null 2>&1
  gleich "REQ-050: unbekannte Option ist ein falscher Aufruf" "$?" 2
}

# ---------- Ursachen dieser Aufgabe ----------
fehlendes_image() {
  local aus code i=devcafe-demo/eingang:lokal
  sichere_images || { fehlt "REQ-050: Images für die Prüfung sichern"; return 1; }
  docker image rm "$i" >/dev/null 2>&1
  aus=$(start --ohne-rechnerpruefung)
  code=$?
  gleich "REQ-050: fehlendes Image: Fehlerstatus" "$code" 1
  enthaelt "REQ-050: fehlendes Image: nennt das Image" "$aus" "$i"
  enthaelt "REQ-050: fehlendes Image: nennt die Abhilfe" "$aus" "demo/demo.sh setup"
  gleich "REQ-050: fehlendes Image: nichts gestartet" "$(ids)" ""
  falsch "REQ-050: fehlendes Image wird weder geladen noch gebaut" docker image inspect "$i"
  stelle_images_her
}

zeitueberschreitung() {
  local aus code
  aus=$(DEMO_START_ZEITLIMIT=4 start --ohne-rechnerpruefung)
  code=$?
  gleich "REQ-050: nicht bereit: Fehlerstatus" "$code" 1
  enthaelt "REQ-050: nicht bereit: nennt den Dienst" "$aus" "Dienst keycloak"
  enthaelt "REQ-050: nicht bereit: zeigt einen Logauszug" "$aus" "Logauszug"
  ohne_text "NFR-012: Logauszug ohne Client-Secret" "$aus" "$GEHEIMNIS"
  ohne_text "NFR-012: Logauszug ohne Admin-Passwort" "$aus" "$ADMIN"
  gleich "REQ-050: nicht bereit: Container aufgeräumt" "$(ids)" ""
  gleich "REQ-050: nicht bereit: Netze aufgeräumt" "$(netz_ids)" ""
  aus=$(DEMO_ACCESS_TOKEN_SEKUNDEN=viel start --ohne-rechnerpruefung)
  gleich "REQ-054: ungültige Laufzeit wird abgelehnt" "$?" 1
  enthaelt "REQ-054: ungültige Laufzeit: nennt die Variable" "$aus" "DEMO_ACCESS_TOKEN_SEKUNDEN"
}

# ---------- Abbruch während des Starts ----------
# Ersatz für docker: "compose up" ist ein langlaufender Prozess mit eigener PID, "compose down" merkt sich, ob er
# dabei noch lebt. Alles andere geht an Docker. Container entstehen keine.
up_beendet() { [ -s "$W/up-pid" ] && ! kill -0 "$(cat "$W/up-pid")" 2>/dev/null; }
beende_rest() {
  [ -s "$W/up-pid" ] && kill -KILL "$(cat "$W/up-pid")" 2>/dev/null
  rm -f "$W/up-pid" "$W/down-zu-frueh"
}
# Startet im Hintergrund in eigener Prozessgruppe und sendet das Signal, sobald "compose up" läuft.
brich_ab() { # Signal, gruppe|skript, VAR=WERT ...
  local sig=$1 ziel=$2 pid i=0
  shift 2
  beende_rest
  set -m
  env "$@" PATH="$W/bin-abbruch:$PATH" bash "$SKRIPT" start --ohne-rechnerpruefung >"$W/abbruch.log" 2>&1 &
  pid=$!
  set +m
  while [ ! -s "$W/up-pid" ] && kill -0 "$pid" 2>/dev/null && [ "$i" -lt 600 ]; do sleep 0.1; i=$((i + 1)); done
  # Strg+C trifft die ganze Gruppe; TERM und HUP hier nur das Skript, sonst träfen sie docker direkt.
  if [ "$ziel" = gruppe ]; then kill -"$sig" -- -"$pid" 2>/dev/null; else kill -"$sig" "$pid" 2>/dev/null; fi
  wait "$pid"
  ABBRUCH_STATUS=$?
}
mit_ersatz() { PATH="$W/bin-abbruch:$PATH" bash "$SKRIPT" start --ohne-rechnerpruefung 2>&1; }

abbruch() {
  local aus sig ziel
  mkdir "$W/bin-abbruch"
  cat >"$W/bin-abbruch/docker" <<ENDE
#!/bin/sh
art=""
if [ "\$1" = compose ]; then
  for a in "\$@"; do case "\$a" in up | down) art=\$a; break ;; esac; done
fi
case "\$art" in
  up) echo \$\$ >"$W/up-pid"; [ "\${TAUB:-}" = 1 ] && trap '' TERM; exec sleep 60 ;;
  down)
    [ -s "$W/up-pid" ] && kill -0 "\$(cat "$W/up-pid")" 2>/dev/null && : >"$W/down-zu-frueh"
    [ "\${DOWN_FEHLER:-}" = 1 ] && { echo "simulierter Fehler beim Entfernen" >&2; exit 1; }
    exit 0 ;;
esac
exec "$(command -v docker)" "\$@"
ENDE
  chmod 700 "$W/bin-abbruch/docker"

  beende_rest
  DEMO_START_ZEITLIMIT=3 mit_ersatz >/dev/null
  gleich "REQ-050: Zeitlimit: Fehlerstatus" "$?" 1
  wahr "REQ-050: Zeitlimit: docker compose up ist beendet" up_beendet
  falsch "REQ-050: Zeitlimit: down erst nach dem Ende von up" test -e "$W/down-zu-frueh"

  for sig in INT TERM HUP; do
    ziel=skript
    [ "$sig" = INT ] && ziel=gruppe
    brich_ab "$sig" "$ziel"
    gleich "REQ-050: Abbruch mit $sig: Status 130" "$ABBRUCH_STATUS" 130
    wahr "REQ-050: Abbruch mit $sig: docker compose up ist beendet" up_beendet
    falsch "REQ-050: Abbruch mit $sig: down erst nach dem Ende von up" test -e "$W/down-zu-frueh"
  done

  brich_ab TERM skript TAUB=1
  wahr "REQ-050: reagiert up nicht auf TERM, wird es hart beendet" up_beendet
  falsch "REQ-050: auch dann down erst nach dem Ende von up" test -e "$W/down-zu-frueh"

  brich_ab TERM skript DOWN_FEHLER=1
  aus=$(cat "$W/abbruch.log")
  enthaelt "REQ-050: Abbruch: gescheitertes down wird gemeldet" "$aus" "ließen sich nicht entfernen"
  enthaelt "REQ-050: Abbruch: gescheitertes down zeigt die Meldung" "$aus" "simulierter Fehler beim Entfernen"
  beende_rest
  aus=$(DOWN_FEHLER=1 DEMO_START_ZEITLIMIT=3 mit_ersatz)
  enthaelt "REQ-050: Zeitlimit: gescheitertes down wird gemeldet" "$aus" "ließen sich nicht entfernen"
  beende_rest
}

# ---------- Erneuern bei laufender Demo ----------
laufende_demo() {
  local aus vorher summe i=devcafe-demo/bff:lokal
  vorher=$(ids | sort)
  summe=$(cksum "$M"/*)
  bash "$SKRIPT" setup --neu >/dev/null 2>&1
  gleich "REQ-050: setup --neu bei laufender Demo wird abgelehnt" "$?" 1
  gleich "REQ-050: setup --neu bei laufender Demo ersetzt nichts" "$(cksum "$M"/*)" "$summe"
  sichere_images || { fehlt "REQ-050: Images für die Prüfung sichern"; return 1; }
  # Ein anderes Image unter demselben Namen: so, als hätte setup neu gebaut.
  docker tag devcafe-demo/bestell-api:lokal "$i"
  aus=$(start --ohne-rechnerpruefung)
  gleich "REQ-050: laufende Demo mit älteren Images: Fehlerstatus" "$?" 1
  enthaelt "REQ-050: ältere Images: nennt den Dienst" "$aus" "älteren Images: bff"
  enthaelt "REQ-050: ältere Images: nennt die Abhilfe" "$aus" "demo/demo.sh stop"
  gleich "REQ-050: ältere Images: nichts geändert" "$(ids | sort)" "$vorher"
  docker tag "$(sicherung "$i")" "$i"
  stelle_images_her
}

# ---------- Start ----------
erster_start() {
  local aus code beginn ereignisse
  : >"$W/docker-aufrufe"
  ereignisse=$(date +%s)
  beginn=$SECONDS
  aus=$(start --ohne-rechnerpruefung)
  code=$?
  DAUER_START=$((SECONDS - beginn))
  gleich "REQ-050: ein Befehl startet und meldet Bereitschaft" "$code" 0
  if [ "$code" -ne 0 ]; then echo "$aus" | tail -n 40 | sed 's/^/    /'; return 1; fi
  enthaelt "REQ-050: Bereitschaft wird gemeldet" "$aus" "Bereit nach"
  enthaelt "REQ-050: nennt, was noch fehlt" "$aus" "T-022"
  wahr "REQ-050: bereit in höchstens 120 s (NFR-009)" test "$DAUER_START" -le 120
  ohne_text "NFR-012: Ausgabe von start ohne Client-Secret" "$aus" "$GEHEIMNIS"
  ohne_text "NFR-012: Ausgabe von start ohne Admin-Passwort" "$aus" "$ADMIN"
  falsch "REQ-050: Start ohne Netzwerk: kein Laden und kein Bauen versucht" test -e "$W/netzversuch"
  wahr "REQ-050: Start ohne Netzwerk: up mit --pull never --no-build" \
    grep -qE 'compose .* up .*--pull never .*--no-build' "$W/docker-aufrufe"
  gleich "REQ-050: Start ohne Netzwerk: Docker hat kein Image geladen" \
    "$(docker events --since "$ereignisse" --until "$(($(date +%s) + 1))" --filter type=image --filter event=pull --format x)" ""
}

erneuter_start() {
  local aus code vorher
  vorher=$(ids | sort)
  aus=$(start --ohne-rechnerpruefung)
  code=$?
  gleich "REQ-050: Start bei laufender Demo gelingt" "$code" 0
  enthaelt "REQ-050: Start bei laufender Demo: sagt, dass sie läuft" "$aus" "läuft bereits"
  ohne_text "REQ-050: eigener Port gilt nicht als belegt" "$aus" "belegt"
  gleich "REQ-050: Start bei laufender Demo ändert nichts" "$(ids | sort)" "$vorher"
  aus=$(DEMO_ACCESS_TOKEN_SEKUNDEN=90 start --ohne-rechnerpruefung)
  gleich "REQ-054: neuer Wert bei laufender Demo: Fehlerstatus" "$?" 1
  enthaelt "REQ-054: neuer Wert bei laufender Demo: verlangt Neustart" "$aus" "demo/demo.sh stop"
}

# ---------- Netz, Ports, Härtung ----------
# Anfrage aus einem eigenen Container im Anwendungsnetz (dort laufen BFF und Bestell-API).
imnetz() {
  docker run --rm --network "${P}_anwendung" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --mount "type=bind,src=$M/ca.crt,dst=/ca.crt,readonly" --entrypoint curl "$NGINX" \
    --silent --show-error --max-time 10 "$@"
}

netze() {
  local k n ports
  k=$(dienst_id keycloak)
  gleich "NFR-014: genau vier Dienste" "$(ids | wc -l | tr -d ' ')" 4
  ports=$(docker inspect -f '{{range $p, $b := .NetworkSettings.Ports}}{{range $b}}{{.HostIp}}:{{.HostPort}}->{{$p}} {{end}}{{end}}' $(ids) | tr -d '\n' | sed 's/ *$//')
  gleich "NFR-014: veröffentlicht ist nur 127.0.0.1:443" "$ports" "127.0.0.1:443->443/tcp"
  gleich "NFR-014: kein Dienst nutzt das Netz des Rechners" "$(docker inspect -f '{{.HostConfig.NetworkMode}}' $(ids) | grep -cx host)" 0
  for n in $(docker inspect -f '{{range $n, $v := .NetworkSettings.Networks}}{{$n}} {{end}}' "$k"); do
    gleich "NFR-014: Keycloak hängt nur an internen Netzen (${n#"$P"_})" "$(docker network inspect -f '{{.Internal}}' "$n")" true
  done
  falsch "REQ-050: Keycloak erreicht kein Netzwerk außerhalb" docker exec "$k" bash -c 'exec 3<>/dev/tcp/1.1.1.1/443'
  gleich "REQ-050: Aussteller aus einem Container ist genau der öffentliche" \
    "$(imnetz --cacert /ca.crt "$ISSUER/.well-known/openid-configuration" | helfer json issuer)" "$ISSUER"
  falsch "NFR-014: Keycloak ist im Anwendungsnetz nicht direkt erreichbar" imnetz http://keycloak:8080/
}

haertung() {
  local c n summe=0 m
  for c in $(ids); do
    n=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c")
    case "$(docker info -f '{{.SecurityOptions}}')" in
      *rootless*) ok "NFR-014: $n läuft ohne Root-Rechte auf dem Rechner (rootless Docker)" ;;
      *) falsch "NFR-014: $n läuft nicht als root" sh -c "docker inspect -f '{{.Config.User}}' $c | grep -qE '^(0|root)?(:.*)?\$'" ;;
    esac
    gleich "NFR-014: $n: nur lesbar, ohne Rechte, ohne Privilegien, ohne Neustartschleife" \
      "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}} {{.HostConfig.CapAdd}} {{.HostConfig.Privileged}} {{.HostConfig.RestartPolicy.Name}}' "$c")" \
      "true [ALL] [] false no"
    enthaelt "NFR-014: $n: no-new-privileges" "$(docker inspect -f '{{.HostConfig.SecurityOpt}}' "$c")" "no-new-privileges"
    gleich "NFR-014: $n: eingebundene Dateien nur lesend" "$(docker inspect -f '{{range .Mounts}}{{if eq .Type "bind"}}{{.RW}} {{end}}{{end}}' "$c" | grep -c true)" 0
    gleich "REQ-050: $n ist gesund und nie neu gestartet" "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}}' "$c")" "healthy 0"
    m=$(docker inspect -f '{{.HostConfig.Memory}}' "$c")
    wahr "NFR-010: $n hat eine Speichergrenze" test "$m" -gt 0
    summe=$((summe + m))
  done
  # Alle vier Dienste, auch die beiden Java-Dienste, bleiben deutlich unter den 4 GB aus NFR-010.
  wahr "NFR-010: Summe der Grenzen höchstens 2 GB" test "$summe" -le $((2048 * 1024 * 1024))
}

speicher() {
  local c zeilen gesamt
  zeilen=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
  gleich "NFR-010: Verbrauch für jeden Dienst messbar" "$(echo "$zeilen" | grep -c .)" 4
  gesamt=$(echo "$zeilen" | awk '{ w = $2; f = 0; if (w ~ /GiB/) f = 1024; else if (w ~ /MiB/) f = 1; else if (w ~ /KiB/) f = 1 / 1024
    if (f == 0) { print 0; fehler = 1; exit } sub(/[A-Za-z]+$/, "", w); s += w * f } END { if (!fehler) printf "%d", s + 0.5 }')
  MESSUNG=$(echo "$zeilen" | sed "s/^$P-/  /")
  MESSUNG="$MESSUNG
  gesamt ${gesamt} MiB"
  for c in $(ids); do
    MESSUNG="$MESSUNG
  Spitze $(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c"): $(($(docker exec "$c" cat /sys/fs/cgroup/memory.peak) / 1048576)) MiB"
  done
  wahr "NFR-010: Verbrauch zusammen höchstens 4 GB" test "$gesamt" -gt 0 -a "$gesamt" -le 4096
}

# ---------- Eingang ----------
eingang() {
  local kopf p aus
  kopf=$(web -D - -o /dev/null "https://app.example.com/")
  enthaelt "NFR-014: app.example.com liefert die Testseite" "$kopf" " 200"
  for p in "Strict-Transport-Security:" "X-Content-Type-Options: nosniff" "Referrer-Policy:" "Content-Security-Policy: default-src 'none'" "Cache-Control: no-store"; do
    enthaelt "NFR-014: app.example.com sendet ${p%%:*}" "$kopf" "$p"
  done
  kopf=$(web -D - -o /dev/null "$ISSUER/.well-known/openid-configuration")
  for p in "Strict-Transport-Security:" "X-Content-Type-Options: nosniff" "Referrer-Policy:"; do
    enthaelt "NFR-014: login.example.com sendet ${p%%:*}" "$kopf" "$p"
  done
  gleich "NFR-014: HSTS genau einmal" "$(echo "$kopf" | grep -ci '^strict-transport-security')" 1
  # SECLEVEL=0, damit der Client das alte Protokoll wirklich anbietet und der Server ablehnen muss.
  aus=$(web -S --tlsv1.1 --tls-max 1.1 --ciphers 'DEFAULT@SECLEVEL=0' "https://app.example.com/" 2>&1)
  enthaelt "NFR-014: TLS 1.1 lehnt der Server ab" "$aus" "alert protocol version"
  gleich "NFR-014: TLS 1.2 geht" "$(status --tlsv1.2 --tls-max 1.2 https://app.example.com/)" 200
  gleich "NFR-014: TLS 1.3 geht" "$(status --tlsv1.3 https://app.example.com/)" 200
  falsch "NFR-014: ohne bekannten Namen kein TLS" curl --silent --max-time 10 --cacert "$M/ca.crt" https://127.0.0.1/
  gleich "NFR-014: gefälschte Weiterleitungs-Header ändern den Aussteller nicht" \
    "$(web -H 'X-Forwarded-Host: boese.example' -H 'X-Forwarded-Proto: http' -H 'Forwarded: host=boese.example' \
      "$ISSUER/.well-known/openid-configuration" | helfer json issuer)" "$ISSUER"
  gleich "REQ-050: Aussteller vom Rechner aus ist genau der öffentliche" \
    "$(web "$ISSUER/.well-known/openid-configuration" | helfer json issuer)" "$ISSUER"
}

verwaltung_gesperrt() {
  local p offen=""
  for p in /admin /admin/ /admin/master/console/ /admin/realms /admin/serverinfo /ADMIN/ //admin/ /%61dmin/ /admin%2Fmaster%2Fconsole%2F \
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
    case "$(status "https://login.example.com$p")" in 404) ;; *) offen="$offen $p" ;; esac
  done
  gleich "NFR-014: Verwaltung, andere Realms und Management sind über den Eingang nicht erreichbar, auch kodiert" "$offen" ""
  gleich "NFR-014: Verwaltung auch über app.example.com nicht erreichbar" "$(status https://app.example.com/admin/)" 404
}

# ---------- Login ----------
pkce() { # Verzeichnis: verifier und challenge
  node -e 'const c=require("node:crypto"),f=require("node:fs");const v=c.randomBytes(32).toString("base64url");
    f.writeFileSync(process.argv[1]+"/verifier",v,{mode:0o600});
    f.writeFileSync(process.argv[1]+"/challenge",c.createHash("sha256").update(v).digest("base64url"))' "$1"
}

# Autorisierungsanfrage; gibt "Status Weiterleitungsziel" aus, die Seite landet in der Datei.
autorisiere() { # Zieldatei, Cookie-Datei, Parameter ...
  local ziel=$1 jar=$2 p
  local args=()
  shift 2
  for p in "$@"; do args+=(--data-urlencode "$p"); done
  web -G "${args[@]}" -c "$jar" -b "$jar" -o "$ziel" -w '%{http_code} %{redirect_url}' "$OIDC/auth"
}
anfrage() { # Zieldatei, Cookie-Datei, zusätzliche Parameter ...
  autorisiere "$1" "$2" response_type=code "client_id=$CLIENT" "redirect_uri=$RUECKGABE" scope=openid state=pruefung "${@:3}"
}

autorisierung() {
  local d=$W/auth aus u art abgelehnt c
  mkdir "$d"
  pkce "$d"
  c="code_challenge=$(cat "$d/challenge")"
  aus=$(anfrage "$d/seite" "$d/jar")
  enthaelt "REQ-050: ohne PKCE abgelehnt" "$aus" "$RUECKGABE?error=invalid_request"
  aus=$(anfrage "$d/seite" "$d/jar" "$c" code_challenge_method=plain)
  enthaelt "REQ-050: PKCE-Methode plain abgelehnt" "$aus" "$RUECKGABE?error=invalid_request"
  abgelehnt=""
  for u in "$RUECKGABE/" "$RUECKGABE?x=1" "${RUECKGABE}x" http://app.example.com/bff/callback \
    https://app.example.com.evil.example/bff/callback https://app.example.com/bff/CALLBACK https://app.example.com/ \
    https://login.example.com/bff/callback; do
    aus=$(autorisiere "$d/seite" "$d/jar" response_type=code "client_id=$CLIENT" "redirect_uri=$u" scope=openid "$c" code_challenge_method=S256)
    [ "${aus% }" = 400 ] || abgelehnt="$abgelehnt $u"
  done
  gleich "NFR-014: abweichende und ähnliche Rückgabeadressen abgelehnt, ohne Weiterleitung" "$abgelehnt" ""
  for art in token id_token "code id_token"; do
    aus=$(autorisiere "$d/seite" "$d/jar" "response_type=$art" "client_id=$CLIENT" "redirect_uri=$RUECKGABE" scope=openid nonce=n "$c" code_challenge_method=S256)
    case "$aus" in
      *access_token=* | *id_token=*) fehlt "NFR-014: kein impliziter Ablauf ($art)" "Token in der Antwort" ;;
      *error=* | "400 ") ok "NFR-014: kein impliziter Ablauf ($art)" ;;
      *) fehlt "NFR-014: kein impliziter Ablauf ($art)" "Status ${aus%% *}" ;;
    esac
  done
  aus=$(anfrage "$d/seite" "$d/jar" "$c" code_challenge_method=S256)
  gleich "REQ-050: gültige Anfrage zeigt die Anmeldeseite" "${aus% }" 200
  wahr "REQ-050: Anmeldeseite hat das Formular" grep -q 'name="password"' "$d/seite"
  u=$(sed -n 's/.*href="\(\/resources\/[^"]*\.css\)".*/\1/p' "$d/seite" | head -n 1)
  gleich "REQ-050: Gestaltung der Anmeldeseite wird ausgeliefert" "$(status "https://login.example.com${u:-/fehlt}")" 200
}

# Anmeldung per Formular. Legt code, verifier und Cookies im Verzeichnis ab.
anmelden() { # Verzeichnis
  local d=$1 aus ziel
  [ -d "$d" ] || mkdir "$d"
  pkce "$d"
  anfrage "$d/seite" "$d/jar" "code_challenge=$(cat "$d/challenge")" code_challenge_method=S256 >/dev/null
  ziel=$(helfer formular <"$d/seite")
  [ -n "$ziel" ] || return 1
  printf 'url = "%s"\n' "$ziel" >"$d/ziel"
  aus=$(web -K "$d/ziel" -c "$d/jar" -b "$d/jar" -o "$d/nach" -w '%{redirect_url}' \
    --data-urlencode "username=$BENUTZER" --data-urlencode "password=$PASSWORT")
  case "$aus" in "$RUECKGABE?"*) ;; *) return 1 ;; esac
  case "$aus" in *state=pruefung*) ;; *) return 1 ;; esac
  printf '%s' "$aus" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' | tr -d '\n' >"$d/code"
  [ -s "$d/code" ]
}

# Token-Endpunkt mit Client-Nachweis; Geheimnisse nur aus Dateien. Gibt den Status aus, Antwort in Datei.
token_anfrage() { # Antwortdatei, Parameter für curl ...
  local ziel=$1
  shift
  web -o "$ziel" -w '%{http_code}' --data-urlencode "client_id=$CLIENT" --data-urlencode "client_secret@$M/client-secret" "$@" "$OIDC/token"
}
einloesen() { # Verzeichnis, Verifier-Datei
  token_anfrage "$1/antwort" --data-urlencode grant_type=authorization_code --data-urlencode "code@$1/code" \
    --data-urlencode "redirect_uri=$RUECKGABE" --data-urlencode "code_verifier@$2"
}
erneuern() { # Refresh-Token-Datei, Antwortdatei
  token_anfrage "$2" --data-urlencode grant_type=refresh_token --data-urlencode "refresh_token@$1"
}
fehlercode() { helfer json error <"$1"; }
abmeldeadresse() { # kodierte Rückkehradresse, ID-Token-Datei
  printf 'url = "%s/logout?post_logout_redirect_uri=%s&id_token_hint=' "$OIDC" "$1"
  cat "$2"
  printf '"\n'
}

ablauf() {
  local d=$W/login e=$W/login2 aus code
  wahr "REQ-050: Anmeldung mit Formular liefert einen Code an die exakte Adresse" anmelden "$d"
  gleich "REQ-050: Code mit PKCE eingelöst" "$(einloesen "$d" "$d/verifier")" 200
  gleich "REQ-050: Access, Refresh und ID Token vorhanden" "$(helfer ablegen "$d" access_token refresh_token id_token <"$d/antwort")" ""
  gleich "REQ-054: Access Token läuft standardmäßig 60 s" "$(helfer laufzeit <"$d/access_token")" 60
  # Keycloak rechnet hier Ablauf minus jetzt: Über eine Sekundengrenze hinweg sind es 59. Exakt prüft die Zeile davor.
  aus=$(helfer json expires_in <"$d/antwort")
  wahr "REQ-054: expires_in ist 60 (oder 59 durch Rundung)" test "$aus" = 60 -o "$aus" = 59
  gleich "NFR-014: Empfänger des Access Token ist genau die Bestell-API" "$(helfer anspruch aud <"$d/access_token")" "bestell-api"
  gleich "REQ-050: Aussteller im Access Token" "$(helfer anspruch iss <"$d/access_token")" "$ISSUER"
  gleich "REQ-050: ID Token ist für das BFF" "$(helfer anspruch aud <"$d/id_token")" "$CLIENT"
  gleich "REQ-050: Anzeigename im ID Token" "$(helfer anspruch name <"$d/id_token")" "Anna Beispiel"
  wahr "REQ-050: Sitzung beim Identity Server gilt mindestens 8 h" test "$(helfer json refresh_expires_in <"$d/antwort")" -ge 28800

  # Rotation: jedes Refresh Token gilt nur einmal.
  gleich "REQ-050: Refresh gelingt" "$(erneuern "$d/refresh_token" "$d/antwort2")" 200
  mkdir "$d/neu"
  helfer ablegen "$d/neu" access_token refresh_token <"$d/antwort2" >/dev/null
  falsch "REQ-050: Refresh Token wird gewechselt" cmp -s "$d/refresh_token" "$d/neu/refresh_token"

  # Logout mit id_token_hint: zurück an genau die registrierte Adresse.
  abmeldeadresse https%3A%2F%2Fapp.example.com%2Fweg "$d/id_token" >"$d/falsch"
  aus=$(web -K "$d/falsch" -b "$d/jar" -o /dev/null -w '%{http_code} %{redirect_url}')
  gleich "REQ-050: Logout an fremde Adresse abgelehnt" "$aus" "400 "
  abmeldeadresse https%3A%2F%2Fapp.example.com%2F "$d/id_token" >"$d/abmelden"
  aus=$(web -K "$d/abmelden" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}')
  gleich "REQ-050: Logout kehrt an die exakte Adresse zurück" "$aus" "$ABMELDEZIEL"
  gleich "REQ-050: Refresh nach Logout abgelehnt" "$(erneuern "$d/neu/refresh_token" "$d/antwort3")" 400
  aus=$(anfrage "$d/seite" "$d/jar" "code_challenge=$(cat "$d/challenge")" code_challenge_method=S256)
  gleich "REQ-050: nach Logout verlangt der Login wieder Zugangsdaten" "${aus% }" 200

  wahr "REQ-050: zweite Anmeldung" anmelden "$e"
  code=$(einloesen "$e" "$d/verifier")
  gleich "REQ-050: Code ohne passenden Verifier abgelehnt" "$code" 400

  # Wiederverwendung: Ein altes Refresh Token beendet die Sitzung samt neuem Token.
  wahr "REQ-050: dritte Anmeldung" anmelden "$W/login3"
  e=$W/login3
  einloesen "$e" "$e/verifier" >/dev/null
  helfer ablegen "$e" refresh_token <"$e/antwort" >/dev/null
  gleich "REQ-050: erster Refresh" "$(erneuern "$e/refresh_token" "$e/antwort2")" 200
  mkdir "$e/neu"
  helfer ablegen "$e/neu" refresh_token <"$e/antwort2" >/dev/null
  gleich "REQ-050: altes Refresh Token wird abgelehnt" "$(erneuern "$e/refresh_token" "$e/antwort3") $(fehlercode "$e/antwort3")" "400 invalid_grant"
  gleich "REQ-050: nach Wiederverwendung gilt auch das neue nicht mehr" "$(erneuern "$e/neu/refresh_token" "$e/antwort4") $(fehlercode "$e/antwort4")" "400 invalid_grant"

  # Kein anderer Weg zu einem Token.
  code=$(token_anfrage "$d/direkt" -d grant_type=password -d "username=$BENUTZER" -d "password=$PASSWORT")
  gleich "NFR-014: Direct Grant abgelehnt" "$code $(fehlercode "$d/direkt")" "400 unauthorized_client"
  code=$(token_anfrage "$d/dienst" -d grant_type=client_credentials)
  falsch "NFR-014: kein Service Account" test "$code" = 200
  code=$(web -o "$d/cli" -w '%{http_code}' -d grant_type=password -d client_id=admin-cli -d "username=$BENUTZER" -d "password=$PASSWORT" "$OIDC/token")
  falsch "NFR-014: auch admin-cli gibt kein Token aus" test "$code" = 200
  code=$(web -o "$d/ohne" -w '%{http_code}' -d grant_type=client_credentials -d "client_id=$CLIENT" "$OIDC/token")
  falsch "NFR-014: Client ohne Secret abgelehnt" test "$code" = 200
}

# ---------- Geheimnisse ----------
geheimnisse() {
  local aus name wert
  docker inspect $(ids) >"$W/inspect" 2>&1
  docker image inspect $IMAGES >>"$W/inspect" 2>&1
  for name in $IMAGES; do docker history --no-trunc "$name" >>"$W/inspect" 2>&1; done
  DEMO_MATERIAL=$M docker compose -f "$DEMO/compose.yaml" config >"$W/config" 2>&1
  : >"$W/logs"
  : >"$W/prozesse"
  for name in $(ids); do
    docker logs "$name" >>"$W/logs" 2>&1
    docker top "$name" -eo pid,args >>"$W/prozesse" 2>&1
  done
  for name in inspect config logs prozesse; do
    wahr "NFR-012: $name lässt sich prüfen" test -s "$W/$name"
    aus=""
    for wert in "$GEHEIMNIS" "$ADMIN" "$(cat "$W/login/access_token")" "$(cat "$W/login/refresh_token")" "$(cat "$W/login/code")" "$PASSWORT"; do
      if [ -z "$wert" ]; then aus="Vergleichswert fehlt"; elif grep -qF -- "$wert" "$W/$name"; then aus=gefunden; fi
    done
    gleich "NFR-012: keine Geheimnisse, Tokens oder Passwörter in $name" "$aus" ""
  done
  falsch "NFR-012: kein privater Schlüssel in inspect" grep -q "PRIVATE KEY" "$W/inspect"
}

# ---------- Neustart ----------
verwalte() { # kcadm im Keycloak-Container; das Passwort nur aus der eingebundenen Datei
  docker exec "$(dienst_id keycloak)" bash -c 'export KC_CLI_PASSWORD=$(</run/secrets/admin_passwort)
    /opt/keycloak/bin/kcadm.sh config credentials --config /tmp/kcadm.config --server http://localhost:8080 --realm master \
      --user demo-admin >/dev/null 2>&1 && /opt/keycloak/bin/kcadm.sh "$@" --config /tmp/kcadm.config' kcadm "$@" 2>/dev/null
}
benutzerfeld() { verwalte get users -r devcafe -q "username=$BENUTZER" | helfer json "0.$1"; }

neustart() {
  local d=$W/neu1 n=$W/neu2 aus code id
  id=$(benutzerfeld id)
  wahr "REQ-050: Zustand ändern (Vorname)" verwalte update "users/$id" -r devcafe -s firstName=Geaendert
  gleich "REQ-050: Änderung ist wirksam" "$(benutzerfeld firstName)" "Geaendert"
  anmelden "$d" && einloesen "$d" "$d/verifier" >/dev/null && helfer ablegen "$d" refresh_token <"$d/antwort" >/dev/null
  wahr "REQ-050: offene Sitzung vor dem Neustart" test -s "$d/refresh_token"

  bash "$SKRIPT" stop >/dev/null 2>&1
  gleich "REQ-050: stop gelingt" "$?" 0
  gleich "REQ-050: stop entfernt die Container" "$(ids)" ""
  aus=$(DEMO_ACCESS_TOKEN_SEKUNDEN=90 start --ohne-rechnerpruefung)
  code=$?
  gleich "REQ-054: Neustart mit anderem Wert, ohne Änderung am Code" "$code" 0
  [ "$code" -eq 0 ] || { echo "$aus" | tail -n 40 | sed 's/^/    /'; return 1; }
  gleich "REQ-050: nach dem Neustart wieder der Ausgangszustand" "$(benutzerfeld firstName)" "Anna"
  gleich "REQ-050: nach dem Neustart gilt keine alte Sitzung" "$(erneuern "$d/refresh_token" "$d/antwort2")" 400
  anmelden "$n" && einloesen "$n" "$n/verifier" >/dev/null && helfer ablegen "$n" access_token <"$n/antwort" >/dev/null
  gleich "REQ-054: der geänderte Wert gilt" "$(helfer laufzeit <"$n/access_token" 2>/dev/null)" 90
}

# ---------- Entfernen ----------
entfernen() {
  local i
  sichere_images || { fehlt "REQ-050: Images für die Prüfung sichern"; return 1; }
  bash "$SKRIPT" remove >/dev/null 2>&1
  gleich "REQ-050: remove gelingt auch bei laufender Demo" "$?" 0
  gleich "REQ-050: remove entfernt die Container" "$(ids)" ""
  gleich "REQ-050: remove entfernt die Netze" "$(netz_ids)" ""
  for i in $IMAGES; do falsch "REQ-050: remove entfernt $i" docker image inspect "$i"; done
  falsch "NFR-012: remove löscht das Material" test -e "$DEMO_LOKAL_VERZEICHNIS"
  stelle_images_her
}

BEGINN=$SECONDS
DAUER_START=0
MESSUNG=""
wahr "REQ-050: demo.sh ist gültige Shell" bash -n "$SKRIPT"
if vorbereitung; then
  rechnerpruefung
  fehlendes_image
  zeitueberschreitung
  abbruch
  if erster_start; then
    erneuter_start
    laufende_demo
    netze
    haertung
    eingang
    verwaltung_gesperrt
    autorisierung
    ablauf
    speicher
    geheimnisse
    neustart
    entfernen
  fi
fi

echo
echo "Dauer setup: ${DAUER_SETUP:-?}s, Start bis bereit: ${DAUER_START}s, gesamt: $((SECONDS - BEGINN))s"
[ -n "$MESSUNG" ] && printf 'Arbeitsspeicher:\n%s\n' "$MESSUNG"
echo "$BESTANDEN bestanden, $GESCHEITERT fehlgeschlagen, erwartet $ERWARTET"
if [ "$GESCHEITERT" -ne 0 ] || [ "$BESTANDEN" -ne "$ERWARTET" ]; then
  echo "Prüfung FEHLGESCHLAGEN."
  exit 1
fi
echo "Alle Prüfungen bestanden."
