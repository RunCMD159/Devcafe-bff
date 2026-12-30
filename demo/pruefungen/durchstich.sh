#!/usr/bin/env bash
# Gate der Aufgabe T-022: Login und ein API-Aufruf durchgängig über echtes HTTPS, Browser -> Eingang -> BFF ->
# Keycloak und -> Bestell-API (REQ-025, REQ-032, REQ-037).
#
# Braucht Docker, curl und Node, aber keine Hosts-Einträge, kein Vertrauen im Rechner und keine Administratorrechte.
# Eigenes Material, eigener Compose-Projektname; demo/.lokal/material bleibt unberührt. Läuft bereits eine Demo,
# bricht die Prüfung ab. Keine Ausgabe nennt Tokens, Codes, Cookies oder Passwörter.
#
# Grenze: curl setzt SameSite nicht durch. Belegt sind hier Attribute und Ablauf; ob ein Browser das Cookie
# __Host-login (SameSite=Strict) am Callback mitschickt, zeigt nur ein echter Browser.
set -u
umask 077

HIER=$(cd "$(dirname "$0")" && pwd)
DEMO=$(cd "$HIER/.." && pwd)
SKRIPT=$DEMO/demo.sh
HELFER=$HIER/oidc.mjs
NGINX=nginx@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
IMAGES="devcafe-demo/keycloak:lokal devcafe-demo/eingang:lokal devcafe-demo/bff:lokal devcafe-demo/bestell-api:lokal"
ERWARTET=113 # Anzahl der Prüfungen: eine abgebrochene Gruppe darf nicht grün werden.
ISSUER=https://login.example.com/realms/devcafe
OIDC=$ISSUER/protocol/openid-connect
APP=https://app.example.com
RUECKGABE=$APP/bff/callback
CLIENT=bestell-bff
# Erfundener Benutzer mit dokumentiertem Passwort (demo/keycloak/README.md).
BENUTZER=anna
PASSWORT=anna-demo-2026

for p in docker curl node; do
  command -v $p >/dev/null 2>&1 || { echo "FEHLER: $p fehlt; die Prüfung überspringt nichts."; exit 1; }
done
# Attrappe in der Form eines JWT für den eingeschleusten Authorization-Header, je Lauf neu erzeugt.
FREMDES_TOKEN=$(node -e 'const r=()=>require("node:crypto").randomBytes(12).toString("base64url");process.stdout.write(`eyJ${r()}.eyJ${r()}.${r()}`)')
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

cd "$DEMO/.." || exit 1
[ -d demo/.lokal ] || mkdir -m 700 demo/.lokal || exit 1
rm -rf demo/.lokal/pruefung-durchstich
mkdir demo/.lokal/pruefung-durchstich || exit 1
W=$DEMO/.lokal/pruefung-durchstich
export COMPOSE_PROJECT_NAME=devcafe-durchstich-$$
export DEMO_LOKAL_VERZEICHNIS=$W/lokal
unset DEMO_START_ZEITLIMIT DEMO_TESTMODUS
# Länger als der Standard, damit die Sitzung über alle Gruppen reicht; der Ablauf selbst ist in Java geprüft.
export DEMO_ACCESS_TOKEN_SEKUNDEN=300
M=$DEMO_LOKAL_VERZEICHNIS/material
P=$COMPOSE_PROJECT_NAME
ECHO=$P-echo

