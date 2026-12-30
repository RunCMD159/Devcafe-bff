#!/usr/bin/env bash
# Gemeinsames Gate für das Feature 002-demoprojekte. Läuft mit bash 3.2 (macOS) und Linux.
set -u

aufruf() {
  cat <<'ENDE'
Aufruf: demo/gate.sh [java] [client] [scan] [e2e]
  java    ./mvnw -B verify
  client  pnpm -C client gate
  scan    Schwachstellen- und Geheimnis-Scan mit Selbsttests (braucht die SBOMs aus java)
  e2e     pnpm -C demo/e2e gate
Ohne Angabe: java, client und scan. Die Reihenfolge ist immer java, client, scan, e2e.
ENDE
}

gewaehlt=" "
verlangt=ja
if [ $# -eq 0 ]; then
  gewaehlt=" java client scan "
  verlangt=nein
fi
for teil in "$@"; do
  case "$teil" in
    java | client | scan | e2e) gewaehlt="$gewaehlt$teil " ;;
    -h | --help) aufruf; exit 0 ;;
    *) printf 'Unbekannter Teil: %s\n' "$teil" >&2; aufruf >&2; exit 2 ;;
  esac
done

cd "$(dirname "$0")/.." || exit 1
trap 'exit 130' INT TERM

fehler=0
unvollstaendig=0
ausgelassen=""
uebersicht=""

vermerke() { # Teil, Ergebnis, Dauer
  uebersicht="$uebersicht$(printf '  %-7s %-16s %5s' "$1" "$2" "$3")
"
}

starte_java() { ./mvnw -B verify; }
starte_client() { pnpm -C client gate; }
starte_e2e() { pnpm -C demo/e2e gate; }
starte_scan() {
  if ! node -e 'const [a, b] = process.versions.node.split(".").map(Number); process.exit(a > 24 || (a === 24 && b >= 21) ? 0 : 1)'; then
    echo "Der Teil scan braucht Node ab 24.21." >&2
    return 1
  fi
  node demo/scan/scan.mjs
}

vorhanden() {
  case "$1" in
    java) [ -f mvnw ] ;;
    client) [ -f client/package.json ] ;;
    scan) [ -f demo/scan/scan.mjs ] ;;
    e2e) [ -f demo/e2e/package.json ] ;;
  esac
}

for teil in java client scan e2e; do
  case "$gewaehlt" in
    *" $teil "*) ;;
    *) ausgelassen="$ausgelassen $teil"; continue ;;
  esac
  if ! vorhanden "$teil"; then
    printf '\n== %s: nicht vorhanden\n' "$teil"
    vermerke "$teil" "nicht vorhanden" "-"
    unvollstaendig=1
    # Ausdrücklich verlangt, aber nicht da: das darf nicht grün werden.
    if [ "$verlangt" = ja ]; then fehler=1; fi
    continue
  fi
  printf '\n== %s\n' "$teil"
  beginn=$SECONDS
  if "starte_$teil"; then
    vermerke "$teil" "bestanden" "$((SECONDS - beginn))s"
  else
    vermerke "$teil" "FEHLGESCHLAGEN" "$((SECONDS - beginn))s"
    fehler=1
  fi
done

printf '\n== Zusammenfassung (%ss)\n%s' "$SECONDS" "$uebersicht"
if [ -n "$ausgelassen" ]; then printf '  nicht ausgeführt:%s\n' "$ausgelassen"; fi
if [ "$fehler" -ne 0 ]; then
  echo "Gate FEHLGESCHLAGEN."
elif [ "$unvollstaendig" -ne 0 ]; then
  echo "Gate bestanden für die vorhandenen Teile – NICHT alles geprüft."
elif [ -n "$ausgelassen" ]; then
  echo "Gate bestanden für die ausgeführten Teile."
else
  echo "Alle Teile bestanden."
fi
exit "$fehler"
