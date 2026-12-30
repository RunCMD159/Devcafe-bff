#!/usr/bin/env bash
# Demosystem einrichten, starten, stoppen und entfernen. Läuft mit bash 3.2 (macOS), unter Linux und in WSL2
# und braucht außer Docker nur Standardbefehle der Shell.
#
# Dieses Skript ändert nie die Hosts-Datei oder einen Zertifikatsspeicher und ruft nie sudo auf. Es zeigt die
# nötigen Befehle an und prüft das Ergebnis.
#
# Variablen:
#   DEMO_LOKAL_VERZEICHNIS  Ablage für Zertifikat und Geheimnisse (Standard: demo/.lokal). Achtung: Nur der
#                           Standardort ist von Git ausgenommen.
#   DEMO_TESTMODUS=1        Nur für demo/pruefungen: erlaubt die Ersatzwerte DEMO_TEST_HOSTS,
#                           DEMO_TEST_WINDOWS_HOSTS, DEMO_TEST_PLATTFORM, DEMO_TEST_PORT,
#                           DEMO_TEST_VERTRAUENSDATEI und DEMO_TEST_VERTRAUENSART. Im Testmodus werden nie
#                           Dienste gestartet, angehalten oder entfernt.
#   DEMO_ACCESS_TOKEN_SEKUNDEN  Laufzeit des Access Token in Sekunden (Standard 60, erlaubt 15 bis 3600).
#   DEMO_START_ZEITLIMIT    Sekunden, die start auf die Bereitschaft wartet (Standard 120).
#
# Status: 0 erledigt, 1 Voraussetzung fehlt oder Fehler, 2 falscher Aufruf,
#         3 Testmodus: Voraussetzungen erfüllt, es wurde nichts gestartet.
set -u
umask 077

DEMO_DIR=$(cd "$(dirname "$0")" && pwd) || exit 1
ZERT_DIR=$DEMO_DIR/zertifikat
IMAGE=devcafe-demo/zertifikat:lokal
IMAGES_DIENSTE="devcafe-demo/keycloak:lokal devcafe-demo/eingang:lokal devcafe-demo/bff:lokal devcafe-demo/bestell-api:lokal"
# Reihenfolge für Meldungen: Der Eingang wartet auf alle anderen, er kommt zuletzt.
DIENSTE="keycloak bff bestell-api eingang"
PROJEKT=${COMPOSE_PROJECT_NAME:-devcafe-demo}
SEKUNDEN=${DEMO_ACCESS_TOKEN_SEKUNDEN:-60}
ZEITLIMIT=${DEMO_START_ZEITLIMIT:-120}
NAMEN="app.example.com login.example.com"
MARKE="# devcafe-demo"
EINTRAG="127.0.0.1 $NAMEN $MARKE"