aufraeumen() {
  local rest
  docker rm -f "$ECHO" >/dev/null 2>&1
  rest=$(docker ps -aq --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker rm -f $rest >/dev/null 2>&1
  rest=$(docker network ls -q --filter "label=com.docker.compose.project=$P")
  [ -n "$rest" ] && docker network rm $rest >/dev/null 2>&1
  cd "$DEMO/.." && rm -rf demo/.lokal/pruefung-durchstich
  rmdir demo/.lokal 2>/dev/null
}
trap aufraeumen EXIT
trap 'exit 130' INT TERM

BESTANDEN=0
GESCHEITERT=0
ok() { echo "OK $1"; BESTANDEN=$((BESTANDEN + 1)); }
fehlt() { echo "FEHLER $1${2:+: $2}"; GESCHEITERT=$((GESCHEITERT + 1)); }
# gleich nur für Werte ohne Geheimnis: Sie erscheinen bei einem Fehler in der Ausgabe.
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
dienst_id() { docker ps -aq --filter "label=com.docker.compose.project=$P" --filter "label=com.docker.compose.service=$1"; }
kopf() { grep -i "^$2:" "$1" | tr -d '\r' | sed 's/^[^:]*: *//'; }
cookie_zeile() { kopf "$1" set-cookie | grep "^$2="; }
keks() { awk -v n="$2" '$6 == n { print $7 }' "$1"; } # Cookie-Datei, Name

# Anfrage aus einem eigenen Container im Anwendungsnetz, wie sie ein Dienst dort stellen könnte.
imnetz() {
  docker run --rm --network "${P}_anwendung" --read-only --cap-drop ALL --security-opt no-new-privileges \
    --user "$(id -u):$(id -g)" --mount "type=bind,src=$M/ca.crt,dst=/ca.crt,readonly" \
    --mount "type=bind,src=$W/netz,dst=/netz,readonly" --entrypoint curl "$NGINX" \
    --silent --max-time 10 "$@"
}

# ---------- Vorbereitung und Start ----------
vorbereitung() {
  local aus code
  mkdir "$W/netz"
  aus=$(bash "$SKRIPT" setup 2>&1)
  code=$?
  gleich "REQ-050: setup baut alle Images" "$code" 0
  [ "$code" -eq 0 ] || { echo "$aus" | tail -n 30 | sed 's/^/    /'; return 1; }
  for i in $IMAGES; do wahr "REQ-050: Image $i vorhanden" docker image inspect "$i"; done
  # Zweites Material mit eigener Zertifizierungsstelle: ein gültiger, aber falscher Truststore für die Gegenprobe.
  DEMO_LOKAL_VERZEICHNIS=$W/fremd bash "$SKRIPT" setup >/dev/null 2>&1
  gleich "NFR-013: zweites Material für die Gegenprobe erzeugt" "$?" 0
  GEHEIMNIS=$(cat "$M/client-secret")
  ADMIN=$(cat "$M/admin-passwort")
}

starten() {
  local aus code beginn=$SECONDS
  aus=$(bash "$SKRIPT" start --ohne-rechnerpruefung 2>&1)
  code=$?
  DAUER_START=$((SECONDS - beginn))
  gleich "REQ-050: ein Befehl startet alle Dienste" "$code" 0
  if [ "$code" -ne 0 ]; then
    echo "$aus" | tail -n 40 | sed 's/^/    /'
    docker compose -p "$P" logs --no-color --tail 30 bff bestell-api 2>&1 | sed 's/^/    /'
    return 1
  fi
  wahr "NFR-009: bereit in höchstens 120 s" test "$DAUER_START" -le 120
  gleich "REQ-050: vier Dienste laufen" "$(ids | wc -l | tr -d ' ')" 4
}

# ---------- Härtung und Netze der Java-Dienste ----------
haertung() {
  local d c uid
  for d in bff bestell-api; do
    c=$(dienst_id $d)
    uid=$(docker exec "$c" id -u)
    case "$(docker info -f '{{.SecurityOptions}}')" in
      *rootless*) ok "NFR-014: $d läuft ohne Root-Rechte auf dem Rechner (rootless Docker)" ;;
      *) wahr "NFR-014: $d läuft nicht als root" test "$uid" -gt 0 ;;
    esac
    gleich "NFR-014: $d: nur lesbar, ohne Rechte, ohne Privilegien" \
      "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}} {{.HostConfig.CapDrop}} {{.HostConfig.CapAdd}} {{.HostConfig.Privileged}}' "$c")" \
      "true [ALL] [] false"
    falsch "NFR-014: $d: Schreiben ins Dateisystem scheitert" docker exec "$c" touch /anwendung/schreibprobe
    gleich "NFR-014: $d veröffentlicht keinen Port" "$(docker port "$c")" ""
    gleich "NFR-014: $d hängt nur im internen Anwendungsnetz" \
      "$(docker inspect -f '{{range $n, $v := .NetworkSettings.Networks}}{{$n}} {{end}}' "$c")" "${P}_anwendung "
    falsch "NFR-014: $d erreicht Keycloak nicht am Eingang vorbei" docker exec "$c" wget -q -T 3 -O /dev/null http://keycloak:8080/
    wahr "NFR-010: $d hat eine Speichergrenze" test "$(docker inspect -f '{{.HostConfig.Memory}}' "$c")" -gt 0
    gleich "REQ-050: $d ist gesund und nie neu gestartet" "$(docker inspect -f '{{.State.Health.Status}} {{.RestartCount}}' "$c")" "healthy 0"
  done
}

