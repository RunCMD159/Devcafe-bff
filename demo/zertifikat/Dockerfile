# Erzeugt und prüft das lokale Zertifikatsmaterial der Demo (NFR-012, NFR-013). Im Image liegt kein Schlüssel
# und kein Geheimnis: beides entsteht erst beim Lauf von "demo.sh setup" auf dem jeweiligen Rechner.
# Temurin, weil es keytool (Truststore für Java) und openssl mitbringt.
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
# Korrigierte Pakete: busybox, zlib und openssl des Basis-Images haben bekannte Schwachstellen (NFR-017).
# Alle Versionen sind exakt fixiert, wie in demo/plattformtest/server/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    openssl=3.5.10-r0 libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY funktionen.sh erzeugen.sh pruefen.sh /opt/devcafe/
# Windows-Zeilenenden entfernen, falls der Ordner ohne Git kopiert wurde.
RUN sed -i 's/\r$//' /opt/devcafe/*.sh && chmod 0755 /opt/devcafe && chmod 0644 /opt/devcafe/*.sh
# Nie als root; demo.sh setzt zur Laufzeit den Benutzer des Rechners.
USER 65534:65534
ENTRYPOINT ["/bin/sh"]
CMD ["/opt/devcafe/erzeugen.sh"]
