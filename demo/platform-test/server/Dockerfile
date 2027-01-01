# Test server for the platform test: stands in for BFF and identity server, contains no real data.
FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# Patched packages: busybox and zlib of the base image have known vulnerabilities of severity high and
# critical (NFR-017). openssl is added to create the certificates. All versions are pinned exactly.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 openssl=3.5.10-r0
COPY certificates.sh /docker-entrypoint.d/05-certificates.sh
COPY nginx.conf /etc/nginx/nginx.conf
COPY pages/ /pages/
# Strip Windows line endings in case the folder was copied without Git.
RUN sed -i 's/\r$//' /docker-entrypoint.d/05-certificates.sh && chmod +x /docker-entrypoint.d/05-certificates.sh
