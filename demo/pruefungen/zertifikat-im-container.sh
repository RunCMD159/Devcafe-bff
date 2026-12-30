#!/bin/sh
# Läuft im Image der Zertifikatserzeugung: /material (nur lesend) ist das Ergebnis von "demo.sh setup",
# /aus nimmt Zusatzmaterial für die weiteren Prüfungen auf. Ausgabe: je Prüfung "OK ..." oder "FEHLER ...".
set -u
umask 077
. /opt/devcafe/funktionen.sh

ok() { echo "OK $1"; }
fehlt() { echo "FEHLER $1${2:+: $2}"; }
pruefe() { # Name, Befehl ...
  name=$1
  shift
  if aus=$("$@" 2>&1); then ok "$name"; else fehlt "$name" "$(echo "$aus" | tail -n 2 | tr '\n' ' ')"; fi
}
lehnt_ab() { # Name, erwarteter Grund, Zertifikat, CA
  if aus=$(openssl verify -purpose sslserver -CAfile "$4" "$3" 2>&1); then
    fehlt "$1" "angenommen"
  elif echo "$aus" | grep -q "$2"; then
    ok "$1"
  else
    fehlt "$1" "anderer Grund: $(echo "$aus" | tr '\n' ' ')"
  fi
}
sekunden() { # Zertifikat, -startdate|-enddate
  date -u -d "$(openssl x509 -in "$1" -noout -dateopt iso_8601 "$2" | sed 's/^[^=]*=//; s/Z$//')" +%s
}

M=/material
for c in ca server; do
  dauer=$(($(sekunden $M/$c.crt -enddate) - $(sekunden $M/$c.crt -startdate)))
  if [ "$dauer" -gt 0 ] && [ "$dauer" -le $((90 * 86400)) ]; then
    ok "NFR-013: $c.crt gilt höchstens 90 Tage"
  else fehlt "NFR-013: $c.crt gilt höchstens 90 Tage" "$dauer Sekunden"; fi
done

regel=$(openssl x509 -in $M/ca.crt -noout -ext nameConstraints)
erwartet='X509v3 Name Constraints: critical
Permitted:
DNS:app.example.com
DNS:login.example.com
Excluded:
IP:0.0.0.0/0.0.0.0
IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0'
if [ "$(echo "$regel" | sed 's/^ *//; s/ *$//; /^$/d')" = "$erwartet" ]; then
  ok "NFR-013: kritische Name Constraints genau für die zwei Demo-Namen, IP-Adressen ausgeschlossen"
else fehlt "NFR-013: kritische Name Constraints genau für die zwei Demo-Namen, IP-Adressen ausgeschlossen" "$(echo "$regel" | tr '\n' ' ')"; fi

san=$(openssl x509 -in $M/server.crt -noout -ext subjectAltName | sed -n '2s/^ *//p')
if [ "$san" = "DNS:app.example.com, DNS:login.example.com" ]; then ok "NFR-013: Serverzertifikat nennt genau die zwei Demo-Namen"
else fehlt "NFR-013: Serverzertifikat nennt genau die zwei Demo-Namen" "$san"; fi
for n in app.example.com login.example.com; do
  pruefe "NFR-013: OpenSSL nimmt $n an" openssl verify -purpose sslserver -verify_hostname "$n" -CAfile $M/ca.crt $M/server.crt
done

# Zusatzmaterial: eigene Zertifizierungsstelle aus denselben Bausteinen; vor dem Löschen ihres Schlüssels
# entstehen die Zertifikate, die überall abgelehnt werden müssen.
Z=/aus/zusatz
A=/tmp/a
mkdir -p $Z $A
ca_erzeugen $A
zertifikat_ausstellen $A server "$SERVER_NAMEN"
zertifikat_ausstellen $A fremd "DNS:boese.example.org"
zertifikat_ausstellen $A ip "IP:127.0.0.1"
zertifikat_ausstellen $A gemischt "DNS:app.example.com,DNS:boese.example.org"
zertifikat_ausstellen $A unter "DNS:x.app.example.com"
rm -f $A/ca.key
lehnt_ab "NFR-013: OpenSSL lehnt ein Zertifikat derselben Stelle für einen fremden Namen ab" "permitted subtree" $A/fremd.crt $A/ca.crt
lehnt_ab "NFR-013: OpenSSL lehnt ein Zertifikat derselben Stelle für eine IP-Adresse ab" "excluded subtree" $A/ip.crt $A/ca.crt
lehnt_ab "NFR-013: OpenSSL lehnt ein Zertifikat mit erlaubtem und fremdem Namen ab" "permitted subtree" $A/gemischt.crt $A/ca.crt
pruefe "NFR-013: Bekannte Grenze, Unterdomänen der Demo-Namen kann die Stelle bestätigen" \
  openssl verify -purpose sslserver -verify_hostname x.app.example.com -CAfile $A/ca.crt $A/unter.crt
truststore_erzeugen $A/server.crt $Z/truststore.p12
for n in ca server fremd ip gemischt; do cp $A/$n.crt $Z/; done
for n in server fremd ip gemischt; do cp $A/$n.key $Z/; done

# Unbrauchbares Material für die Prüfungen der Voraussetzungen.
for fall in abgelaufen bald; do
  F=/aus/$fall
  W=/tmp/$fall
  mkdir -p $F $W
  if [ $fall = abgelaufen ]; then GUELTIGKEIT="-not_before 20200101000000Z -not_after 20200301000000Z"
  else GUELTIGKEIT="-not_after $(date -u -d "@$(($(date +%s) + 3600))" +%Y%m%d%H%M%SZ)"; fi
  material_erzeugen $W $F
done

# Der Schlüssel der Stelle: nicht im Ergebnis und nicht im Image.
pruefe "NFR-012: genau ein privater Schlüssel im Ergebnis" \
  sh -c '[ "$(grep -l "PRIVATE KEY" /material/* | tr "\n" " ")" = "/material/server.key " ]'
if [ "$(openssl pkey -in $M/server.key -pubout)" != "$(openssl x509 -in $M/ca.crt -noout -pubkey)" ]; then
  ok "NFR-012: der Schlüssel im Ergebnis ist nicht der Schlüssel der Zertifizierungsstelle"
else fehlt "NFR-012: der Schlüssel im Ergebnis ist nicht der Schlüssel der Zertifizierungsstelle"; fi
funde=$(find / -xdev \( -path /proc -o -path /sys -o -path /dev -o -path /tmp -o -path /aus -o -path /material \) -prune -o \
  -type f -size -2048k -print 2>/dev/null | xargs grep -lI -e '-----BEGIN [A-Z ]*PRIVATE KEY-----' 2>/dev/null)
if [ -z "$funde" ]; then ok "NFR-012: kein privater Schlüssel im Image"; else fehlt "NFR-012: kein privater Schlüssel im Image" "$funde"; fi
if [ "$(cat $M/client-secret)" != "$(cat $M/admin-passwort)" ] &&
  grep -qxE '[0-9a-f]{64}' $M/client-secret && grep -qxE '[0-9a-f]{64}' $M/admin-passwort; then
  ok "NFR-012: Client-Secret und Admin-Passwort sind verschiedene Zufallswerte mit 256 Bit"
else fehlt "NFR-012: Client-Secret und Admin-Passwort sind verschiedene Zufallswerte mit 256 Bit"; fi
echo "ENDE zertifikat"
