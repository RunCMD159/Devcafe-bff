#!/bin/bash
# Reads the secrets from the mounted files and starts Keycloak.
# Keycloak accepts both values only as environment variables. This way they appear neither in "docker inspect" nor in
# the Compose configuration or on a command line. They stay readable in the environment of the Keycloak process
# (/proc in the container): only for the same user and for administrators of the machine, who can read the files anyway.
set -eu
umask 077

DEMO_CLIENT_SECRET=$(</run/secrets/client_secret)
KC_BOOTSTRAP_ADMIN_PASSWORD=$(</run/secrets/admin_password)
[ -n "$DEMO_CLIENT_SECRET" ] && [ -n "$KC_BOOTSTRAP_ADMIN_PASSWORD" ] || { echo "Secrets are missing." >&2; exit 1; }
# Administration is reachable only inside this container, never through the gateway.
KC_BOOTSTRAP_ADMIN_USERNAME=demo-admin
export DEMO_CLIENT_SECRET KC_BOOTSTRAP_ADMIN_USERNAME KC_BOOTSTRAP_ADMIN_PASSWORD

# data/ is an empty tmpfs: the realm is read in anew at every start.
mkdir -p /opt/keycloak/data/import
cp /opt/devcafe/realm-devcafe.json /opt/keycloak/data/import/

exec /opt/keycloak/bin/kc.sh "$@"
