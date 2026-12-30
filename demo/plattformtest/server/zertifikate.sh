#!/bin/sh
# Erzeugt in jedem neuen Container eigene Zertifikate. Kein privater Schlüssel verlässt den Container.
set -eu
umask 077
[ -f /zert/server.crt ] && exit 0
mkdir -p /zert
cd /zert

# Name Constraints: Diese Zertifizierungsstelle darf nur die zwei Demo-Hostnamen bestätigen.
cat > ca.cnf <<'X'
[req]
distinguished_name=dn
prompt=no
x509_extensions=ca
[dn]
CN=DevCafe BFF Plattformtest (lokal)
[ca]
basicConstraints=critical,CA:TRUE,pathlen:0
keyUsage=critical,keyCertSign
subjectKeyIdentifier=hash
nameConstraints=critical,permitted;DNS:app.example.com,permitted;DNS:login.example.com
X
openssl req -x509 -newkey rsa:2048 -nodes -sha256 -days 7 -config ca.cnf -keyout ca.key -out ca.crt 2>/dev/null

ausstellen() { # Dateiname, Hostnamen
  {
    echo 'basicConstraints=critical,CA:FALSE'
    echo 'keyUsage=critical,digitalSignature,keyEncipherment'
    echo 'extendedKeyUsage=serverAuth'
    echo 'authorityKeyIdentifier=keyid'
    echo "subjectAltName=$2"
  } > "$1.cnf"
  openssl req -newkey rsa:2048 -nodes -sha256 -subj "/O=DevCafe Plattformtest" -keyout "$1.key" -out "$1.csr" 2>/dev/null
  openssl x509 -req -in "$1.csr" -CA ca.crt -CAkey ca.key -CAcreateserial -days 7 -sha256 -extfile "$1.cnf" -out "$1.crt" 2>/dev/null
}
ausstellen server "DNS:app.example.com,DNS:login.example.com"
# Gegenprobe: Dieses Zertifikat verletzt die Einschränkung und muss überall abgelehnt werden.
ausstellen verboten "DNS:verboten.example.org"

# Ohne diesen Schlüssel kann niemand weitere Zertifikate ausstellen.
rm -f ca.key verboten.key ./*.csr ./*.cnf ./*.srl
