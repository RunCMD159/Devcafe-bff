# Bausteine für das Zertifikatsmaterial (NFR-012, NFR-013). Wird per ". funktionen.sh" eingebunden,
# von erzeugen.sh im Container und von den Prüfungen. Schreibt nur in die angegebenen Verzeichnisse.

MATERIAL_DATEIEN="ca.crt ca-name server.crt server.key truststore.p12 client-secret admin-passwort"
GUELTIGKEIT="-days 90"
SERVER_NAMEN="DNS:app.example.com,DNS:login.example.com"
# Die Zertifizierungsstelle darf nur die zwei Demo-Hostnamen bestätigen. IP-Adressen sind ausdrücklich
# ausgeschlossen: Eine Einschränkung nur für DNS-Namen ließe sonst beliebige IP-Adressen zu.
NAMENSREGEL="critical,permitted;DNS:app.example.com,permitted;DNS:login.example.com,excluded;IP:0.0.0.0/0.0.0.0,excluded;IP:0:0:0:0:0:0:0:0/0:0:0:0:0:0:0:0"

zufall() { openssl rand -hex "$1" | tr -d '\n'; }

ca_erzeugen() { # Verzeichnis; legt ca.key, ca.crt und ca-name an
  # Der Zufallsteil im Namen macht jede Zertifizierungsstelle beim Entfernen eindeutig auffindbar.
  printf 'DevCafe Demo CA %s\n' "$(zufall 6)" > "$1/ca-name"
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
    echo "nameConstraints=$NAMENSREGEL"
  } > "$1/ca.cnf"
  # shellcheck disable=SC2086
  openssl req -x509 -newkey rsa:2048 -nodes -sha256 $GUELTIGKEIT -config "$1/ca.cnf" \
    -keyout "$1/ca.key" -out "$1/ca.crt" 2>/dev/null
}

zertifikat_ausstellen() { # Verzeichnis, Dateiname, subjectAltName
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
  openssl x509 -req -in "$1/$2.csr" -CA "$1/ca.crt" -CAkey "$1/ca.key" -set_serial "0x$(zufall 16)" \
    $GUELTIGKEIT -sha256 -extfile "$1/$2.cnf" -out "$1/$2.crt" 2>/dev/null
}

# Der Truststore enthält das Serverzertifikat, nicht die Zertifizierungsstelle: Java wendet die Name Constraints
# eines Vertrauensankers nicht an und nähme sonst jeden Namen an, den die Stelle unterschrieben hat.
# Ohne Kennwort und ohne Verschlüsselung: Die Datei enthält nur das öffentliche Zertifikat. Java liest sie
# so mit leerem Kennwort, es gibt kein weiteres Geheimnis zu verteilen. -storepass wird dabei ignoriert.
truststore_erzeugen() { # Zertifikat, Zieldatei
  keytool -J-XX:-UsePerfData -J-Dkeystore.pkcs12.certProtectionAlgorithm=NONE \
    -J-Dkeystore.pkcs12.macAlgorithm=NONE -importcert -noprompt -alias devcafe-demo-ca \
    -file "$1" -keystore "$2" -storetype PKCS12 -storepass unbenutzt >/dev/null 2>&1
}

material_erzeugen() { # Arbeitsverzeichnis (flüchtig), Ausgabeverzeichnis
  ca_erzeugen "$1"
  zertifikat_ausstellen "$1" server "$SERVER_NAMEN"
  # Der Schlüssel der Zertifizierungsstelle wird sofort gelöscht, bevor irgendetwas ausgegeben wird.
  # Danach kann niemand mehr Zertifikate ausstellen, denen dieser Rechner vertraut.
  rm -f "$1/ca.key"
  truststore_erzeugen "$1/server.crt" "$1/truststore.p12"
  # 256 Bit aus dem Zufallsgenerator; die Werte erscheinen nie auf der Befehlszeile oder in der Ausgabe.
  openssl rand -hex 32 | tr -d '\n' > "$1/client-secret"
  openssl rand -hex 32 | tr -d '\n' > "$1/admin-passwort"
  for datei in $MATERIAL_DATEIEN; do
    cp "$1/$datei" "$2/$datei"
    chmod 0600 "$2/$datei"
  done
}