# ---------- Eingang: Testseite und Erlaubnisliste ----------
eingang() {
  local k p offen=""
  k=$W/seite.kopf
  gleich "REQ-050: Testseite unter /" "$(web -D "$k" -o "$W/seite.html" -w '%{http_code} %{content_type}' $APP/)" "200 text/html; charset=utf-8"
  enthaelt "NFR-015: Testseite mit strenger CSP" "$(kopf "$k" content-security-policy)" "default-src 'none'; script-src 'self'; connect-src 'self'; frame-ancestors 'none'"
  ohne_text "NFR-015: CSP ohne unsafe-inline und unsafe-eval" "$(kopf "$k" content-security-policy)" "unsafe"
  falsch "NFR-015: kein Skript und kein Stil in der Seite" grep -qE '<script[^>]*>[^<]|<style|style=| on[a-z]+=' "$W/seite.html"
  gleich "REQ-050: Skript der Testseite" "$(web -o /dev/null -w '%{http_code} %{content_type}' $APP/app.js)" "200 text/javascript"
  for p in /intern/bereit /actuator /actuator/health /login /oauth2/authorization/keycloak /logout /api /bff /index.html /error \
    '/api//bestellungen' '/api/x/../bestellungen' '/api/%62estellungen' '/api/bestellungen;x=1' '/api/..%2fintern/bereit' \
    '/bff/%6cogin' '/bff/../intern/bereit' '/bff/login;jsessionid=1' '/api/%2e%2e/intern/bereit'; do
    case "$(status "$APP$p")" in 404 | 401) ;; *) offen="$offen $p" ;; esac
  done
  gleich "REQ-035: nichts außer Testseite, /bff/ und /api/ ist erreichbar" "$offen" ""
  gleich "REQ-035: interner Pfad ergibt 404" "$(status $APP/intern/bereit)" 404
  gleich "REQ-035: kodierter Pfad ergibt 404" "$(status $APP/api/%62estellungen)" 404
  web -D "$k" -o /dev/null -H 'X-CSRF: 1' $APP/api/bestellungen
  for p in strict-transport-security x-content-type-options cache-control referrer-policy content-security-policy; do
    gleich "NFR-015: /api sendet $p genau einmal" "$(grep -ci "^$p:" "$k")" 1
  done
  gleich "NFR-015: /api mit Cache-Control: no-store" "$(kopf "$k" cache-control)" "no-store"
  web -D "$k" -o /dev/null -X OPTIONS -H 'Origin: https://boese.example.com' -H 'Access-Control-Request-Method: GET' \
    -H 'Access-Control-Request-Headers: x-csrf' $APP/api/bestellungen
  gleich "REQ-034: Preflight einer Nachbar-Subdomain ohne CORS-Freigabe" "$(grep -ci '^access-control-' "$k")" 0
}

