# HTTPS-Eingang der Demo. Zertifikat und Schlüssel kommen erst beim Start als eingebundene Dateien (NFR-012).
FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# Korrigierte Pakete: busybox, zlib und openssl des Basis-Images haben bekannte Schwachstellen (NFR-017).
# Alle Versionen sind exakt fixiert, wie in demo/zertifikat/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY --chmod=0444 nginx.conf /etc/nginx/nginx.conf
# Vorläufige Testseite; --chmod gilt auch für das angelegte Verzeichnis, es braucht das Ausführrecht.
COPY --chmod=0555 seite/ /usr/share/devcafe/
# Nie als root; Compose setzt den Benutzer des Rechners. Die Skripte des Basis-Images laufen nicht mit.
USER 101:101
ENTRYPOINT ["nginx", "-e", "/dev/stderr", "-g", "daemon off;"]
CMD []
