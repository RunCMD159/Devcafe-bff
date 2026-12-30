#!/usr/bin/env bash
# Messung der Aufgabe T-023: Startzeit, Arbeitsspeicher und Antwortzeit des Durchstichs über echtes HTTPS
# (NFR-009, NFR-010).
#
# Braucht Docker, curl und Node, aber keine Hosts-Einträge, kein Vertrauen im Rechner und keine Administratorrechte.
# Eigenes Material, eigener Compose-Projektname; demo/.lokal/material bleibt unberührt. Läuft bereits eine Demo,
# bricht die Messung ab. Keine Ausgabe nennt Tokens, Codes, Cookies, Passwörter, Rechner- oder Benutzernamen.
#
# Grenze: Einen Refresh gibt es noch nicht (T-031). Den Refresh-Teil von NFR-009 misst dieses Skript NICHT.
set -u
umask 077

HIER=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HIER/.." && pwd)
SKRIPT=$DEMO/demo.sh
HELFER=$HIER/oidc.mjs
ERWARTET=15     # Anzahl der Prüfungen: eine abgebrochene Messung darf nicht grün werden.
GRENZE_START=120 # Sekunden (NFR-009)
GRENZE_ANTWORT=1 # Sekunde (NFR-009)
GRENZE_MIB=4096  # NFR-010
PROBEN=10        # Aufrufe je Anmeldung
ISSUER=https://login.example.com/realms/devcafe
APP=https://app.example.com
RUECKGABE=$APP/bff/callback

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "FEHLER: $p fehlt; die Messung überspringt nichts."; exit 1; }
done
docker compose version >/dev/null 2>&1 || { echo "FEHLER: Docker Compose fehlt."; exit 1; }
if [ -n "$(docker ps -aq --filter label=com.docker.compose.project=devcafe-demo)" ]; then
  echo "FEHLER: Es läuft bereits eine Demo (oder Reste davon). Erst mit demo/demo.sh stop beenden."
  exit 1
fi
if (exec 3<>/dev/tcp/127.0.0.1/443) 2>/dev/null; then
  echo "FEHLER: Port 443 auf 127.0.0.1 ist belegt. Läuft noch eine Demo oder ein anderes Programm?"
  exit 1
fi

cd "$DEMO/.." || exit 1
[ -d demo/.lokal ] || mkdir -m 700 demo/.lokal || exit 1
rm -rf demo/.lokal/pruefung-messung
mkdir demo/.lokal/pruefung-messung || exit 1
W=$DEMO/.lokal/pruefung-messung
export COMPOSE_PROJECT_NAME=devcafe-messung-$$
export DEMO_LOKAL_VERZEICHNIS=$W/lokal
unset DEMO_START_ZEITLIMIT DEMO_TESTMODUS
# Länger als der Standard (60 s): Ohne Refresh liefe das Token sonst während der Messung ab.
export DEMO_ACCESS_TOKEN_SEKUNDEN=300
M=$DEMO_LOKAL_VERZEICHNIS/material
P=$COMPOSE_PROJECT_NAME

aufraeumen() {
  local rest
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  cd "$DEMO/.." && rm -rf demo/.lokal/pruefung-messung
  rmdir demo/.lokal 2>/dev/null
}
trap aufraeumen EXIT
trap 'exit 130' INT TERM

BESTANDEN=0
GESCHEITERT=0
ok() { echo "OK $1"; BESTANDEN=$((BESTANDEN + 1)); }
fehlt() { echo "FEHLER $1${2:+: $2}"; GESCHEITERT=$((GESCHEITERT + 1)); }
gleich() { if [ "$2" = "$3" ]; then ok "$1"; else fehlt "$1" "erwartet '$3', erhalten '$2'"; fi; }
wahr() { local name=$1; shift; if "$@" >/dev/null 2>&1; then ok "$name"; else fehlt "$name"; fi; }

# Jede Anfrage prüft das Zertifikat gegen die erzeugte Zertifizierungsstelle; nie -k.
web() {
  curl --silent --max-time 20 --cacert "$M/ca.crt" \
    --resolve app.example.com:443:127.0.0.1 --resolve login.example.com:443:127.0.0.1 "$@"
}
ids() { docker ps -aq --filter "label=com.docker.compose.project=$P"; }
kopf() { grep -i "^$2:" "$1" | tr -d '\r' | sed 's/^[^:]*: *//'; }
jetzt_ms() { node -e 'process.stdout.write(String(Date.now()))'; }

# ---------- Rechner ----------
rechner() {
  local system ram
  if command -v sw_vers >/dev/null 2>&1; then
    system="macOS $(sw_vers -productVersion)"
    ram=$(($(sysctl -n hw.memsize) / 1048576))
  else
    system=$(. /etc/os-release 2>/dev/null && printf '%s' "${PRETTY_NAME:-Linux}")
    grep -qi microsoft /proc/version 2>/dev/null && system="$system in WSL2"
    ram=$(awk '/^MemTotal:/ { printf "%d", $2 / 1024 }' /proc/meminfo)
  fi
  echo "Rechner: $(getconf _NPROCESSORS_ONLN) CPU-Kerne ($(uname -m)), $ram MiB Arbeitsspeicher, $system, Kernel $(uname -r)"
  echo "Docker: Engine $(docker version --format '{{.Server.Version}}'), Compose $(docker compose version --short)," \
    "für Container verfügbar $(($(docker info --format '{{.MemTotal}}') / 1048576)) MiB"
  echo "Datum: $(date +%Y-%m-%d)"
}

