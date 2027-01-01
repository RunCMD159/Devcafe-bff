# HTTPS gateway of the demo together with the Angular client it serves. Context: the root of the repository, only what
# Dockerfile.dockerignore names is let through. Built in the container, Docker is enough on the machine (REQ-049).
# Certificate and key only arrive at start as mounted files (NFR-012).
FROM node:24.24.0-alpine@sha256:deb5d6677935319519001805859a80efb24b45a7e9e291f574809f3b938eba6f AS client
WORKDIR /client
ENV CI=true NG_CLI_ANALYTICS=false COREPACK_ENABLE_DOWNLOAD_PROMPT=0
# pnpm exactly in the version of client/package.json, verified against the hash of the published package (NFR-017).
RUN corepack enable && corepack prepare \
    pnpm@11.6.0+sha512.9a36518224080c6fe5165afdcfe79bfa118c29be703f3f462b1e32efe1e98e47e8750b148e08286250aad4113cc7993ca413c4e2cd447752708c2ee5751bc95f \
    --activate
# Dependencies first: this layer is reused as long as they do not change. pnpm-workspace.yaml carries the protection
# rules against supply chain attacks; they apply here unchanged.
COPY client/package.json client/pnpm-lock.yaml client/pnpm-workspace.yaml client/.npmrc ./
RUN pnpm install --frozen-lockfile
COPY client/angular.json client/tsconfig.json client/tsconfig.app.json client/check-output.mjs ./
COPY client/src ./src
# check:output aborts the build if the result does not fit the Content Security Policy of nginx.conf (NFR-015).
RUN pnpm run build && pnpm run check:output

FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
# Patched packages: busybox, zlib and openssl of the base image have known vulnerabilities (NFR-017).
# All versions are pinned exactly, as in demo/certificate/Dockerfile.
RUN apk add --no-cache busybox=1.37.0-r35 busybox-binsh=1.37.0-r35 ssl_client=1.37.0-r35 zlib=1.4-r0 \
    libssl3=3.5.10-r0 libcrypto3=3.5.10-r0
COPY --chmod=0444 demo/gateway/nginx.conf /etc/nginx/nginx.conf
# Only the built files; --chmod also applies to the created directory, which needs the execute permission.
COPY --from=client --chmod=0555 /client/dist/app/browser/ /usr/share/devcafe/
# Never as root; Compose sets the user of the machine. The scripts of the base image do not run.
USER 101:101
ENTRYPOINT ["nginx", "-e", "/dev/stderr", "-g", "daemon off;"]
CMD []
