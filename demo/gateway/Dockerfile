# HTTPS gateway of the demo. Certificate and key only arrive at start as mounted files (NFR-012).
FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# Patched packages: busybox, zlib and openssl of the base image have known vulnerabilities (NFR-017).
# All versions are pinned exactly, as in demo/certificate/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY --chmod=0444 nginx.conf /etc/nginx/nginx.conf
# Preliminary test page; --chmod also applies to the created directory, which needs the execute permission.
COPY --chmod=0555 page/ /usr/share/devcafe/
# Never as root; Compose sets the user of the machine. The scripts of the base image do not run.
USER 101:101
ENTRYPOINT ["nginx", "-e", "/dev/stderr", "-g", "daemon off;"]
CMD []
