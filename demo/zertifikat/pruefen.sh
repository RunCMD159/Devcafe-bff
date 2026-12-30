#!/bin/sh
# Prüft vorhandenes Material unter /material (nur lesend, ohne Netzwerk). Nennt höchstens eine Ursache.
# Status: 0 = in Ordnung, 10 = Ursache steht in der Ausgabe, alles andere = Prüfung nicht möglich.
set -u
. /opt/devcafe/funktionen.sh
M=/material
# Kürzere Restlaufzeit reicht nicht sicher für eine Vorführung samt Vorbereitung.
MINDEST_SEKUNDEN=86400

ursache() {
  echo "$1"
  exit 10
}
sekunden() { # Zertifikat, -startdate|-enddate
  date -u -d "$(openssl x509 -in "$1" -noout -dateopt iso_8601 "$2" | sed 's/^[^=]*=//; s/Z$//')" +%s
}
fingerabdruck() { openssl x509 -in "$1" -noout -fingerprint -sha256; }

for c in ca server; do
  openssl x509 -in $M/$c.crt -noout 2>/dev/null || ursache "Zertifikat $c.crt ist beschädigt oder nicht lesbar."
done
openssl pkey -in $M/server.key -noout 2>/dev/null || ursache "Privater Schlüssel server.key ist beschädigt oder nicht lesbar."

for c in ca server; do
  openssl x509 -in $M/$c.crt -noout -checkend 0 >/dev/null || ursache "Das Zertifikat ist abgelaufen."
done
for c in ca server; do
  openssl x509 -in $M/$c.crt -noout -checkend $MINDEST_SEKUNDEN >/dev/null ||
    ursache "Das Zertifikat läuft in weniger als 24 Stunden ab."
done

[ "$(openssl pkey -in $M/server.key -pubout 2>/dev/null)" = "$(openssl x509 -in $M/server.crt -noout -pubkey)" ] ||
  ursache "Serverzertifikat und privater Schlüssel passen nicht zusammen."
for n in app.example.com login.example.com; do
  openssl verify -purpose sslserver -verify_hostname "$n" -CAfile $M/ca.crt $M/server.crt >/dev/null 2>&1 ||
    ursache "Das Serverzertifikat passt nicht zur Zertifizierungsstelle oder nicht zu $n."
done
for c in ca server; do
  [ $(($(sekunden $M/$c.crt -enddate) - $(sekunden $M/$c.crt -startdate))) -le $((90 * 86400)) ] ||
    ursache "Das Zertifikat $c.crt gilt länger als 90 Tage."
done

regel=$(openssl x509 -in $M/ca.crt -noout -ext nameConstraints | sed 's/^ *//; s/ *$//; /^$/d' | tr '\n' ' ')
[ "$regel" = "X509v3 Name Constraints: critical Permitted: DNS:app.example.com DNS:login.example.com Excluded: IP:0.0.0.0/0.0.0.0 IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0 " ] ||
  ursache "Die Zertifizierungsstelle hat nicht die erwartete Namenseinschränkung."
[ "$(openssl x509 -in $M/ca.crt -noout -subject -nameopt multiline | sed -n 's/^ *commonName *= //p')" = "$(cat $M/ca-name)" ] ||
  ursache "Der Name in ca-name passt nicht zur Zertifizierungsstelle."

im_truststore=$(keytool -J-XX:-UsePerfData -list -rfc -keystore $M/truststore.p12 -storetype PKCS12 -storepass unbenutzt 2>/dev/null |
  openssl x509 -noout -fingerprint -sha256 2>/dev/null)
[ "$im_truststore" = "$(fingerabdruck $M/server.crt)" ] ||
  ursache "Der Truststore für Java passt nicht zum Serverzertifikat."

for f in client-secret admin-passwort; do
  grep -qxE '[0-9a-f]{64}' $M/$f || ursache "Das Geheimnis in $f ist unvollständig."
done
exit 0
