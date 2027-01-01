# BFF and order API. MODULE selects the Maven module; the context is the root of the repository, only what
# java.Dockerfile.dockerignore names is let through. Built in the container, Docker is enough on the machine (REQ-049).
FROM eclipse-temurin:25-jdk-alpine@sha256:22edbb1021420ae6e248519d1af07577742314d67d4c60fcbb2e285b7e47fa78 AS build
ARG MODULE
WORKDIR /build
COPY . .
# The wrapper verifies the checksum of Maven; packages come from Maven Central only. Remove Windows line endings
# in case the folder was copied without Git. The tests run in the gate (demo/gate.sh), not here.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    sed -i 's/\r$//' mvnw && ./mvnw -B -q -pl "$MODULE" -am -DskipTests -Dcyclonedx.skip=true package \
    && cp "$MODULE"/target/"$MODULE"-*.jar /app.jar \
    && java -Djarmode=tools -jar /app.jar extract --destination /app

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
# Patched packages: busybox, zlib and openssl of the base image have known vulnerabilities (NFR-017).
# All versions are pinned exactly, as in demo/certificate/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    openssl=3.5.10-r0 libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY --from=build /app /app
# Never as root; Compose sets the user of the machine.
USER 65534:65534
WORKDIR /app
# Only the mounted truststore with the server certificate of the demo is trusted, not the bundled authorities. It
# does not contain the certificate authority, because Java does not apply its name constraints.
# Certificate verification stays switched on (NFR-013). UsePerfData off: the file system is read-only.
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:MaxRAMPercentage=60", "-XX:+ExitOnOutOfMemoryError", "-XX:-UsePerfData", \
    "-Djavax.net.ssl.trustStore=/run/secrets/truststore", "-Djavax.net.ssl.trustStoreType=PKCS12", \
    "-Djavax.net.ssl.trustStorePassword=", "-jar", "app.jar"]
