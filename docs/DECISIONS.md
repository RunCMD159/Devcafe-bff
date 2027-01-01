# Decisions

Kurzes, chronologisches Protokoll. Tragende Entscheidungen stehen zusätzlich als ADR in `docs/adr/`.

| # | Date | Decision | Why | By | ADR |
|---|---|---|---|---|---|
| 1 | 2026-12-29 | Präsentation mit eigenem, schlankem Exportskript erzeugen | Wenige Abhängigkeiten, offline, kontrollierter Abbruch bei Fehlern | fschmuck | [0001](adr/0001-praesentation-mit-eigenem-schlanken-export.md) |
| 2 | 2026-12-30 | Token-Handler-Library auf Spring Security mit eigener, schmaler Session-Ablage | Kein eigener OAuth-Code; Refresh und Logout ohne Wettläufe | fschmuck | [0002](adr/0002-token-handler-auf-spring-security-mit-eigener-session-ablage.md) |
| 3 | 2026-12-30 | Vorläufig bis zum Durchstich: Feste Hostnamen mit lokal erzeugtem, eingeschränktem Zertifikat | Stimmt mit Kapitel 7 überein, nur Docker nötig; Durchstich muss es bestätigen | fschmuck | [0003](adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md) |
| 4 | 2026-12-30 | Keycloak als Identity Server, aber nicht in Java-Tests | Deckt alle Abläufe ab; Tests bleiben schnell | fschmuck | [0004](adr/0004-keycloak-als-identity-server.md) |
| 5 | 2026-12-30 | Durchstich gilt vorerst mit einem Test auf dem Entwicklungsrechner; macOS und Windows werden später manuell geprüft | Umsetzung wartet nicht auf weitere Geräte; Risiko: spätere Anpassung von ADR 0003 | fschmuck | – |
| 6 | 2026-12-30 | Schwachstellen-Scan bewertet die fertigen Images; Funde nur im Basis-Image oder in Bau-Stufen sind Information | Geprüft wird, was läuft; korrigierte Pakete lassen sich im eigenen Dockerfile einspielen, bevor es ein neues Basis-Image gibt | fschmuck | – |
| 7 | 2026-12-30 | Bei Red-Hat-Paketen blockieren nur Korrekturen für dieselbe Hauptversion (EL9); andere werden getrennt aufgelistet | Der Scanner vergleicht mit Meldungen für EL8, EL10 und weitere; Risiko: eine in EL9 noch nicht behobene Lücke steht nur in der Liste | fschmuck | – |
| 8 | 2026-12-30 | Keycloak 26.8.4-1 statt 26.8.3 | Behebt Schwachstellen in glibc und sqlite; Build ist 7 Tage alt | fschmuck | – |
| 9 | 2026-12-30 | Keycloak 26.8.4-2 statt 26.8.4-1 | Behebt CVE-2026-149235 in nss und nspr; Scan ohne blockierende Funde, Build ist 7 Tage alt | fschmuck | – |
| 10 | 2027-01-01 | REQ-035 erlaubt 400, wenn der Webserver einen Pfad schon vor der Verarbeitung abweist | Die Anfrage erreicht die Bestell-API nicht; ein 404 erforderte, eine Schutzfunktion von Tomcat zu lockern | fschmuck | – |
| 11 | 2027-01-01 | Sicherheitsreview von Library und BFF: keine kritischen oder hohen Funde; drei behoben, die übrigen Grenzen akzeptiert und in der README der Library dokumentiert | Passwortabfrage bei jeder Anmeldung würde Single Sign-on abschalten; Limits für Logins und Sessions gehören vor die Anwendung | fschmuck | – |