# ---------- Speicher ----------
# Momentanwert aller Dienste laut docker stats. Setzt STAND (Zeilen) und STAND_MIB (Summe, 0 bei Lesefehler).
speicher() {
  local zeilen
  zeilen=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
  STAND_MIB=$(echo "$zeilen" | awk '{ w = $2; f = 0; if (w ~ /GiB/) f = 1024; else if (w ~ /MiB/) f = 1; else if (w ~ /KiB/) f = 1 / 1024
    if (f == 0) { print 0; fehler = 1; exit } sub(/[A-Za-z]+$/, "", w); s += w * f } END { if (!fehler) printf "%d", s + 0.5 }')
  STAND=$(echo "$zeilen" | awk -v p="$P-" '{ sub("^" p, ""); sub(/-[0-9]+$/, "", $1); printf "    %-12s %s\n", $1, $2 }' | sort)
}
# Höchstwert je Dienst seit seinem Start laut cgroup (einschließlich Dateicache). Setzt SPITZEN, SPITZE_MIB, SPITZE_ANZAHL.
spitzen() {
  local c dienst wert
  SPITZEN=""
  SPITZE_MIB=0
  SPITZE_ANZAHL=0
  for c in $(ids); do
    dienst=$(docker inspect -f '{{index .Config.Labels "com.docker.compose.service"}}' "$c")
    wert=$(docker exec "$c" cat /sys/fs/cgroup/memory.peak 2>/dev/null)
    case "$wert" in "" | *[!0-9]*) continue ;; esac
    wert=$((wert / 1048576))
    SPITZEN="$SPITZEN$(printf '    %-12s %s MiB' "$dienst" "$wert")
"
    SPITZE_MIB=$((SPITZE_MIB + wert))
    SPITZE_ANZAHL=$((SPITZE_ANZAHL + 1))
  done
}
in_grenze() { [ "$1" -gt 0 ] && [ "$1" -le "$GRENZE_MIB" ]; }

# ---------- Login als Browser ohne SameSite ----------
anmelden() { # Verzeichnis, Benutzer, Passwort (erfunden und dokumentiert, demo/keycloak/README.md)
  local d=$1 ziel aus
  mkdir "$d"
  web -D "$d/kopf1" -o /dev/null -c "$d/jar" -b "$d/jar" $APP/bff/login
  printf 'url = "%s"\n' "$(kopf "$d/kopf1" location)" >"$d/auth"
  web -K "$d/auth" -c "$d/jar" -b "$d/jar" -o "$d/formular"
  ziel=$(node "$HELFER" formular <"$d/formular")
  [ -n "$ziel" ] || return 1
  printf 'url = "%s"\n' "$ziel" >"$d/ziel"
  aus=$(web -K "$d/ziel" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$2" --data-urlencode "password=$3")
  case "$aus" in "$RUECKGABE?"*) ;; *) return 1 ;; esac
  printf 'url = "%s"\n' "$aus" >"$d/callback"
  [ "$(web -K "$d/callback" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{http_code}')" = 303 ]
}
lade_bestellungen() { # Verzeichnis: PROBEN Aufrufe; Zeiten in $W/zeiten, Fehlschläge in $W/fehlaufrufe
  local i aus
  for i in $(seq 1 $PROBEN); do
    aus=$(web -b "$1/jar" -H 'X-CSRF: 1' -o "$W/antwort" -w '%{http_code} %{time_total}' $APP/api/bestellungen)
    if [ "${aus%% *}" = 200 ] && grep -q '"nummer":' "$W/antwort"; then
      echo "${aus##* }" >>"$W/zeiten"
    else
      echo "${aus%% *}" >>"$W/fehlaufrufe"
    fi
  done
}