LOKAL=${DEMO_LOKAL_VERZEICHNIS:-$DEMO_DIR/.lokal}
case "$LOKAL" in /*) ;; *) LOKAL=$PWD/$LOKAL ;; esac
MATERIAL=$LOKAL/material
# Öffentliche Zertifikate, die der Rückbau unter Arch noch braucht; nie Schlüssel.
RUECKBAU=$LOKAL/rueckbau
# Entspricht MATERIAL_DATEIEN in zertifikat/funktionen.sh.
MATERIAL_DATEIEN="ca.crt ca-name server.crt server.key truststore.p12 client-secret admin-passwort"

# ---------- Testmodus ----------
TESTMODUS=nein
HOSTS_DATEI=/etc/hosts
WINDOWS_HOSTS=/mnt/c/Windows/System32/drivers/etc/hosts
PORT=443
PLATTFORM=""
VERTRAUENSDATEI=""
VERTRAUENSART=""
if [ "${DEMO_TESTMODUS:-}" = 1 ]; then
  TESTMODUS=ja
  HOSTS_DATEI=${DEMO_TEST_HOSTS:-$HOSTS_DATEI}
  WINDOWS_HOSTS=${DEMO_TEST_WINDOWS_HOSTS:-$WINDOWS_HOSTS}
  PORT=${DEMO_TEST_PORT:-$PORT}
  PLATTFORM=${DEMO_TEST_PLATTFORM:-}
  VERTRAUENSDATEI=${DEMO_TEST_VERTRAUENSDATEI:-}
  VERTRAUENSART=${DEMO_TEST_VERTRAUENSART:-}
  echo "TESTMODUS: Prüfungen laufen gegen ersetzte Quellen. Nichts davon gilt für den echten Betrieb." >&2
elif [ -n "${DEMO_TEST_HOSTS:-}${DEMO_TEST_WINDOWS_HOSTS:-}${DEMO_TEST_PORT:-}${DEMO_TEST_PLATTFORM:-}${DEMO_TEST_VERTRAUENSDATEI:-}${DEMO_TEST_VERTRAUENSART:-}" ]; then
  echo "Hinweis: DEMO_TEST_*-Variablen gelten nur im Testmodus und werden ignoriert." >&2
fi
if [ -z "$PLATTFORM" ]; then
  if [ "$(uname -s)" = Darwin ]; then
    PLATTFORM=macos
  elif grep -qi microsoft /proc/version 2>/dev/null; then
    PLATTFORM=wsl
  else
    PLATTFORM=linux
  fi
fi

aufruf() {
  cat <<'ENDE'
Aufruf: demo/demo.sh <befehl>
  setup [--neu]  Zertifikat und Geheimnisse für diesen Rechner erzeugen; --neu ersetzt vorhandene
  start [--ohne-rechnerpruefung]
                 Voraussetzungen prüfen, alle Dienste starten und auf Bereitschaft warten.
                 Die Option lässt nur die Prüfung von Hosts-Eintrag und Vertrauen aus (für automatische Tests).
  stop           Dienste anhalten und Container entfernen
  remove         Container, Netze, Images, Zertifikat und Geheimnisse löschen und den Rückbau erklären
ENDE
}

# ---------- Ursachen ----------
ANZAHL=0
ursache() { # Ursache, Abhilfezeilen ...
  ANZAHL=$((ANZAHL + 1))
  printf 'URSACHE: %s\n' "$1" >&2
  shift
  local praefix="  ABHILFE:" zeile
  for zeile in "$@"; do
    printf '%s %s\n' "$praefix" "$zeile" >&2
    praefix="          "
  done
}

# ---------- Docker ----------
DOCKER_DA=nein
pruefe_docker() {
  local meldung
  if ! command -v docker >/dev/null 2>&1; then
    ursache "Docker ist nicht installiert." \
      "Docker Desktop (macOS, Windows mit WSL2) oder Docker Engine (Linux) installieren: https://docs.docker.com/get-docker/"
    return
  fi
  if ! meldung=$(docker version --format '{{.Server.Version}}' 2>&1); then
    case "$meldung" in
      *"permission denied"*)
        ursache "Docker läuft, aber dein Benutzer darf nicht darauf zugreifen." \
          "Benutzer in die Gruppe docker aufnehmen und neu anmelden: https://docs.docker.com/engine/install/linux-postinstall/"
        ;;
      *)
        ursache "Docker läuft nicht oder ist nicht erreichbar." \
          "Docker Desktop starten beziehungsweise den Docker-Dienst starten; unter WSL2 die Integration in Docker Desktop einschalten." \
          "Prüfen mit: docker version"
        ;;
    esac
    return
  fi
  DOCKER_DA=ja
}

COMPOSE_DA=nein
pruefe_compose() {
  command -v docker >/dev/null 2>&1 || return 0
  if docker compose version >/dev/null 2>&1; then
    COMPOSE_DA=ja
  else
    ursache "Docker Compose fehlt." "Das Compose-Plugin installieren: https://docs.docker.com/compose/install/"
  fi
}

image_da() { docker image inspect "$IMAGE" >/dev/null 2>&1; }

# Gemeinsame Einschränkungen aller Container dieses Skripts: kein root, nur lesbar, keine Rechte.
BENUTZER="$(id -u):$(id -g)"
ermittle_benutzer() {
  # Ohne Root-Rechte betriebenes Docker bildet root im Container auf den eigenen Benutzer ab.
  case "$(docker info --format '{{.SecurityOptions}}' 2>/dev/null)" in
    *rootless*) BENUTZER=0:0 ;;
  esac
}
eingeschraenkt() {
  docker run --rm --read-only --cap-drop ALL --security-opt no-new-privileges --pids-limit 256 \
    --user "$BENUTZER" "$@"
}

# Compose immer mit denselben Werten aufrufen. Die Dienste laufen als Benutzer, dem die Dateien gehören.
# dc_ersetze ersetzt die aufrufende Shell durch docker: Im Hintergrund gestartet ist $! dann die PID von docker selbst.
dc_ersetze() {
  export DEMO_MATERIAL="$MATERIAL" DEMO_UID="${BENUTZER%:*}" DEMO_GID="${BENUTZER#*:}" DEMO_ACCESS_TOKEN_SEKUNDEN="$SEKUNDEN"
  exec docker compose -p "$PROJEKT" -f "$DEMO_DIR/compose.yaml" "$@"
}
dc() { (dc_ersetze "$@"); }
container_von() { # Dienst: Container dieses Projekts, auch angehaltene
  docker ps -aq --filter "label=com.docker.compose.project=$PROJEKT" --filter "label=com.docker.compose.service=$1"
}
zustand() { # Dienst: healthy, starting, unhealthy, exited, created oder fehlt
  local id
  id=$(container_von "$1")
  [ -n "$id" ] || { echo fehlt; return; }
  docker inspect -f '{{if and .State.Running .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$id" 2>/dev/null ||
    echo fehlt
}

# ---------- Hosts-Datei ----------
adressen() { # Name, Datei: Adressen aller wirksamen Zeilen mit diesem Namen
  awk -v n="$1" '{ sub(/\r$/, ""); sub(/^\357\273\277/, ""); sub(/#.*/, "")
    for (i = 2; i <= NF; i++) if (tolower($i) == n) { print $1; next } }' "$2"
}

hosts_abhilfe() { # linux|macos|windows
  if [ "$1" = windows ]; then
    printf '%s\n' "In einer PowerShell als Administrator: Add-Content -Path \"\$env:SystemRoot\\System32\\drivers\\etc\\hosts\" -Value \"\`r\`n$EINTRAG\""
    return
  fi
  local zusatz=""
  [ "$1" = macos ] && zusatz=" && sudo dscacheutil -flushcache && sudo killall -HUP mDNSResponder"
  printf '%s\n' "printf '\\n%s\\n' '$EINTRAG' | sudo tee -a /etc/hosts$zusatz"
}

pruefe_hosts_datei() { # Datei, linux|macos|windows
  local datei=$1 art=$2 name gefunden falsch
  if [ ! -r "$datei" ]; then
    ursache "Hosts-Datei $datei ist nicht lesbar, die Einträge lassen sich nicht prüfen." \
      "Pfad und Leserechte prüfen. Unter WSL2 muss das Windows-Laufwerk C: unter /mnt/c eingebunden sein."
    return
  fi
  for name in $NAMEN; do
    gefunden=$(adressen "$name" "$datei")
    if [ -z "$gefunden" ]; then
      ursache "Hosts-Eintrag für $name fehlt in $datei." \
        "$(hosts_abhilfe "$art")" \
        "Zweck: Der Name zeigt auf diesen Rechner; die echte Adresse ist solange nicht erreichbar."
      continue
    fi
    # Nur 127.0.0.1 zählt: Dort lauscht die Demo. ::1 darf zusätzlich, aber nicht allein vorhanden sein.
    falsch=$(echo "$gefunden" | grep -vxE '127\.0\.0\.1|::1' | head -n 1)
    if [ -n "$falsch" ] || ! echo "$gefunden" | grep -qx '127\.0\.0\.1'; then
      ursache "Hosts-Eintrag für $name in $datei zeigt auf ${falsch:-::1} statt auf 127.0.0.1." \
        "Die vorhandene Zeile mit $name in $datei korrigieren oder entfernen, danach: $(hosts_abhilfe "$art")"
    fi
  done
}

