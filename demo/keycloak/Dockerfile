# Keycloak als optimiertes Image (ADR 0004): "kc.sh build" passiert hier, der Start braucht weder Netzwerk noch Bauen.
# Die Basis steht nur an dieser Stelle.
ARG BASIS=quay.io/keycloak/keycloak:26.8.4-2@sha256:d6fa62cdbf02f731d58ecc23d26dc90d3696a7bd839d6452189ad19b454bb165

FROM ${BASIS} AS bau
# H2 im Arbeitsspeicher des Containers, keine Cluster-Verbindungen, Bereitschaft über den Management-Port.
RUN /opt/keycloak/bin/kc.sh build --db=dev-file --cache=local --health-enabled=true

FROM ${BASIS}
COPY --from=bau /opt/keycloak/ /opt/keycloak/
# Im Realm stehen nur Platzhalter, keine Geheimnisse (NFR-012). Ein COPY für alles: Die Rechte gelten auch für das
# dabei angelegte Verzeichnis, es braucht also das Ausführrecht.
COPY --chmod=0555 start.sh bereit.sh realm-devcafe.json /opt/devcafe/
# Nie als root; Compose setzt den Benutzer des Rechners.
USER 1000:1000
ENTRYPOINT ["/opt/devcafe/start.sh"]
CMD ["start", "--optimized", "--import-realm"]
