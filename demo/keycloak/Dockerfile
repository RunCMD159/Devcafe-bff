# Keycloak as an optimized image (ADR 0004): "kc.sh build" happens here, the start needs neither network nor build.
# The base is stated in this place only.
ARG BASE=quay.io/keycloak/keycloak:26.8.4-2@sha256:d6fa62cdbf02f731d58ecc23d26dc90d3696a7bd839d6452189ad19b454bb165

FROM ${BASE} AS build
# H2 in the memory of the container, readiness via the management port.
RUN /opt/keycloak/bin/kc.sh build --db=dev-file --health-enabled=true

FROM ${BASE}
COPY --from=build /opt/keycloak/ /opt/keycloak/
# One server, no cluster. "cache" is a start option and is ignored by "kc.sh build": without it Keycloak opens cluster
# connections and generates a key pair for them at every start, which takes long on a slow processor (NFR-009).
ENV KC_CACHE=local
# The realm contains placeholders only, no secrets (NFR-012). One COPY for everything: the permissions also apply
# to the directory created in the process, so it needs the execute permission.
COPY --chmod=0555 start.sh ready.sh realm-devcafe.json /opt/devcafe/
# Never as root; Compose sets the user of the machine.
USER 1000:1000
ENTRYPOINT ["/opt/devcafe/start.sh"]
CMD ["start", "--optimized", "--import-realm"]