pruefe_hosts() {
  case "$PLATTFORM" in
    macos) pruefe_hosts_datei "$HOSTS_DATEI" macos ;;
    wsl)
      # Der Browser läuft unter Windows, Werkzeuge in WSL2 nutzen die Datei der Distribution.
      pruefe_hosts_datei "$HOSTS_DATEI" linux
      pruefe_hosts_datei "$WINDOWS_HOSTS" windows
      ;;
    *) pruefe_hosts_datei "$HOSTS_DATEI" linux ;;
  esac
}

# ---------- Port ----------
PROBE=devcafe-demo-portprobe-$$
pruefe_port() {
  local belegt=nein meldung=""
  if (exec 3<>"/dev/tcp/127.0.0.1/$PORT") 2>/dev/null; then
    belegt=ja
  elif [ "$DOCKER_DA" = ja ] && image_da; then
    # Zusätzlich so öffnen, wie es die Demo tut: findet auch Programme unter Windows und fehlende Rechte.
    if ! meldung=$(eingeschraenkt -d --name "$PROBE" -p "127.0.0.1:$PORT:8443" "$IMAGE" -c 'sleep 5' 2>&1); then
      belegt=unklar
      case "$meldung" in
        *"already allocated"* | *"already in use"*) belegt=ja ;;
      esac
    fi
    docker rm -f "$PROBE" >/dev/null 2>&1
  fi
  case "$belegt" in
    ja)
      local suche="sudo lsof -nP -iTCP:$PORT -sTCP:LISTEN"
      [ "$PLATTFORM" = wsl ] && suche="$suche (in WSL2), Get-NetTCPConnection -LocalPort $PORT (PowerShell unter Windows)"
      ursache "Port $PORT auf 127.0.0.1 ist belegt." "Das Programm, das den Port nutzt, beenden. Finden mit: $suche"
      ;;
    unklar)
      ursache "Docker kann Port $PORT auf 127.0.0.1 nicht öffnen: $(echo "$meldung" | tail -n 1)" \
        "Meldung oben beheben; unter Windows prüfen, ob der Port reserviert ist: netsh interface ipv4 show excludedportrange protocol=tcp"
      ;;
  esac
}

# Läuft unser eigener Eingang schon auf diesem Port? Dann ist der Port nicht fremd belegt.
eigener_eingang() {
  [ "$DOCKER_DA" = ja ] && [ -n "$(docker ps -q --filter "label=com.docker.compose.project=$PROJEKT" \
    --filter label=com.docker.compose.service=eingang --filter "publish=$PORT")" ]
}

# ---------- Einstellungen und Images ----------
pruefe_einstellungen() {
  local gueltig=ja
  case "$SEKUNDEN" in
    "" | *[!0-9]* | 0* | ?????*) gueltig=nein ;;
    *) [ "$SEKUNDEN" -ge 15 ] && [ "$SEKUNDEN" -le 3600 ] || gueltig=nein ;;
  esac
  [ "$gueltig" = ja ] ||
    ursache "DEMO_ACCESS_TOKEN_SEKUNDEN ist keine ganze Zahl von 15 bis 3600." "Die Variable anpassen oder weglassen (Standard 60)."
  case "$ZEITLIMIT" in
    "" | *[!0-9]* | 0* | ?????*) ursache "DEMO_START_ZEITLIMIT ist keine Zahl von Sekunden." "Die Variable weglassen (Standard 120)." ;;
  esac
}

# start lädt und baut nichts (REQ-050): Alles muss aus der Vorbereitung vorhanden sein.
pruefe_images() {
  local image
  [ "$DOCKER_DA" = ja ] && [ "$COMPOSE_DA" = ja ] || return 0
  for image in $IMAGES_DIENSTE; do
    docker image inspect "$image" >/dev/null 2>&1 ||
      ursache "Das Image $image fehlt." "demo/demo.sh setup (mit Internetverbindung; behält vorhandenes Material)"
  done
}

# ---------- Zertifikat und Geheimnisse ----------
rechte() { ls -ld "$1" | cut -c1-10; }

# Schreibt die Ursache nach MATERIAL_URSACHE; leer heißt in Ordnung oder ohne Docker nicht prüfbar.
MATERIAL_URSACHE=""
MATERIAL_GEPRUEFT=nein
untersuche_material() {
  local datei fehlend="" offen="" ausgabe status
  MATERIAL_URSACHE=""
  MATERIAL_GEPRUEFT=nein
  if [ ! -d "$MATERIAL" ]; then
    MATERIAL_URSACHE="Zertifikat fehlt: Die Demo ist noch nicht eingerichtet."
    return
  fi
  for datei in $MATERIAL_DATEIEN; do
    [ -s "$MATERIAL/$datei" ] || fehlend="$fehlend $datei"
  done
  if [ -n "$fehlend" ]; then
    MATERIAL_URSACHE="Einrichtung unvollständig, es fehlt:$fehlend"
    return
  fi
  [ "$(rechte "$LOKAL")" = drwx------ ] || offen=" $LOKAL"
  [ "$(rechte "$MATERIAL")" = drwx------ ] || offen="$offen $MATERIAL"
  for datei in $MATERIAL_DATEIEN; do
    [ "$(rechte "$MATERIAL/$datei")" = -rw------- ] || offen="$offen $datei"
  done
  if [ -n "$offen" ]; then
    MATERIAL_URSACHE="Rechte zu offen, nur dein Benutzer darf lesen:$offen"
    return
  fi
  [ "$DOCKER_DA" = ja ] && image_da || return 0
  ausgabe=$(eingeschraenkt --network none \
    --mount "type=bind,src=$MATERIAL,dst=/material,readonly" "$IMAGE" /opt/devcafe/pruefen.sh 2>&1)
  status=$?
  case "$status" in
    0) MATERIAL_GEPRUEFT=ja ;;
    10) MATERIAL_URSACHE=$ausgabe ;;
    *) MATERIAL_URSACHE="Das Zertifikat ließ sich nicht prüfen: $(echo "$ausgabe" | tail -n 1)" ;;
  esac
}

