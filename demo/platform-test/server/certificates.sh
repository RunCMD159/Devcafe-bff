#!/bin/sh
# Generates separate certificates in every new container. No private key ever leaves the container.
set -eu
umask 077
[ -f /zert/server.crt ] && exit 0
mkdir -p /zert
cd /zert

# Name constraints: this certificate authority may only vouch for the two demo hostnames.
cat > ca.cnf <<'X'
[req]
distinguished_name=dn
prompt=no
x509_extensions=ca
[dn]
CN=DevCafe BFF Platform Test (local)
[ca]
basicConstraints=critical,CA:TRUE,pathlen:0
keyUsage=critical,keyCertSign
subjectKeyIdentifier=hash
nameConstraints=critical,permitted;DNS:app.example.com,permitted;DNS:login.example.com
X
openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 7 -config ca.cnf -keyout ca.key -out ca.crt 2>/dev/null

issue() { # file name, hostnames
  {
    echo 'basicConstraints=critical,CA:FALSE'
    echo 'keyUsage=critical,digitalSignature,keyEncipherment'
    echo 'extendedKeyUsage=serverAuth'
    echo 'authorityKeyIdentifier=keyid'
    echo "subjectAltName=$2"
  } > "$1.cnf"
  openssl req -newkey rsa:2048 -nodes -sha256 -subj "/O=DevCafe Platform Test" -keyout "$1.key" -out "$1.csr" 2>/dev/null
  openssl x509 -req -in "$1.csr" -CA ca.crt -CAkey ca.key -CAcreateserial -days 7 -sha256 -extfile "$1.cnf" -out "$1.crt" 2>/dev/null
}
issue server "DNS:app.example.com,DNS:login.example.com"
# Counter-check: this certificate violates the constraint and must be rejected everywhere.
issue forbidden "DNS:forbidden.example.org"

# Without this key nobody can issue further certificates.
rm -f ca.key forbidden.key ./*.csr ./*.cnf ./*.srl
