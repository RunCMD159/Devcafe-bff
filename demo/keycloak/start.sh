#!/bin/bash
# Liest die Geheimnisse aus den eingebundenen Dateien und startet Keycloak.
# Keycloak nimmt beide Werte nur als Umgebungsvariable. So stehen sie weder in "docker inspect" noch in der
# Compose-Konfiguration oder auf einer Befehlszeile. Lesbar bleiben sie in der Umgebung des Keycloak-Prozesses
# (/proc im Container): nur für denselben Benutzer und für Administratoren des Rechners, die die Dateien ohnehin lesen.
set -eu
umask 077

DEMO_CLIENT_SECRET=$(</run/secrets/client_secret)
KC_BOOTSTRAP_ADMIN_PASSWORD=$(</run/secrets/admin_passwort)
[ -n "$DEMO_CLIENT_SECRET" ] && [ -n "$KC_BOOTSTRAP_ADMIN_PASSWORD" ] || { echo "Geheimnisse fehlen." >&2; exit 1; }
# Die Verwaltung ist nur innerhalb dieses Containers erreichbar, nie über den Eingang.
KC_BOOTSTRAP_ADMIN_USERNAME=demo-admin
export DEMO_CLIENT_SECRET KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD

# data/ ist ein leeres tmpfs: Der Realm wird bei jedem Start neu eingelesen.
mkdir -p /opt/keycloak/data/import
cp /opt/devcafe/realm-devcafe.json /opt/keycloak/data/import/

exec /opt/keycloak/bin/kc.sh "$@"