melde_material() {
  case "$MATERIAL_URSACHE" in
    "Zertifikat fehlt"*) ursache "$MATERIAL_URSACHE" "demo/demo.sh setup" ;;
    "Rechte zu offen"*) ursache "$MATERIAL_URSACHE" "chmod 700 '$LOKAL' '$MATERIAL' && chmod 600 '$MATERIAL'/*" ;;
    *)
      ursache "$MATERIAL_URSACHE" "demo/demo.sh setup --neu ersetzt alles." \
        "Die neue Zertifizierungsstelle muss danach erneut als vertrauenswürdig eingetragen werden."
      ;;
  esac
}

pruefe_material() {
  untersuche_material
  if [ -n "$MATERIAL_URSACHE" ]; then
    melde_material
  elif [ "$DOCKER_DA" = ja ] && ! image_da; then
    ursache "Das Image zum Prüfen des Zertifikats fehlt ($IMAGE)." "demo/demo.sh setup (behält vorhandenes Material)"
  fi
}

# ---------- Vertrauen ----------
vertrauensart() { # Linux: Wie der Speicher des Systems verwaltet wird: fedora, arch oder debian
  if [ -n "$VERTRAUENSART" ]; then echo "$VERTRAUENSART"
  elif [ -d /etc/pki/ca-trust/source/anchors ]; then echo fedora
  elif [ -d /etc/ca-certificates/trust-source/anchors ]; then echo arch
  else echo debian
  fi
}
braucht_ca_kopie() { [ "$PLATTFORM" = linux ] && [ "$(vertrauensart)" = arch ]; }
ca_kopie() { # Name der Zertifizierungsstelle: Ablage ihres öffentlichen Zertifikats
  printf '%s/%s.crt' "$RUECKBAU" "$(printf '%s' "$1" | tr -c 'A-Za-z0-9.-' '_')"
}
# Arch entfernt Vertrauen nur anhand der Zertifikatsdatei. Sie muss "setup --neu" und "remove" überdauern.
merke_ca() {
  braucht_ca_kopie || return 0
  [ -s "$MATERIAL/ca.crt" ] && [ -s "$MATERIAL/ca-name" ] || return 0
  local ziel
  ziel=$(ca_kopie "$(cat "$MATERIAL/ca-name")")
  if ! { mkdir -p "$RUECKBAU" && chmod 700 "$RUECKBAU" && cp "$MATERIAL/ca.crt" "$ziel" && chmod 600 "$ziel"; }; then
    ursache "Das Zertifikat für den Rückbau ließ sich nicht nach $RUECKBAU kopieren." "Schreibrechte und Platz in $LOKAL prüfen."
    exit 1
  fi
}

pem_zeilen() { # Datei: je Zertifikat eine Zeile
  awk '/BEGIN CERTIFICATE/ { b = ""; f = 1; next } /END CERTIFICATE/ { if (f) print b; f = 0; next }
    f { gsub(/[ \t\r]/, ""); b = b $0 }' "$1"
}

zeige_vertrauen() { # Zeigt die Befehle zum Eintragen samt Zweck und Wirkung.
  local ca=$MATERIAL/ca.crt name
  name=$(cat "$MATERIAL/ca-name" 2>/dev/null)
  echo "Zweck: Browser und Werkzeuge nehmen das Zertifikat der Demo ohne Warnung an."
  echo "Wirkung: Dein Rechner vertraut der Stelle \"$name\", nur für app.example.com und login.example.com"
  echo "(samt Unterdomänen), höchstens 90 Tage. Ihr Schlüssel ist bereits gelöscht."
  case "$PLATTFORM" in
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
      case "$(vertrauensart)" in
        fedora) echo "    sudo cp \"$ca\" /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust" ;;
        arch) echo "    sudo trust anchor --store \"$ca\"" ;;
        *) echo "    sudo cp \"$ca\" /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates" ;;
      esac
      echo "  Chrome und Chromium nutzen einen eigenen Speicher (Paket libnss3-tools für certutil):"
      echo "    mkdir -p \"\$HOME/.pki/nssdb\" && certutil -d sql:\"\$HOME/.pki/nssdb\" -A -t C,, -n \"$name\" -i \"$ca\""
      echo "    Ohne certutil: chrome://certificate-manager öffnen und $ca als vertrauenswürdige Zertifizierungsstelle importieren."
      ;;
  esac
  case "$PLATTFORM" in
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

zeige_rueckbau_vertrauen() { # Name der Zertifizierungsstelle
  local name=$1
  echo "  Vertrauen entfernen (Stelle \"$name\"):"
  case "$PLATTFORM" in
    macos)
      echo "    security delete-certificate -c \"$name\" -t \"\$HOME/Library/Keychains/login.keychain-db\""
      ;;
    wsl)
      echo "    PowerShell unter Windows: certutil -user -delstore Root \"$name\""
      ;;
    *)
      case "$(vertrauensart)" in
        fedora) echo "    sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust" ;;
        arch)
          if [ -s "$(ca_kopie "$name")" ]; then
            echo "    sudo trust anchor --remove \"$(ca_kopie "$name")\""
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

