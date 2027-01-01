#!/bin/sh
# Läuft im Container ohne Netzwerk. /arbeit ist ein flüchtiges tmpfs, /ausgabe ein Verzeichnis auf dem Rechner.
set -eu
umask 077
. /opt/devcafe/funktionen.sh
material_erzeugen /arbeit /ausgabe
