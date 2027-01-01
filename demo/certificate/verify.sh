#!/bin/sh
# Verifies existing material under /material (read-only, without network). Names at most one cause.
# Status: 0 = fine, 10 = the cause is in the output, anything else = verification not possible.
set -u
. /opt/devcafe/functions.sh
M=/material
# A shorter remaining lifetime is not enough for a presentation including preparation.
MIN_SECONDS=86400

cause() {
  echo "$1"
  exit 10
}
seconds() { # certificate, -startdate|-enddate
  date -u -d "$(openssl x509 -in "$1" -noout -dateopt iso_8601 "$2" | sed 's/^[^=]*=//; s/Z$//')" +%s
}
fingerprint() { openssl x509 -in "$1" -noout -fingerprint -sha256; }

for c in ca server; do
  openssl x509 -in $M/$c.crt -noout 2>/dev/null || cause "Zertifikat $c.crt ist beschädigt oder nicht lesbar."
done
openssl pkey -in $M/server.key -noout 2>/dev/null || cause "Privater Schlüssel server.key ist beschädigt oder nicht lesbar."

for c in ca server; do
  openssl x509 -in $M/$c.crt -noout -checkend 0 >/dev/null || cause "Das Zertifikat ist abgelaufen."
done
for c in ca server; do
  openssl x509 -in $M/$c.crt -noout -checkend $MIN_SECONDS >/dev/null ||
    cause "Das Zertifikat läuft in weniger als 24 Stunden ab."
done

[ "$(openssl pkey -in $M/server.key -pubout 2>/dev/null)" = "$(openssl x509 -in $M/server.crt -noout -pubkey)" ] ||
  cause "Serverzertifikat und privater Schlüssel passen nicht zusammen."
for n in app.example.com login.example.com; do
  openssl verify -purpose sslserver -verify_hostname "$n" -CAfile $M/ca.crt $M/server.crt >/dev/null 2>&1 ||
    cause "Das Serverzertifikat passt nicht zur Zertifizierungsstelle oder nicht zu $n."
done
for c in ca server; do
  [ $(($(seconds $M/$c.crt -enddate) - $(seconds $M/$c.crt -startdate))) -le $((90 * 86400)) ] ||
    cause "Das Zertifikat $c.crt gilt länger als 90 Tage."
done

rule=$(openssl x509 -in $M/ca.crt -noout -ext nameConstraints | sed 's/^ *//; s/ *$//; /^$/d' | tr '\n' ' ')
[ "$rule" = "X509v3 Name Constraints: critical Permitted: DNS:app.example.com DNS:login.example.com Excluded: IP:0.0.0.0/0.0.0.0 IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0 " ] ||
  cause "Die Zertifizierungsstelle hat nicht die erwartete Namenseinschränkung."
[ "$(openssl x509 -in $M/ca.crt -noout -subject -nameopt multiline | sed -n 's/^ *commonName *= //p')" = "$(cat $M/ca-name)" ] ||
  cause "Der Name in ca-name passt nicht zur Zertifizierungsstelle."

in_truststore=$(keytool -J-XX:-UsePerfData -list -rfc -keystore $M/truststore.p12 -storetype PKCS12 -storepass unused 2>/dev/null |
  openssl x509 -noout -fingerprint -sha256 2>/dev/null)
[ "$in_truststore" = "$(fingerprint $M/server.crt)" ] ||
  cause "Der Truststore für Java passt nicht zum Serverzertifikat."

for f in client-secret admin-password; do
  grep -qxE '[0-9a-f]{64}' $M/$f || cause "Das Geheimnis in $f ist unvollständig."
done
exit 0
