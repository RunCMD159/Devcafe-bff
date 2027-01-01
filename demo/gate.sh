#!/usr/bin/env bash
# Common gate for the feature 002-demoprojekte. Runs with bash 3.2 (macOS) and Linux.
set -u

usage() {
  cat <<'EOF'
Usage: demo/gate.sh [java] [client] [scan] [e2e]
  java    ./mvnw -B verify
  client  pnpm -C client gate
  scan    vulnerability and secret scan with self tests (needs the SBOMs from java)
  e2e     pnpm -C demo/e2e gate
Without arguments: java, client and scan. The order is always java, client, scan, e2e.
EOF
}

selected=" "
requested=yes
if [ $# -eq 0 ]; then
  selected=" java client scan "
  requested=no
fi
for part in "$@"; do
  case "$part" in
    java | client | scan | e2e) selected="$selected$part " ;;
    -h | --help) usage; exit 0 ;;
    *) printf 'Unknown part: %s\n' "$part" >&2; usage >&2; exit 2 ;;
  esac
done

cd "$(dirname "$0")/.." || exit 1
trap 'exit 130' INT TERM

failed=0
incomplete=0
skipped=""
summary=""

record() { # part, result, duration
  summary="$summary$(printf '  %-7s %-16s %5s' "$1" "$2" "$3")
"
}

run_java() { ./mvnw -B verify; }
run_client() { pnpm -C client gate; }
run_e2e() { pnpm -C demo/e2e gate; }
run_scan() {
  if ! node -e 'const [a, b] = process.versions.node.split(".").map(Number); process.exit(a > 24 || (a === 24 && b >= 21) ? 0 : 1)'; then
    echo "The scan part needs Node 24.21 or newer." >&2
    return 1
  fi
  node demo/scan/scan.mjs
}

available() {
  case "$1" in
    java) [ -f mvnw ] ;;
    client) [ -f client/package.json ] ;;
    scan) [ -f demo/scan/scan.mjs ] ;;
    e2e) [ -f demo/e2e/package.json ] ;;
  esac
}

for part in java client scan e2e; do
  case "$selected" in
    *" $part "*) ;;
    *) skipped="$skipped $part"; continue ;;
  esac
  if ! available "$part"; then
    printf '\n== %s: not present\n' "$part"
    record "$part" "not present" "-"
    incomplete=1
    # Explicitly requested but not there: this must not turn green.
    if [ "$requested" = yes ]; then failed=1; fi
    continue
  fi
  printf '\n== %s\n' "$part"
  started=$SECONDS
  if "starte_$part"; then
    record "$part" "passed" "$((SECONDS - started))s"
  else
    record "$part" "FAILED" "$((SECONDS - started))s"
    failed=1
  fi
done

printf '\n== Summary (%ss)\n%s' "$SECONDS" "$summary"
if [ -n "$skipped" ]; then printf '  not run:%s\n' "$skipped"; fi
if [ "$failed" -ne 0 ]; then
  echo "Gate FAILED."
elif [ "$incomplete" -ne 0 ]; then
  echo "Gate passed for the present parts – NOT everything checked."
elif [ -n "$skipped" ]; then
  echo "Gate passed for the parts run."
else
  echo "All parts passed."
fi
exit "$failed"