# ---------- Login ----------
login_start() {
  local d=$W/start ziel zeile wert
  mkdir "$d"
  gleich "REQ-025: /bff/login antwortet mit 302" "$(web -D "$d/kopf" -o "$d/inhalt" -w '%{http_code}' $APP/bff/login)" 302
  ziel=$(kopf "$d/kopf" location)
  wahr "REQ-025: Weiterleitung zu login.example.com" test "${ziel#"$OIDC/auth?"}" != "$ziel"
  enthaelt "REQ-025: response_type=code" "$ziel" "response_type=code&"
  wahr "REQ-025: state vorhanden" grep -qE '[?&]state=[^&]{20,}' <<<"$ziel"
  wahr "REQ-025: code_challenge vorhanden" grep -qE '[?&]code_challenge=[A-Za-z0-9_-]{43}(&|$)' <<<"$ziel"
  enthaelt "REQ-025: code_challenge_method=S256" "$ziel" "code_challenge_method=S256"
  enthaelt "REQ-025: feste Rückgabeadresse" "$ziel" "redirect_uri=$RUECKGABE"
  zeile=$(cookie_zeile "$d/kopf" __Host-login)
  wahr "REQ-025: setzt das Cookie __Host-login" test -n "$zeile"
  for p in "; Path=/" "; Secure" "; HttpOnly" "; SameSite=Strict" "; Max-Age=600"; do
    enthaelt "REQ-025: __Host-login mit ${p#; }" "$zeile" "$p"
  done
  ohne_text "REQ-025: __Host-login ohne Domain" "$zeile" "Domain="
  gleich "REQ-025: nur dieses eine Cookie" "$(kopf "$d/kopf" set-cookie | grep -c .)" 1
  wert=${zeile#__Host-login=}
  wert=${wert%%;*}
  # Der Verifier wäre genau der Wert, dessen SHA-256 die Challenge ergibt.
  falsch "REQ-025: der Cookie-Wert ist nicht der PKCE-Verifier" \
    grep -qF "code_challenge=$(printf '%s' "$wert" | node -e 'const c=require("node:crypto"),f=require("node:fs");process.stdout.write(c.createHash("sha256").update(f.readFileSync(0)).digest("base64url"))')" <<<"$ziel"
  falsch "REQ-025: kein code_verifier in der Antwort" grep -qi verifier "$d/kopf" "$d/inhalt"
}

# Vollständiger Login als Browser ohne SameSite: Login, Formular von Keycloak, Callback. Alles im Verzeichnis.
anmelden() {
  local d=$1 ziel aus
  [ -d "$d" ] || mkdir "$d"
  web -D "$d/kopf1" -o /dev/null -c "$d/jar" -b "$d/jar" $APP/bff/login
  printf 'url = "%s"\n' "$(kopf "$d/kopf1" location)" >"$d/auth"
  keks "$d/jar" __Host-login >"$d/login-cookie"
  web -K "$d/auth" -c "$d/jar" -b "$d/jar" -o "$d/formular"
  ziel=$(helfer formular <"$d/formular")
  [ -n "$ziel" ] || return 1
  printf 'url = "%s"\n' "$ziel" >"$d/ziel"
  aus=$(web -K "$d/ziel" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$BENUTZER" --data-urlencode "password=$PASSWORT")
  case "$aus" in "$RUECKGABE?"*) ;; *) return 1 ;; esac
  printf 'url = "%s"\n' "$aus" >"$d/callback"
  printf '%s' "$aus" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' >"$d/code"
  cp "$d/jar" "$d/jar-vor-callback"
  web -K "$d/callback" -c "$d/jar" -b "$d/jar" -D "$d/kopf2" -o "$d/inhalt2" -w '%{http_code}' >"$d/status"
  keks "$d/jar" __Host-session >"$d/session-cookie"
}