zeige_rueckbau_hosts() {
  echo "  Hosts-Eintrag entfernen:"
  case "$PLATTFORM" in
    macos | linux)
      echo "    sudo sed -i.devcafe-sicherung '/$MARKE\$/d' /etc/hosts"
      echo "    sudo rm /etc/hosts.devcafe-sicherung   (die dabei angelegte Sicherung)"
      ;;
    wsl)
      echo "    sudo sed -i.devcafe-sicherung '/$MARKE\$/d' /etc/hosts"
      echo "    sudo rm /etc/hosts.devcafe-sicherung   (die dabei angelegte Sicherung)"
      echo "    PowerShell als Administrator: \$h=\"\$env:SystemRoot\\System32\\drivers\\etc\\hosts\"; (Get-Content \$h) | Where-Object { \$_ -notmatch '$MARKE\$' } | Set-Content \$h"
      ;;
  esac
}

pruefe_vertrauen() {
  # Bei fehlendem oder unbrauchbarem Zertifikat ist die Ursache schon genannt.
  [ -z "$MATERIAL_URSACHE" ] && [ -r "$MATERIAL/ca.crt" ] || return 0
  local name datei="" kandidat ergebnis=unbekannt
  name=$(cat "$MATERIAL/ca-name" 2>/dev/null)
  case "$PLATTFORM" in
    macos)
      if command -v security >/dev/null 2>&1; then
        ergebnis=nein
        security verify-cert -c "$MATERIAL/server.crt" -p ssl -s app.example.com >/dev/null 2>&1 && ergebnis=ja
      fi
      ;;
    wsl)
      if command -v certutil.exe >/dev/null 2>&1; then
        ergebnis=nein
        { certutil.exe -user -store Root "$name" || certutil.exe -store Root "$name"; } >/dev/null 2>&1 && ergebnis=ja
      fi
      ;;
    *)
      for kandidat in "$VERTRAUENSDATEI" /etc/ssl/certs/ca-certificates.crt /etc/pki/tls/certs/ca-bundle.crt; do
        if [ -n "$kandidat" ] && [ -r "$kandidat" ]; then
          datei=$kandidat
          break
        fi
      done
      if [ -n "$datei" ]; then
        ergebnis=nein
        pem_zeilen "$datei" | grep -qxF "$(pem_zeilen "$MATERIAL/ca.crt")" && ergebnis=ja
      fi
      ;;
  esac
  case "$ergebnis" in
    nein)
      ursache "Das Zertifikat ist im Speicher des Systems nicht als vertrauenswürdig eingetragen." \
        "Die folgenden Befehle selbst ausführen:"
      zeige_vertrauen >&2
      ;;
    unbekannt)
      echo "Hinweis: Ob der Rechner dem Zertifikat vertraut, lässt sich hier nicht prüfen." >&2
      zeige_vertrauen >&2
      ;;
  esac
}

# ---------- setup ----------
NEU_DIR=""
ALT_DIR=""
ANGELEGT=nein
raeume_setup_auf() {
  # Zwischen den zwei Umbenennungen abgebrochen: das alte Material zurückholen.
  if [ -n "$ALT_DIR" ] && [ -d "$ALT_DIR" ] && [ ! -e "$MATERIAL" ]; then mv "$ALT_DIR" "$MATERIAL"; fi
  [ -n "$NEU_DIR" ] && rm -rf "$NEU_DIR"
  [ -n "$ALT_DIR" ] && rm -rf "$ALT_DIR"
  [ "$ANGELEGT" = ja ] && rmdir "$LOKAL" 2>/dev/null
  return 0
}

baue_image() {
  local ausgabe
  if ! ausgabe=$(docker build --pull=false -q -t "$IMAGE" "$ZERT_DIR" 2>&1); then
    printf '%s\n' "$ausgabe" | tail -n 15 >&2
    ursache "Das Image zum Erzeugen des Zertifikats ließ sich nicht bauen." \
      "Meldung oben prüfen. Beim ersten Mal braucht setup eine Internetverbindung."
    exit 1
  fi
}

baue_dienste() {
  local ausgabe
  if ! ausgabe=$(dc build 2>&1); then
    printf '%s\n' "$ausgabe" | tail -n 20 >&2
    ursache "Die Images der Dienste ließen sich nicht bauen." \
      "Meldung oben prüfen. Beim ersten Mal braucht setup eine Internetverbindung."
    exit 1
  fi
}

verlange_keine_container() {
  local ids
  if ! ids=$(docker ps -aq --filter "label=com.docker.compose.project=$PROJEKT"); then
    ursache "Docker konnte die Container der Demo nicht auflisten." "Meldung oben beheben und erneut versuchen."
    exit 1
  fi
  [ -z "$ids" ] && return 0
  ursache "Es gibt noch Container der Demo. Sie würden weiter das bisherige Zertifikat ausliefern." \
    "demo/demo.sh stop, danach setup erneut ausführen."
  exit 1
}

