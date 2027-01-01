#!/bin/sh
# Runs in the image of the certificate generation: /material (read-only) is the result of "demo.sh setup",
# /out takes extra material for the further checks. Output: per check "OK ..." or "FAIL ...".
set -u
umask 077
. /opt/devcafe/functions.sh

ok() { echo "OK $1"; }
fail() { echo "FAIL $1${2:+: $2}"; }
check() { # Name, command ...
  name=$1
  shift
  if out=$("$@" 2>&1); then ok "$name"; else fail "$name" "$(echo "$out" | tail -n 2 | tr '\n' ' ')"; fi
}
assert_rejected() { # Name, expected reason, certificate, CA
  if out=$(openssl verify -purpose sslserver -CAfile "$4" "$3" 2>&1); then
    fail "$1" "accepted"
  elif echo "$out" | grep -q "$2"; then
    ok "$1"
  else
    fail "$1" "other reason: $(echo "$out" | tr '\n' ' ')"
  fi
}
seconds() { # Zertifikat, -startdate|-enddate
  date -u -d "$(openssl x509 -in "$1" -noout -dateopt iso_8601 "$2" | sed 's/^[^=]*=//; s/Z$//')" +%s
}

M=/material
for c in ca server; do
  elapsed=$(($(seconds $M/$c.crt -enddate) - $(seconds $M/$c.crt -startdate)))
  if [ "$elapsed" -gt 0 ] && [ "$elapsed" -le $((90 * 86400)) ]; then
    ok "NFR-013: $c.crt is valid for at most 90 days"
  else fail "NFR-013: $c.crt is valid for at most 90 days" "$elapsed seconds"; fi
done

rule=$(openssl x509 -in $M/ca.crt -noout -ext nameConstraints)
expected='X509v3 Name Constraints: critical
Permitted:
DNS:app.example.com
DNS:login.example.com
Excluded:
IP:0.0.0.0/0.0.0.0
IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0'
if [ "$(echo "$rule" | sed 's/^ *//; s/ *$//; /^$/d')" = "$expected" ]; then
  ok "NFR-013: critical name constraints exactly for the two demo names, IP addresses excluded"
else fail "NFR-013: critical name constraints exactly for the two demo names, IP addresses excluded" "$(echo "$rule" | tr '\n' ' ')"; fi

san=$(openssl x509 -in $M/server.crt -noout -ext subjectAltName | sed -n '2s/^ *//p')
if [ "$san" = "DNS:app.example.com, DNS:login.example.com" ]; then ok "NFR-013: server certificate names exactly the two demo names"
else fail "NFR-013: server certificate names exactly the two demo names" "$san"; fi
for n in app.example.com login.example.com; do
  check "NFR-013: OpenSSL accepts $n" openssl verify -purpose sslserver -verify_hostname "$n" -CAfile $M/ca.crt $M/server.crt
done

# Extra material: own certificate authority from the same building blocks; before its key is deleted, the certificates
# that have to be rejected everywhere are created.
Z=/out/extra
A=/tmp/a
mkdir -p $Z $A
generate_ca $A
issue_certificate $A server "$SERVER_NAMES"
issue_certificate $A foreign "DNS:evil.example.org"
issue_certificate $A ip "IP:127.0.0.1"
issue_certificate $A mixed "DNS:app.example.com,DNS:evil.example.org"
issue_certificate $A subdomain "DNS:x.app.example.com"
rm -f $A/ca.key
assert_rejected "NFR-013: OpenSSL rejects a certificate of the same authority for a foreign name" "permitted subtree" $A/foreign.crt $A/ca.crt
assert_rejected "NFR-013: OpenSSL rejects a certificate of the same authority for an IP address" "excluded subtree" $A/ip.crt $A/ca.crt
assert_rejected "NFR-013: OpenSSL rejects a certificate with an allowed and a foreign name" "permitted subtree" $A/mixed.crt $A/ca.crt
check "NFR-013: known limit, the authority can certify subdomains of the demo names" \
  openssl verify -purpose sslserver -verify_hostname x.app.example.com -CAfile $A/ca.crt $A/subdomain.crt
generate_truststore $A/server.crt $Z/truststore.p12
for n in ca server foreign ip mixed; do cp $A/$n.crt $Z/; done
for n in server foreign ip mixed; do cp $A/$n.key $Z/; done

# Unusable material for the checks of the prerequisites.
for case_name in expired soon; do
  F=/out/$case_name
  W=/tmp/$case_name
  mkdir -p $F $W
  if [ $case_name = expired ]; then VALIDITY="-not_before 20200101000000Z -not_after 20200301000000Z"
  else VALIDITY="-not_after $(date -u -d "@$(($(date +%s) + 3600))" +%Y%m%d%H%M%SZ)"; fi
  generate_material $W $F
done

# The key of the authority: neither in the result nor in the image.
check "NFR-012: exactly one private key in the result" \
  sh -c '[ "$(grep -l "PRIVATE KEY" /material/* | tr "\n" " ")" = "/material/server.key " ]'
if [ "$(openssl pkey -in $M/server.key -pubout)" != "$(openssl x509 -in $M/ca.crt -noout -pubkey)" ]; then
  ok "NFR-012: the key in the result is not the key of the certificate authority"
else fail "NFR-012: the key in the result is not the key of the certificate authority"; fi
findings=$(find / -xdev \( -path /proc -o -path /sys -o -path /dev -o -path /tmp -o -path /out -o -path /material \) -prune -o \
  -type f -size -2048k -print 2>/dev/null | xargs grep -lI -e '-----BEGIN [A-Z ]*PRIVATE KEY-----' 2>/dev/null)
if [ -z "$findings" ]; then ok "NFR-012: no private key in the image"; else fail "NFR-012: no private key in the image" "$findings"; fi
if [ "$(cat $M/client-secret)" != "$(cat $M/admin-password)" ] &&
  grep -qxE '[0-9a-f]{64}' $M/client-secret && grep -qxE '[0-9a-f]{64}' $M/admin-password; then
  ok "NFR-012: client secret and admin password are different random values with 256 bit"
else fail "NFR-012: client secret and admin password are different random values with 256 bit"; fi
echo "EOF certificate"
