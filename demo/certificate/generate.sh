#!/bin/sh
# Runs in the container without network. /work is a volatile tmpfs, /output a directory on the machine.
set -eu
umask 077
. /opt/devcafe/functions.sh
generate_material /work /output
