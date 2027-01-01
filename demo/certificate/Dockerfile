# Generates and verifies the local certificate material of the demo (NFR-012, NFR-013). The image holds no key and
# no secret: both are only created by a run of "demo.sh setup" on the respective machine.
# Temurin because it brings keytool (truststore for Java) and openssl.
FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
# Patched packages: busybox, zlib and openssl of the base image have known vulnerabilities (NFR-017).
# All versions are pinned exactly, as in demo/platform-test/server/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    openssl=3.5.10-r0 libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY functions.sh generate.sh verify.sh /opt/devcafe/
# Remove Windows line endings in case the folder was copied without Git.
RUN sed -i 's/\r$//' /opt/devcafe/*.sh && chmod 0755 /opt/devcafe && chmod 0644 /opt/devcafe/*.sh
# Never as root; demo.sh sets the user of the machine at run time.
USER 65534:65534
ENTRYPOINT ["/bin/sh"]
CMD ["/opt/devcafe/generate.sh"]