befehl_setup() {
  local neu=nein alter_name="" rest
  case "$#:${1:-}" in
    0:) ;;
    1:--neu) neu=ja ;;
    *) aufruf >&2; exit 2 ;;
  esac
  pruefe_docker
  pruefe_compose
  [ "$ANZAHL" -eq 0 ] || exit 1
  ermittle_benutzer
  # Neues Material unter vorhandenen Containern: Sie lieferten weiter das alte Zertifikat aus.
  if [ "$neu" = ja ] || [ ! -d "$MATERIAL" ]; then
    verlange_keine_container
  fi
  [ "$(id -u)" -eq 0 ] && echo "Hinweis: Als root ausgeführt. Die Dateien gehören dann root; besser als normaler Benutzer." >&2
  echo "Baue das Image für die Zertifikate ..."
  baue_image
  # Jetzt, mit Netzwerk: start lädt und baut nichts nach.
  echo "Baue die Images der Dienste (beim ersten Mal einige Minuten) ..."
  baue_dienste

  # Reste eines hart abgebrochenen Laufs, dessen Prozess nicht mehr lebt.
  for rest in "$LOKAL"/.neu.* "$LOKAL"/.alt.*; do
    [ -d "$rest" ] && ! kill -0 "${rest##*.}" 2>/dev/null && rm -rf "$rest"
  done

  if [ -d "$MATERIAL" ] && [ "$neu" = nein ]; then
    untersuche_material
    if [ -z "$MATERIAL_URSACHE" ]; then
      echo "Zertifikat und Geheimnisse sind vorhanden und gültig; alles bleibt erhalten ($MATERIAL)."
      merke_ca
      zeige_anleitung
      return 0
    fi
    melde_material
    exit 1
  fi
  [ -r "$MATERIAL/ca-name" ] && alter_name=$(cat "$MATERIAL/ca-name")

  trap raeume_setup_auf EXIT
  trap 'exit 130' INT TERM HUP
  [ -d "$LOKAL" ] || ANGELEGT=ja
  mkdir -p "$LOKAL" && chmod 700 "$LOKAL" || exit 1
  NEU_DIR=$LOKAL/.neu.$$
  rm -rf "$NEU_DIR"
  mkdir "$NEU_DIR" || exit 1
  # Manche Dateisysteme (etwa Windows-Laufwerke in WSL2) ignorieren Rechte: dann gar nichts erzeugen.
  if [ "$(rechte "$LOKAL")" != drwx------ ]; then
    ursache "In $LOKAL lassen sich die Dateirechte nicht einschränken." \
      "Das Projekt in ein Linux-Dateisystem legen (unter WSL2 nicht unter /mnt/c)."
    exit 1
  fi

  echo "Erzeuge Zertifikat und Geheimnisse (ohne Netzwerk) ..."
  if ! eingeschraenkt --network none \
    --tmpfs "/arbeit:rw,noexec,nosuid,nodev,size=16m,mode=0700,uid=${BENUTZER%:*},gid=${BENUTZER#*:}" -w /arbeit \
    --mount "type=bind,src=$NEU_DIR,dst=/ausgabe" "$IMAGE" /opt/devcafe/erzeugen.sh; then
    ursache "Zertifikat und Geheimnisse ließen sich nicht erzeugen." "Meldung oben prüfen und demo/demo.sh setup erneut ausführen."
    exit 1
  fi
  for rest in $MATERIAL_DATEIEN; do
    if [ ! -s "$NEU_DIR/$rest" ]; then
      ursache "Die Erzeugung ist unvollständig, es fehlt $rest." "demo/demo.sh setup erneut ausführen."
      exit 1
    fi
  done

  # Das alte Zertifikat vor dem Ersetzen aufheben, falls der Rückbau es braucht.
  merke_ca
  # Erst jetzt an den Zielort: Ein Verzeichnis wird in einem Schritt umbenannt.
  if [ -e "$MATERIAL" ]; then
    ALT_DIR=$LOKAL/.alt.$$
    mv "$MATERIAL" "$ALT_DIR" || exit 1
  fi
  [ ! -e "$MATERIAL" ] && mv "$NEU_DIR" "$MATERIAL" || exit 1
  ANGELEGT=nein
  echo "Fertig: $MATERIAL (nur für deinen Benutzer lesbar). Geheimnisse werden nicht angezeigt."
  if [ -n "$alter_name" ]; then
    echo
    echo "Ersetzt. Die neue Zertifizierungsstelle muss erneut als vertrauenswürdig eingetragen werden."
    echo "Die alte zuvor entfernen, falls sie eingetragen ist:"
    zeige_rueckbau_vertrauen "$alter_name"
  fi
  merke_ca
  zeige_anleitung
}

zeige_anleitung() {
  echo
  echo "Diese Schritte führst du selbst aus; demo.sh ändert weder Hosts-Datei noch Zertifikatsspeicher."
  echo
  echo "1. Hosts-Eintrag (Zweck: die zwei Namen zeigen auf diesen Rechner; die echten Adressen sind solange nicht erreichbar)"
  case "$PLATTFORM" in
    wsl)
      echo "  In WSL2: $(hosts_abhilfe linux)"
      echo "  Unter Windows: $(hosts_abhilfe windows)"
      ;;
    *) echo "  $(hosts_abhilfe "$PLATTFORM")" ;;
  esac
  echo
  echo "2. Zertifikat als vertrauenswürdig eintragen"
  zeige_vertrauen
  echo
  echo "Rückbau, wenn du die Demo nicht mehr brauchst:"
  zeige_rueckbau_hosts
  zeige_rueckbau_vertrauen "$(cat "$MATERIAL/ca-name")"
  echo "  Danach: demo/demo.sh remove"
}