login() {
  local d=$W/login zeile aus
  wahr "REQ-026: Anmeldung als anna mit dem Formular von Keycloak" anmelden "$d"
  gleich "REQ-026: Callback antwortet mit 303" "$(cat "$d/status")" 303
  gleich "REQ-026: zur Startseite" "$(kopf "$d/kopf2" location)" "/"
  zeile=$(cookie_zeile "$d/kopf2" __Host-session)
  wahr "REQ-026: Callback setzt __Host-session" test -n "$zeile"
  for p in "; Path=/" "; Secure" "; HttpOnly" "; SameSite=Strict"; do
    enthaelt "REQ-028: __Host-session mit ${p#; }" "$zeile" "$p"
  done
  ohne_text "REQ-028: __Host-session ohne Domain" "$zeile" "Domain="
  enthaelt "REQ-026: __Host-login wird gelöscht" "$(cookie_zeile "$d/kopf2" __Host-login)" "Max-Age=0"
  wahr "REQ-026: Cookie-Datei enthält die Session" test -s "$d/session-cookie"
  gleich "REQ-029: keine weiteren Cookies vom BFF" "$(kopf "$d/kopf2" set-cookie | grep -c .)" 2
  falsch "REQ-029: Antworten des BFF enthalten kein Token" grep -q 'eyJ' "$d/kopf1" "$d/kopf2" "$d/inhalt2"
  aus=$(web -K "$d/callback" -b "$d/jar-vor-callback" -D "$d/kopf3" -o /dev/null -w '%{http_code}')
  gleich "REQ-027: derselbe Callback ein zweites Mal ergibt 400" "$aus" 400
  gleich "REQ-027: ohne neue Session" "$(cookie_zeile "$d/kopf3" __Host-session)" ""
}

# ---------- API über das BFF ----------
api() {
  local d=$W/login aus
  aus=$(web -b "$d/jar" -H 'X-CSRF: 1' -D "$d/kopf-api" -o "$d/bestellungen" -w '%{http_code}' $APP/api/bestellungen)
  gleich "REQ-032: GET /api/bestellungen mit Session und X-CSRF: 1 ergibt 200" "$aus" 200
  enthaelt "REQ-032: die Bestellungen kommen an" "$(cat "$d/bestellungen")" '"nummer":"B-1001"'
  falsch "REQ-029: Antwort ohne Token und ohne Cookie" grep -qiE 'eyJ|^set-cookie' "$d/bestellungen" "$d/kopf-api"
  gleich "REQ-033: ohne Session 401" "$(status -H 'X-CSRF: 1' $APP/api/bestellungen)" 401
  gleich "REQ-033: ohne Session und ohne Header 401" "$(status $APP/api/bestellungen)" 401
  gleich "REQ-033: mit erfundener Session 401" "$(status -H 'X-CSRF: 1' -H 'Cookie: __Host-session=0123456789ABCDEF' $APP/api/bestellungen)" 401
  gleich "REQ-034: ohne Header 403" "$(status -b "$d/jar" $APP/api/bestellungen)" 403
  gleich "REQ-034: mit anderem Wert 403" "$(status -b "$d/jar" -H 'X-CSRF: true' $APP/api/bestellungen)" 403
  gleich "REQ-035: anderes Ziel 404" "$(status -b "$d/jar" -H 'X-CSRF: 1' $APP/api/benutzer)" 404
  gleich "REQ-035: andere Methode 404" "$(status -b "$d/jar" -H 'X-CSRF: 1' -X DELETE $APP/api/bestellungen)" 404
  # Käme der fremde Header mit an, lehnte die Bestell-API ab.
  aus=$(web -b "$d/jar" -H 'X-CSRF: 1' -H "Authorization: Bearer $FREMDES_TOKEN" -o /dev/null -w '%{http_code}' $APP/api/bestellungen)
  gleich "REQ-032: fremder Authorization-Header ändert nichts" "$aus" 200
}

