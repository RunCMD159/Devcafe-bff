# Testserver für den Plattformtest: ersetzt BFF und Identity Server, enthält keine echten Daten.
FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# Korrigierte Pakete: busybox und zlib des Basis-Images haben bekannte Schwachstellen der Stufen hoch und
# kritisch (NFR-017). openssl kommt neu dazu und erzeugt die Zertifikate. Alle Versionen sind exakt fixiert.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 openssl=3.5.10-r0
COPY zertifikate.sh /docker-entrypoint.d/05-zertifikate.sh
COPY nginx.conf /etc/nginx/nginx.conf
COPY seiten/ /seiten/
# Windows-Zeilenenden entfernen, falls der Ordner ohne Git kopiert wurde.
RUN sed -i 's/\r$//' /docker-entrypoint.d/05-zertifikate.sh && chmod +x /docker-entrypoint.d/05-zertifikate.sh