# ---------- start, stop, remove ----------
# Logauszüge ohne Geheimnisse, Codes und Tokens.
schwaerze() {
  local zeile eins="" zwei=""
  [ -r "$MATERIAL/client-secret" ] && eins=$(<"$MATERIAL/client-secret")
  [ -r "$MATERIAL/admin-passwort" ] && zwei=$(<"$MATERIAL/admin-passwort")
  while IFS= read -r zeile; do
    [ -n "$eins" ] && zeile=${zeile//"$eins"/***}
    [ -n "$zwei" ] && zeile=${zeile//"$zwei"/***}
    printf '%s\n' "$zeile"
  done | sed -E 's/((password|passwort|secret|token|code|session_code|id_token_hint)=)[^&" ]+/\1***/g; s/eyJ[A-Za-z0-9._-]+/***/g'
}

staende() {
  local dienst
  for dienst in $DIENSTE; do printf '%s %s  ' "$dienst" "$(zustand "$dienst")"; done
}
alle_gesund() {
  local dienst
  for dienst in $DIENSTE; do [ "$(zustand "$dienst")" = healthy ] || return 1; done
}
vorhandene() {
  local dienst
  for dienst in $DIENSTE; do container_von "$dienst"; done
}

# "compose down" mit gemeldetem Fehlschlag.
entferne_container() {
  local ausgabe
  ausgabe=$(dc down --remove-orphans 2>&1) && return 0
  printf '%s\n' "$ausgabe" | tail -n 8 | schwaerze | sed 's/^/    /' >&2
  ursache "Die Container der Demo ließen sich nicht entfernen." \
    "Meldung oben beheben, dann demo/demo.sh stop ausführen."
  return 1
}

START_PID=""
START_PROTOKOLL=""
# Beendet "compose up" und wartet darauf: Sonst legt es während "compose down" noch Container an.
# TERM, weil Hintergrundprozesse eines Skripts INT ignorieren.
beende_start() {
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
brich_start_ab() {
  # Ein zweites Signal soll das Aufräumen nicht unterbrechen.
  trap '' INT TERM HUP
  echo "Abgebrochen; entferne die gestarteten Container ..." >&2
  beende_start
  entferne_container
  rm -f "$START_PROTOKOLL"
  exit 130
}

melde_start_fehler() { # abgelaufen=ja|nein
  local dienst stand genannt=nein
  if [ "$1" = ja ]; then
    echo "URSACHE: Nach $ZEITLIMIT s nicht bereit." >&2
  else
    echo "URSACHE: Die Dienste ließen sich nicht starten." >&2
  fi
  # Zuerst den Dienst nennen, an dem es hängt.
  for dienst in $DIENSTE; do
    stand=$(zustand "$dienst")
    [ "$stand" = healthy ] && continue
    echo "Dienst $dienst ist nicht bereit (Zustand: $stand)." >&2
    echo "Logauszug (Dienst $dienst):" >&2
    dc logs --no-color --no-log-prefix --tail 20 "$dienst" 2>&1 | schwaerze | sed 's/^/    /' >&2
    genannt=ja
    break
  done
  if [ "$genannt" = nein ] || [ "$1" = nein ]; then
    echo "Meldung von Docker Compose:" >&2
    tail -n 8 "$START_PROTOKOLL" | schwaerze | sed 's/^/    /' >&2
  fi
  echo "  ABHILFE: Meldung oben beheben und demo/demo.sh start erneut ausführen." >&2
}

starte_dienste() {
  local beginn=$SECONDS gemeldet=0 dauer abgelaufen=nein status=0
  START_PROTOKOLL=$(mktemp "${TMPDIR:-/tmp}/devcafe-start.XXXXXX") || exit 1
  trap brich_start_ab INT TERM HUP
  echo "Starte die Dienste (höchstens $ZEITLIMIT s) ..."
  dc_ersetze up -d --pull never --no-build --remove-orphans --wait --wait-timeout "$ZEITLIMIT" >"$START_PROTOKOLL" 2>&1 &
  START_PID=$!
  while kill -0 "$START_PID" 2>/dev/null; do
    sleep 1
    dauer=$((SECONDS - beginn))
    # --wait-timeout gilt nicht für das Warten auf abhängige Dienste, deshalb zusätzlich eine eigene Grenze.
    if [ "$dauer" -ge "$ZEITLIMIT" ]; then
      abgelaufen=ja
      beende_start
      break
    fi
    if [ $((dauer - gemeldet)) -ge 5 ]; then
      gemeldet=$dauer
      echo "  ... $dauer s: $(staende)"
    fi
  done
  if [ -n "$START_PID" ]; then
    wait "$START_PID" || status=$?
    START_PID=""
  fi
  if [ "$abgelaufen" = ja ] || [ "$status" -ne 0 ]; then
    melde_start_fehler "$abgelaufen"
    entferne_container
    rm -f "$START_PROTOKOLL"
    exit 1
  fi
  trap - INT TERM HUP
  rm -f "$START_PROTOKOLL"
  echo "Bereit nach $((SECONDS - beginn)) s."
  zeige_bereit
}

# Dienste, deren Container nicht das zuletzt gebaute Image nutzen.
veraltete_dienste() {
  local dienst
  for dienst in $DIENSTE; do
    [ "$(docker inspect -f '{{.Image}}' "$(container_von "$dienst")" 2>/dev/null)" = \
      "$(docker image inspect -f '{{.Id}}' "devcafe-demo/$dienst:lokal" 2>/dev/null)" ] || printf ' %s' "$dienst"
  done
}

zeige_bereit() {
  echo "  Identity Server: https://login.example.com/realms/devcafe (Benutzer siehe demo/keycloak/README.md)"
  echo "  https://app.example.com zeigt die vorläufige Testseite aus T-022; Library und Client folgen."
  echo "  Beenden mit: demo/demo.sh stop"
}

befehl_start() {
  local rechner=ja laeuft="" veraltet=""
  case "$#:${1:-}" in
    0:) ;;
    1:--ohne-rechnerpruefung) rechner=nein ;;
    *) aufruf >&2; exit 2 ;;
  esac
  pruefe_docker
  pruefe_compose
  [ "$DOCKER_DA" = ja ] && ermittle_benutzer
  pruefe_einstellungen
  if [ "$rechner" = ja ]; then
    pruefe_hosts
  else
    echo "WARNUNG: --ohne-rechnerpruefung: Hosts-Eintrag und Vertrauen in das Zertifikat werden NICHT geprüft." >&2
    echo "WARNUNG: Ein Browser auf diesem Rechner erreicht die Demo so womöglich nicht. Nur für automatische Tests." >&2
  fi
  eigener_eingang || pruefe_port
  pruefe_material
  pruefe_images
  [ "$rechner" = ja ] && pruefe_vertrauen
  if [ "$ANZAHL" -gt 0 ]; then
    echo "Start abgebrochen: $ANZAHL Voraussetzung(en) fehlen." >&2
    exit 1
  fi
  if [ "$MATERIAL_GEPRUEFT" != ja ]; then
    echo "Start abgebrochen: Das Zertifikat wurde nicht geprüft." >&2
    exit 1
  fi
  echo "Alle Voraussetzungen sind erfüllt."
  [ "$rechner" = ja ] && [ "$PLATTFORM" = linux ] &&
    echo "Hinweis: Chrome und Firefox nutzen eigene Speicher, die nicht geprüft werden (siehe demo/demo.sh setup)."
  # Der Testmodus ersetzt Prüfquellen: Er darf nie Dienste starten.
  if [ "$TESTMODUS" = ja ]; then
    echo "Testmodus: Es werden keine Dienste gestartet." >&2
    exit 3
  fi

  if alle_gesund; then
    laeuft=$(docker inspect -f '{{range .Config.Env}}{{println .}}{{end}}' "$(container_von keycloak)" |
      sed -n 's/^DEMO_ACCESS_TOKEN_SEKUNDEN=//p')
    if [ "$laeuft" != "$SEKUNDEN" ]; then
      ursache "Die Demo läuft bereits mit einer Laufzeit von $laeuft s statt $SEKUNDEN s." \
        "demo/demo.sh stop, danach erneut starten."
      exit 1
    fi
    veraltet=$(veraltete_dienste)
    if [ -n "$veraltet" ]; then
      ursache "Die Demo läuft bereits, aber mit älteren Images:$veraltet. Seit dem Start wurde neu gebaut." \
        "demo/demo.sh stop, danach erneut starten."
      exit 1
    fi
    echo "Die Demo läuft bereits und ist bereit. Neu starten (Ausgangszustand): demo/demo.sh stop, dann start."
    zeige_bereit
    return 0
  fi
  # Reste eines früheren Laufs entfernen, damit der Ausgangszustand sicher ist.
  if [ -n "$(vorhandene)" ]; then
    entferne_container || exit 1
  fi
  starte_dienste
}