# ---------- Ablauf ----------
DAUER_START_MS=0
messen() {
  local aus code beginn d n=0 wer werte

  aus=$(bash "$SKRIPT" setup 2>&1)
  code=$?
  gleich "Vorbereitung: setup erzeugt Material und Images" "$code" 0
  [ "$code" -eq 0 ] || { echo "$aus" | tail -n 30 | sed 's/^/    /'; return 1; }

  beginn=$(jetzt_ms)
  aus=$(bash "$SKRIPT" start --ohne-rechnerpruefung 2>&1)
  code=$?
  DAUER_START_MS=$(($(jetzt_ms) - beginn))
  gleich "NFR-009: start meldet bereit" "$code" 0
  [ "$code" -eq 0 ] || { echo "$aus" | tail -n 40 | sed 's/^/    /'; return 1; }
  wahr "NFR-009: bereit in höchstens $GRENZE_START s" test "$DAUER_START_MS" -le $((GRENZE_START * 1000))
  gleich "Bereit: Discovery über den Eingang antwortet" \
    "$(web -o /dev/null -w '%{http_code}' "$ISSUER/.well-known/openid-configuration")" 200

  speicher
  LEERLAUF=$STAND
  LEERLAUF_MIB=$STAND_MIB
  wahr "NFR-010: im Leerlauf höchstens $GRENZE_MIB MiB" in_grenze "$LEERLAUF_MIB"

  : >"$W/zeiten"
  : >"$W/fehlaufrufe"
  for wer in "anna anna-demo-2026" "ben ben-demo-2026" "anna anna-demo-2026" "ben ben-demo-2026"; do
    n=$((n + 1))
    d=$W/login$n
    wahr "Last: Anmeldung $n (${wer%% *})" anmelden "$d" ${wer}
    lade_bestellungen "$d"
  done
  gleich "Last: alle $((n * PROBEN)) Aufrufe von GET /api/bestellungen liefern Bestellungen" \
    "$(grep -c . "$W/zeiten") ok, $(grep -c . "$W/fehlaufrufe") fehlerhaft" "$((n * PROBEN)) ok, 0 fehlerhaft"
  werte=$(node -e 'const z=require("node:fs").readFileSync(process.argv[1],"utf8").trim().split("\n").map(Number);
    const s=[...z].sort((a,b)=>a-b),m=s.length>>1,med=s.length%2?s[m]:(s[m-1]+s[m])/2;
    const ms=(x)=>Math.round(x*1000);process.stdout.write(`${z.length} ${ms(z[0])} ${ms(med)} ${ms(s.at(-1))}`)' "$W/zeiten")
  read -r ANZAHL_PROBEN ERSTE_MS MEDIAN_MS MAX_MS <<<"$werte"
  wahr "NFR-009: jedes Laden der Bestellungen höchstens $GRENZE_ANTWORT s" \
    test "${MAX_MS:-999999}" -le $((GRENZE_ANTWORT * 1000))

  speicher
  LAST=$STAND
  LAST_MIB=$STAND_MIB
  spitzen
  wahr "NFR-010: nach Anmeldungen und Aufrufen höchstens $GRENZE_MIB MiB" in_grenze "$LAST_MIB"
  gleich "NFR-010: Höchstwert aller vier Dienste gelesen" "$SPITZE_ANZAHL" 4
  # Die Höchstwerte fallen nicht zwingend gleichzeitig an: Ihre Summe ist eine obere Schranke.
  wahr "NFR-010: Summe der Höchstwerte höchstens $GRENZE_MIB MiB" in_grenze "$SPITZE_MIB"
  gleich "Kein Dienst wurde neu gestartet oder wegen Speichermangels beendet" \
    "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}} {{.State.OOMKilled}}' $(ids) | sort | uniq -c | tr -s ' ' | sed 's/^ //')" \
    "4 healthy 0 false"
}

BEGINN=$SECONDS
LEERLAUF="" LEERLAUF_MIB=0 LAST="" LAST_MIB=0 SPITZEN="" SPITZE_MIB=0 ANZAHL_PROBEN=0 ERSTE_MS="" MEDIAN_MS="" MAX_MS=""
rechner
messen

echo
echo "Messwerte:"
echo "  Start bis bereit (demo.sh start): $((DAUER_START_MS / 1000)).$((DAUER_START_MS % 1000 / 100)) s (Grenze $GRENZE_START s)"
echo "  GET /api/bestellungen, $ANZAHL_PROBEN Aufrufe mit je neuer TLS-Verbindung: erster ${ERSTE_MS:--} ms," \
  "Median ${MEDIAN_MS:--} ms, Höchstwert ${MAX_MS:--} ms (Grenze $((GRENZE_ANTWORT * 1000)) ms)"
echo "  NICHT gemessen: Laden mit Refresh (NFR-009). Einen Refresh gibt es noch nicht (T-031)."
printf '  Arbeitsspeicher im Leerlauf, gesamt %s MiB:\n%s\n' "$LEERLAUF_MIB" "$LEERLAUF"
printf '  Arbeitsspeicher nach der Last, gesamt %s MiB:\n%s\n' "$LAST_MIB" "$LAST"
printf '  Höchstwerte seit dem Start (cgroup), Summe %s MiB (Grenze %s MiB):\n%s' "$SPITZE_MIB" "$GRENZE_MIB" "$SPITZEN"
echo "Dauer der Messung: $((SECONDS - BEGINN)) s"
echo "$BESTANDEN bestanden, $GESCHEITERT fehlgeschlagen, erwartet $ERWARTET"
if [ "$GESCHEITERT" -ne 0 ] || [ "$BESTANDEN" -ne "$ERWARTET" ]; then
  echo "Prüfung FEHLGESCHLAGEN."
  exit 1
fi
echo "Alle Prüfungen bestanden."