# ---------- Bestell-API direkt und Aussteller ----------
# Ein eigenes Token nur für diese Prüfung, am BFF vorbei mit Client-Nachweis und PKCE.
eigenes_token() {
  local d=$W/token ziel aus
  mkdir "$d"
  node -e 'const c=require("node:crypto"),f=require("node:fs");const v=c.randomBytes(32).toString("base64url");
    f.writeFileSync(process.argv[1]+"/verifier",v,{mode:0o600});
    f.writeFileSync(process.argv[1]+"/challenge",c.createHash("sha256").update(v).digest("base64url"))' "$d"
  web -G -c "$d/jar" -b "$d/jar" -o "$d/formular" --data-urlencode response_type=code --data-urlencode "client_id=$CLIENT" \
    --data-urlencode "redirect_uri=$RUECKGABE" --data-urlencode scope=openid --data-urlencode "code_challenge=$(cat "$d/challenge")" \
    --data-urlencode code_challenge_method=S256 "$OIDC/auth"
  ziel=$(helfer formular <"$d/formular")
  [ -n "$ziel" ] || return 1
  printf 'url = "%s"\n' "$ziel" >"$d/ziel"
  aus=$(web -K "$d/ziel" -c "$d/jar" -b "$d/jar" -o /dev/null -w '%{redirect_url}' \
    --data-urlencode "username=$BENUTZER" --data-urlencode "password=$PASSWORT")
  printf '%s' "$aus" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p' | tr -d '\n' >"$d/code"
  web -o "$d/antwort" --data-urlencode grant_type=authorization_code --data-urlencode "client_id=$CLIENT" \
    --data-urlencode "client_secret@$M/client-secret" --data-urlencode "code@$d/code" \
    --data-urlencode "redirect_uri=$RUECKGABE" --data-urlencode "code_verifier@$d/verifier" "$OIDC/token"
  [ -z "$(helfer ablegen "$d" access_token id_token refresh_token <"$d/antwort")" ]
}
traeger() { # Name, Token-Datei: curl-Konfiguration mit dem Token, damit es auf keiner Befehlszeile steht
  { printf 'header = "Authorization: Bearer '; cat "$2"; printf '"\n'; } >"$W/netz/$1"
}
direkt() { imnetz -o /dev/null -w '%{http_code}' -K "/netz/$1" http://bestell-api:8080/api/bestellungen; }

bestell_api() {
  local d=$W/token t
  falsch "NFR-014: Bestell-API am Rechner nicht auf Port 8080 erreichbar" curl --silent --max-time 3 http://127.0.0.1:8080/api/bestellungen
  wahr "REQ-037: eigenes Token für die Prüfung geholt" eigenes_token
  traeger gueltig "$d/access_token"
  t=$(cat "$d/access_token")
  # Signatur verändern: ein Zeichen in der Mitte, das letzte trägt nur Füllbits.
  node -e 'const f=require("node:fs");const [h,i,s]=f.readFileSync(process.argv[1],"utf8").split(".");
    f.writeFileSync(process.argv[2],[h,i,s.slice(0,20)+(s[20]==="A"?"B":"A")+s.slice(21)].join("."),{mode:0o600})' "$d/access_token" "$d/manipuliert"
  traeger manipuliert "$d/manipuliert"
  traeger ausweis "$d/id_token"
  : >"$W/netz/ohne"
  gleich "REQ-037: aus dem Netz ohne Token 401" "$(direkt ohne)" 401
  gleich "REQ-037: aus dem Netz mit gültigem Token 200" "$(direkt gueltig)" 200
  gleich "REQ-037: manipuliertes Token 401" "$(direkt manipuliert)" 401
  gleich "REQ-037: Token für einen anderen Empfänger (ID Token) 401" "$(direkt ausweis)" 401
  gleich "REQ-037: Aussteller vom Rechner aus, wie im Browser" \
    "$(web "$ISSUER/.well-known/openid-configuration" | helfer json issuer)" "$ISSUER"
  gleich "REQ-037: Aussteller aus einem Container ist derselbe" \
    "$(imnetz --cacert /ca.crt "$ISSUER/.well-known/openid-configuration" | helfer json issuer)" "$ISSUER"
  gleich "REQ-037: Aussteller im Access Token ist derselbe" "$(helfer anspruch iss <"$d/access_token")" "$ISSUER"
}

# ---------- Messung ----------
messung() {
  local c zeilen gesamt
  zeilen=$(docker stats --no-stream --format '{{.Name}} {{.MemUsage}}' $(ids))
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

# ---------- Geheimnisse ----------
geheimnisse() {
  local name datei wert aus
  docker inspect $(ids) $IMAGES >"$W/inspect" 2>&1
  for name in $IMAGES; do docker history --no-trunc "$name" >>"$W/inspect" 2>&1; done
  DEMO_MATERIAL=$M docker compose -f "$DEMO/compose.yaml" config >"$W/config" 2>&1
  : >"$W/logs"
  for name in $(ids); do docker logs "$name" >>"$W/logs" 2>&1; done
  : >"$W/werte"
  for datei in "$M/client-secret" "$M/admin-passwort" "$W/token/access_token" "$W/token/refresh_token" "$W/token/code" \
    "$W/login/code" "$W/login/session-cookie" "$W/login/login-cookie"; do
    wert=$(cat "$datei" 2>/dev/null)
    [ -n "$wert" ] && printf '%s\n' "$wert" >>"$W/werte"
  done
  printf '%s\n' "$PASSWORT" >>"$W/werte"
  gleich "NFR-016: alle Vergleichswerte liegen vor" "$(grep -c . "$W/werte")" 9
  for name in inspect config logs; do
    wahr "NFR-012: $name lässt sich prüfen" test -s "$W/$name"
    falsch "NFR-016: keine Geheimnisse, Tokens, Codes, Cookies oder Passwörter in $name" grep -qF -f "$W/werte" "$W/$name"
  done
  falsch "NFR-016: kein Token in den Logs" grep -qE 'eyJ[A-Za-z0-9_-]{10,}\.' "$W/logs"
  falsch "NFR-012: kein von Spring erzeugtes Passwort" grep -qi 'generated security password' "$W/logs"
  wahr "NFR-016: abgewiesener CSRF-Header steht im Log" grep -q 'ohne gültigen Header X-CSRF' "$W/logs"
  wahr "NFR-016: fehlgeschlagener Login steht im Log" grep -q 'Login fehlgeschlagen' "$W/logs"
}

# ---------- Was bei der Bestell-API wirklich ankommt ----------
# Ein Stellvertreter unter dem Namen der Bestell-API meldet nur, ob Cookie und Token ankamen, nie deren Werte.
ankunft() {
  local d=$W/ankunft aus="" ende
  cat >"$W/netz/echo.conf" <<ENDE
pid /tmp/nginx.pid;
error_log /dev/stderr crit;
events {}
http {
  access_log off;
  # Der Schlüssel der Attrappe in der map ist länger als die Voreinstellung.
  map_hash_bucket_size 128;
  client_body_temp_path /tmp/body;
  proxy_temp_path /tmp/proxy;
  fastcgi_temp_path /tmp/fastcgi;
  uwsgi_temp_path /tmp/uwsgi;
  scgi_temp_path /tmp/scgi;
  map \$http_cookie \$cookie_stand { "" leer; default vorhanden; }
  map \$http_authorization \$token_stand {
    "" fehlt;
    "Bearer $FREMDES_TOKEN" fremd;
    "~^Bearer eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\$" genau-ein-jwt;
    default anderes;
  }
  server {
    listen 8080;
    location / { return 200 "cookie=\$cookie_stand token=\$token_stand pfad=\$uri"; }
  }
}
ENDE
  docker stop "$(dienst_id bestell-api)" >/dev/null
  docker run -d --name "$ECHO" --network "${P}_anwendung" --network-alias bestell-api --read-only --cap-drop ALL \
    --security-opt no-new-privileges --user "$(id -u):$(id -g)" --tmpfs /tmp:size=8m,mode=1777 \
    --mount "type=bind,src=$W/netz/echo.conf,dst=/echo.conf,readonly" --entrypoint nginx "$NGINX" \
    -e /dev/stderr -c /echo.conf -g 'daemon off;' >/dev/null
  wahr "REQ-032: Anmeldung für die Ankunftsprüfung" anmelden "$d"
  # Java merkt sich die Adresse eines Namens bis zu 30 s.
  ende=$((SECONDS + 45))
  while [ "$SECONDS" -lt "$ende" ]; do
    aus=$(web -b "$d/jar" -b "anderes=wert" -H 'X-CSRF: 1' -H "Authorization: Bearer $FREMDES_TOKEN" $APP/api/bestellungen)
    case "$aus" in cookie=*) break ;; esac
    sleep 1
  done
  gleich "REQ-032: bei der Bestell-API kommt kein Cookie und genau das Token der Session an" \
    "$aus" "cookie=leer token=genau-ein-jwt pfad=/api/bestellungen"
  docker rm -f "$ECHO" >/dev/null
  docker start "$(dienst_id bestell-api)" >/dev/null
}

# ---------- Gegenprobe: Truststore ----------
# Derselbe Aufbau mit einem Truststore, der das Zertifikat des Eingangs nicht enthält: Die Verbindungen müssen
# an der Zertifikatsprüfung scheitern.
ohne_vertrauen() {
  local d=$W/fremdlogin aus
  cat >"$W/override.yaml" <<ENDE
secrets:
  truststore_p12:
    file: $W/fremd/material/truststore.p12
ENDE
  # Der Eingang wird mit neu erzeugt, damit er die neuen Adressen der Dienste kennt.
  DEMO_MATERIAL=$M DEMO_UID=$(id -u) DEMO_GID=$(id -g) docker compose -p "$P" -f "$DEMO/compose.yaml" -f "$W/override.yaml" \
    up -d --no-deps --pull never --no-build --force-recreate --wait --wait-timeout 90 bff bestell-api eingang >"$W/override.log" 2>&1
  gleich "NFR-013: Dienste mit fremdem Truststore starten" "$?" 0
  anmelden "$d"
  gleich "NFR-013: ohne passenden Truststore scheitert der Login am BFF" "$(cat "$d/status" 2>/dev/null)" 400
  gleich "NFR-013: und es entsteht keine Session" "$(cat "$d/session-cookie" 2>/dev/null)" ""
  wahr "NFR-013: Ursache ist die Zertifikatsprüfung" \
    grep -qE 'Login fehlgeschlagen: .*\((SunCertPathBuilderException|SSLHandshakeException)\)' <<<"$(docker logs "$(dienst_id bff)" 2>&1)"
  aus=$(direkt gueltig)
  falsch "NFR-013: die Bestell-API kann ohne Truststore keine Schlüssel laden" test "$aus" = 200
  wahr "NFR-013: auch dort an der Zertifikatsprüfung" grep -q 'PKIX path building failed' <<<"$(docker logs "$(dienst_id bestell-api)" 2>&1)"
  falsch "NFR-016: auch die Fehlerlogs enthalten kein Token" \
    grep -qE 'eyJ[A-Za-z0-9_-]{10,}\.' <<<"$(docker logs "$(dienst_id bff)" 2>&1; docker logs "$(dienst_id bestell-api)" 2>&1)"
}

BEGINN=$SECONDS
DAUER_START=0
MESSUNG=""
if vorbereitung && starten; then
  haertung
  eingang
  login_start
  login
  api
  bestell_api
  messung
  geheimnisse
  ankunft
  ohne_vertrauen
fi

echo
echo "Start bis bereit: ${DAUER_START}s, gesamt: $((SECONDS - BEGINN))s"
[ -n "$MESSUNG" ] && printf 'Arbeitsspeicher:\n%s\n' "$MESSUNG"
echo "$BESTANDEN bestanden, $GESCHEITERT fehlgeschlagen, erwartet $ERWARTET"
if [ "$GESCHEITERT" -ne 0 ] || [ "$BESTANDEN" -ne "$ERWARTET" ]; then
  echo "Prüfung FEHLGESCHLAGEN."
  exit 1
fi
echo "Alle Prüfungen bestanden."
