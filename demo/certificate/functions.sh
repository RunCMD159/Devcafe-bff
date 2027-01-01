# Building blocks for the certificate material (NFR-012, NFR-013). Included via ". functions.sh", by generate.sh in the
# container and by the checks. Writes only into the given directories.

MATERIAL_FILES="ca.crt ca-name server.crt server.key truststore.p12 client-secret admin-password"
VALIDITY="-days 90"
SERVER_NAMES="DNS:app.example.com,DNS:login.example.com"
# The certificate authority may only certify the two demo host names. IP addresses are explicitly excluded: a
# constraint for DNS names only would otherwise allow arbitrary IP addresses.
NAME_CONSTRAINTS="critical,permitted;DNS:app.example.com,permitted;DNS:login.example.com,excluded;IP:0.0.0.0/0.0.0.0,excluded;IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0"

random_hex() { openssl rand -hex "$1" | tr -d '\n'; }

generate_ca() { # directory; creates ca.key, ca.crt and ca-name
  # The random part in the name makes every certificate authority uniquely findable on removal.
  printf 'DevCafe Demo CA %s\n' "$(random_hex 6)" > "$1/ca-name"
  {
    echo '[req]'
    echo 'distinguished_name=dn'
    echo 'prompt=no'
    echo 'x509_extensions=ca'
    echo '[dn]'
    echo "CN=$(cat "$1/ca-name")"
    echo '[ca]'
    echo 'basicConstraints=critical,CA:TRUE,pathlen:0'
    echo 'keyUsage=critical,keyCertSign'
    echo 'extendedKeyUsage=serverAuth'
    echo 'subjectKeyIdentifier=hash'
    echo "nameConstraints=$NAME_CONSTRAINTS"
  } > "$1/ca.cnf"
  # shellcheck disable=SC2086
  openssl req -x509 -newkey rsa:2048 -nodes -sha256 $VALIDITY -config "$1/ca.cnf" \
    -keyout "$1/ca.key" -out "$1/ca.crt" 2>/dev/null
}

issue_certificate() { # directory, file name, subjectAltName
  {
    echo 'basicConstraints=critical,CA:FALSE'
    echo 'keyUsage=critical,digitalSignature,keyEncipherment'
    echo 'extendedKeyUsage=serverAuth'
    echo 'subjectKeyIdentifier=hash'
    echo 'authorityKeyIdentifier=keyid'
    echo "subjectAltName=$3"
  } > "$1/$2.cnf"
  openssl req -newkey rsa:2048 -nodes -sha256 -subj "/O=DevCafe Demo" \
    -keyout "$1/$2.key" -out "$1/$2.csr" 2>/dev/null
  # shellcheck disable=SC2086
  openssl x509 -req -in "$1/$2.csr" -CA "$1/ca.crt" -CAkey "$1/ca.key" -set_serial "0x$(random_hex 16)" \
    $VALIDITY -sha256 -extfile "$1/$2.cnf" -out "$1/$2.crt" 2>/dev/null
}

# The truststore contains the server certificate, not the certificate authority: Java does not apply the name
# constraints of a trust anchor and would otherwise accept any name the authority has signed. Without password and
# without encryption: the file contains only the public certificate. This way Java reads it with an empty password,
# there is no further secret to distribute. -storepass is ignored here.
generate_truststore() { # certificate, target file
  keytool -J-XX:-UsePerfData -J-Dkeystore.pkcs12.certProtectionAlgorithm=NONE \
    -J-Dkeystore.pkcs12.macAlgorithm=NONE -importcert -noprompt -alias devcafe-demo-ca \
    -file "$1" -keystore "$2" -storetype PKCS12 -storepass unused >/dev/null 2>&1
}

generate_material() { # work directory (volatile), output directory
  generate_ca "$1"
  issue_certificate "$1" server "$SERVER_NAMES"
  # The key of the certificate authority is deleted immediately, before anything is output. Afterwards nobody can issue
  # certificates that this machine trusts.
  rm -f "$1/ca.key"
  generate_truststore "$1/server.crt" "$1/truststore.p12"
  # 256 bits from the random generator; the values never appear on the command line or in the output.
  openssl rand -hex 32 | tr -d '\n' > "$1/client-secret"
  openssl rand -hex 32 | tr -d '\n' > "$1/admin-password"
  for file in $MATERIAL_FILES; do
    cp "$1/$file" "$2/$file"
    chmod 0600 "$2/$file"
  done
}
