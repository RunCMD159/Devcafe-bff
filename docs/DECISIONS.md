# Decisions

Kurzes, chronologisches Protokoll. Tragende Entscheidungen stehen zusätzlich als ADR in `docs/adr/`.

| # | Date | Decision | Why | By | ADR |
|---|---|---|---|---|---|
| 1 | 2026-12-29 | Präsentation mit eigenem, schlankem Exportskript erzeugen | Wenige Abhängigkeiten, offline, kontrollierter Abbruch bei Fehlern | fschmuck | [0001](adr/0001-praesentation-mit-eigenem-schlanken-export.md) |
| 2 | 2026-12-30 | Token-Handler-Library auf Spring Security mit eigener, schmaler Session-Ablage | Kein eigener OAuth-Code; Refresh und Logout ohne Wettläufe | fschmuck | [0002](adr/0002-token-handler-auf-spring-security-mit-eigener-session-ablage.md) |
| 3 | 2026-12-30 | Vorläufig bis zum Durchstich: Feste Hostnamen mit lokal erzeugtem, eingeschränktem Zertifikat | Stimmt mit Kapitel 7 überein, nur Docker nötig; Durchstich muss es bestätigen | fschmuck | [0003](adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md) |
| 4 | 2026-12-30 | Keycloak als Identity Server, aber nicht in Java-Tests | Deckt alle Abläufe ab; Tests bleiben schnell | fschmuck | [0004](adr/0004-keycloak-als-identity-server.md) |
| 5 | 2026-12-30 | Durchstich gilt vorerst mit einem Test auf dem Entwicklungsrechner; macOS und Windows werden später manuell geprüft | Umsetzung wartet nicht auf weitere Geräte; Risiko: spätere Anpassung von ADR 0003 | fschmuck | – |