befehl_stop() {
  if [ "$TESTMODUS" = ja ]; then
    echo "Testmodus: Es werden keine Dienste angehalten."
    return 0
  fi
  pruefe_docker
  pruefe_compose
  [ "$ANZAHL" -eq 0 ] || exit 1
  if ! dc down --remove-orphans; then
    ursache "Die Dienste ließen sich nicht anhalten." "Meldung oben beheben und erneut versuchen."
    exit 1
  fi
  echo "Angehalten. Der nächste Start beginnt wieder im Ausgangszustand."
}

# Container, Netze und die selbst gebauten Images der Demo entfernen.
entferne_docker() {
  local image
  if [ "$TESTMODUS" = ja ]; then
    echo "  Testmodus: Container und Images bleiben unberührt."
    return 0
  fi
  if ! docker version >/dev/null 2>&1 || ! docker compose version >/dev/null 2>&1; then
    echo "  Docker ist nicht erreichbar. Später selbst entfernen: docker compose -p $PROJEKT down; docker image rm $IMAGE $IMAGES_DIENSTE"
    return 0
  fi
  dc down --remove-orphans || { echo "Container ließen sich nicht entfernen." >&2; exit 1; }
  for image in $IMAGES_DIENSTE $IMAGE; do
    docker image inspect "$image" >/dev/null 2>&1 || continue
    docker image rm "$image" >/dev/null || { echo "Image $image ließ sich nicht entfernen." >&2; exit 1; }
    echo "  Image entfernt: $image"
  done
}

befehl_remove() {
  local name="" eintrag
  if [ ! -d "$LOKAL" ]; then
    echo "Nichts zu löschen: $LOKAL gibt es nicht."
  fi
  [ -r "$MATERIAL/ca-name" ] && name=$(cat "$MATERIAL/ca-name")
  echo "Container, Netze und Images der Demo:"
  entferne_docker
  merke_ca
  echo "Rückbau von Hand; demo.sh ändert weder Hosts-Datei noch Zertifikatsspeicher:"
  zeige_rueckbau_hosts
  local kopie behalten=nein
  if braucht_ca_kopie; then
    # Jede je eingetragene Stelle, deren Zertifikat noch aufgehoben ist.
    for kopie in "$RUECKBAU"/*.crt; do
      [ -s "$kopie" ] || continue
      behalten=ja
      kopie=${kopie##*/}
      zeige_rueckbau_vertrauen "$(printf '%s' "${kopie%.crt}" | tr '_' ' ')"
    done
  fi
  [ "$behalten" = ja ] || zeige_rueckbau_vertrauen "${name:-DevCafe Demo CA ...}"
  [ -d "$LOKAL" ] || return 0
  echo
  echo "Ich lösche aus $LOKAL:"
  # Nur Eigenes löschen: Die Variable DEMO_LOKAL_VERZEICHNIS kann auf ein fremdes Verzeichnis zeigen.
  for eintrag in "$MATERIAL" "$LOKAL"/.neu.* "$LOKAL"/.alt.*; do
    [ -e "$eintrag" ] || continue
    find "$eintrag" -print | sed 's/^/  /'
    rm -rf "$eintrag"
  done
  if rmdir "$LOKAL" 2>/dev/null; then
    echo "  $LOKAL"
    return 0
  fi
  if [ "$behalten" = ja ]; then
    echo
    echo "Es bleibt: $RUECKBAU (nur öffentliche Zertifikate, keine Schlüssel). Die Befehle oben brauchen sie."
    echo "Nach dem Entfernen des Vertrauens selbst löschen: rm -r '$RUECKBAU' && rmdir '$LOKAL'"
    [ "$(ls -A "$LOKAL")" = rueckbau ] && return 0
  fi
  echo "Nicht gelöscht, weil nicht von demo.sh angelegt: $(ls -A "$LOKAL" | grep -vx rueckbau | tr '\n' ' ')" >&2
  exit 1
}

befehl=${1:-}
[ $# -gt 0 ] && shift
case "$befehl" in
  setup) befehl_setup "$@" ;;
  start) befehl_start "$@" ;;
  stop) [ $# -eq 0 ] || { aufruf >&2; exit 2; }; befehl_stop ;;
  remove) [ $# -eq 0 ] || { aufruf >&2; exit 2; }; befehl_remove ;;
  -h | --help | help) aufruf ;;
  *) aufruf >&2; exit 2 ;;
esac
