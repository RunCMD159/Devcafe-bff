# Test server for the platform test: stands in for BFF and identity server, contains no real data.
FROM nginx:1.30.9-alpine@sha256:83cc137be6094da4a311e2882a048eb15d463ff06250f4c05dd611d27468bdce
RUN apk add --no-cache openssl
COPY certificates.sh /docker-entrypoint.d/05-certificates.sh
COPY nginx.conf /etc/nginx/nginx.conf
COPY pages/ /pages/
# Strip Windows line endings in case the folder was copied without Git.
RUN sed -i 's/\r$//' /docker-entrypoint.d/05-certificates.sh && chmod +x /docker-entrypoint.d/05-certificates.sh
