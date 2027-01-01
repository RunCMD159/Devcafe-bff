# BFF und Bestell-API. MODUL wählt das Maven-Modul; Kontext ist die Wurzel des Repositorys, durchgelassen wird nur,
# was java.Dockerfile.dockerignore nennt. Gebaut wird im Container, auf dem Rechner genügt Docker (REQ-049).
FROM eclipse-temurin:25-jdk-alpine@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78 AS bau
ARG MODUL
WORKDIR /bau
COPY . .
# Der Wrapper prüft die Prüfsumme von Maven; Pakete kommen nur von Maven Central. Windows-Zeilenenden entfernen,
# falls der Ordner ohne Git kopiert wurde. Die Tests laufen im Gate (demo/gate.sh), nicht hier.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    sed -i 's/\r$//' mvnw && ./mvnw -B -q -pl "$MODUL" -am -DskipTests -Dcyclonedx.skip=true package \
    && cp "$MODUL"/target/"$MODUL"-*.jar /anwendung.jar \
    && java -Djarmode=tools -jar /anwendung.jar extract --destination /anwendung

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
# Korrigierte Pakete: busybox, zlib und openssl des Basis-Images haben bekannte Schwachstellen (NFR-017).
# Alle Versionen sind exakt fixiert, wie in demo/zertifikat/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    openssl=3.5.10-r0 libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY --from=bau /anwendung /anwendung
# Nie als root; Compose setzt den Benutzer des Rechners.
USER 65534:65534
WORKDIR /anwendung
# Vertraut wird ausschließlich dem eingebundenen Truststore mit dem Serverzertifikat der Demo, nicht den
# mitgelieferten Stellen. Er enthält nicht die Zertifizierungsstelle, weil Java deren Name Constraints nicht anwendet.
# Die Zertifikatsprüfung bleibt eingeschaltet (NFR-013). UsePerfData aus: Das Dateisystem ist nur lesbar.
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-XX:-UsePerfData", \
    "-Djavax.net.ssl.trustStore=/run/secrets/truststore", "-Djavax.net.ssl.trustStoreType=PKCS12", \
    "-Djavax.net.ssl.trustStorePassword=", "-jar", "anwendung.jar"]
