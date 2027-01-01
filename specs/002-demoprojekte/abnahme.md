# Abnahme: Demoprojekte

## Kopf

- **Zweck:** Diese Checkliste hält fest, was Menschen zu [spec.md](./spec.md) prüfen müssen. Sie enthält bisher nur die Punkte des Durchstichs (T-023): REQ-049, REQ-052, NFR-009 bis NFR-011.
- **Geprüfter Stand (Commit-SHA):** 
- **Ausfüllhinweis:** Das Ergebnis ist genau eine Angabe: `offen`, `erfüllt` oder `nicht erfüllt`. Prüfer:in und Datum werden bei jeder Prüfung eingetragen. Solange nichts geprüft ist, bleibt das Ergebnis auf `offen`.
- **Nummern:** `REQ-049.1` ist das erste Akzeptanzkriterium von REQ-049. NFR haben keine Given/When/Then-Kriterien; ihre Punkte leiten sich aus dem Text der NFR ab.
- **Anleitung:** [demo/README.md](../../demo/README.md)

## Maschinelle Vorprüfung (T-023)

Am 2026-12-30 mit `demo/checks/measurement.sh` ausgeführt, zweimal mit je 15 von 15 Prüfungen bestanden. Rechner: x86_64, 4 CPU-Kerne, 8 GB Arbeitsspeicher, Linux Mint 22.3, Docker Engine 29.10.2. Sie ersetzt keine Abnahme.

| Punkt | Lauf 1 | Lauf 2 | Grenze |
|---|---|---|---|
| NFR-009: `demo.sh start` bis bereit | 55,4 s | 59,3 s | 120 s |
| NFR-009: `GET /api/bestellungen`, erster Aufruf (zugleich Höchstwert) | 848 ms | 945 ms | 1000 ms |
| NFR-009: `GET /api/bestellungen`, Median von 40 Aufrufen | 22 ms | 22 ms | 1000 ms |
| NFR-010: Arbeitsspeicher im Leerlauf | 833 MiB | 871 MiB | 4 GB |
| NFR-010: nach 4 Anmeldungen und 40 Aufrufen | 891 MiB | 930 MiB | 4 GB |
| NFR-010: Summe der Höchstwerte je Dienst (cgroup) | 923 MiB | 949 MiB | 4 GB |

Grenzen der Vorprüfung: `curl` statt Browser, ohne Hosts-Eintrag und ohne Vertrauen im Rechner; Images schon gebaut; Access Token mit 300 s statt 60 s; **Refresh nicht gemessen** (gibt es noch nicht, T-031). Der erste Aufruf liegt nur knapp unter der Grenze.

## macOS (ARM)

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-049.1 | Given ein Rechner nur mit Docker und Browser, when eine nicht beteiligte Person der Anleitung folgt, then erreicht sie die Anwendung unter `https://app.example.com` ohne Zertifikatswarnung. | `demo/README.md` Abschnitte 1 bis 4 | offen | | |
| REQ-049.2 | Given jeder Schritt, der Administratorrechte braucht, when er gelesen wird, then nennt er Zweck und Wirkung. | `demo/README.md` Abschnitte 3 und 6 (macOS) | offen | | |
| REQ-052.1 | Given eine eingerichtete Demo, when dem Rückbau gefolgt wird, then sind Hosts-Einträge, vertrautes Zertifikat, Container und Images der Demo entfernt. | `demo/README.md` Abschnitt 6; prüfen mit `/etc/hosts`, Schlüsselbund, `docker ps -a`, `docker image ls` | offen | | |
| NFR-009.1 | Nach der Vorbereitung ist das System auf dem Vortragsrechner in höchstens 120 Sekunden bereit. | Zeit, die `demo.sh start` meldet (nur auf dem Vortragsrechner) | offen | | |
| NFR-009.2 | Das Laden der Bestellungen dauert höchstens 1 Sekunde, auch beim ersten Aufruf. | Browser-Entwicklerwerkzeuge, Netzwerk | offen | | |
| NFR-010.1 | Das laufende System ohne Gegenbeispiel belegt höchstens 4 GB Arbeitsspeicher. | `docker stats` nach Anmeldung und Aufrufen | offen | | |
| NFR-011.1 | Das Demosystem läuft auf macOS (ARM). | `setup`, `start`, Anmelden, Bestellungen laden | offen | | |
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Testseite; die sieben Schritte erst mit dem fertigen Client | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

## Windows 11 mit WSL2

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-049.1 | Given ein Rechner nur mit Docker und Browser, when eine nicht beteiligte Person der Anleitung folgt, then erreicht sie die Anwendung unter `https://app.example.com` ohne Zertifikatswarnung. | `demo/README.md` Abschnitte 1 bis 4 | offen | | |
| REQ-049.2 | Given jeder Schritt, der Administratorrechte braucht, when er gelesen wird, then nennt er Zweck und Wirkung. | `demo/README.md` Abschnitte 3 und 6 (Windows) | offen | | |
| REQ-052.1 | Given eine eingerichtete Demo, when dem Rückbau gefolgt wird, then sind Hosts-Einträge, vertrautes Zertifikat, Container und Images der Demo entfernt. | `demo/README.md` Abschnitt 6; beide Hosts-Dateien, `certmgr.msc`, `docker ps -a`, `docker image ls` | offen | | |
| NFR-009.1 | Nach der Vorbereitung ist das System auf dem Vortragsrechner in höchstens 120 Sekunden bereit. | Zeit, die `demo.sh start` meldet (nur auf dem Vortragsrechner) | offen | | |
| NFR-009.2 | Das Laden der Bestellungen dauert höchstens 1 Sekunde, auch beim ersten Aufruf. | Browser-Entwicklerwerkzeuge, Netzwerk | offen | | |
| NFR-010.1 | Das laufende System ohne Gegenbeispiel belegt höchstens 4 GB Arbeitsspeicher. | `docker stats` nach Anmeldung und Aufrufen | offen | | |
| NFR-011.1 | Das Demosystem läuft auf Windows 11 mit WSL2. | `setup`, `start`, Anmelden, Bestellungen laden | offen | | |
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Testseite; die sieben Schritte erst mit dem fertigen Client | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

## Linux

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-049.1 | Given ein Rechner nur mit Docker und Browser, when eine nicht beteiligte Person der Anleitung folgt, then erreicht sie die Anwendung unter `https://app.example.com` ohne Zertifikatswarnung. | `demo/README.md` Abschnitte 1 bis 4 | offen | | |
| REQ-049.2 | Given jeder Schritt, der Administratorrechte braucht, when er gelesen wird, then nennt er Zweck und Wirkung. | `demo/README.md` Abschnitte 3 und 6 (Linux) | offen | | |
| REQ-052.1 | Given eine eingerichtete Demo, when dem Rückbau gefolgt wird, then sind Hosts-Einträge, vertrautes Zertifikat, Container und Images der Demo entfernt. | `demo/README.md` Abschnitt 6; `/etc/hosts`, System-, NSS- und Firefox-Speicher, `docker ps -a`, `docker image ls` | offen | | |
| NFR-009.1 | Nach der Vorbereitung ist das System auf dem Vortragsrechner in höchstens 120 Sekunden bereit. | Zeit, die `demo.sh start` meldet (nur auf dem Vortragsrechner) | offen | | |
| NFR-009.2 | Das Laden der Bestellungen dauert höchstens 1 Sekunde, auch beim ersten Aufruf. | Browser-Entwicklerwerkzeuge, Netzwerk | offen | | |
| NFR-010.1 | Das laufende System ohne Gegenbeispiel belegt höchstens 4 GB Arbeitsspeicher. | `docker stats` nach Anmeldung und Aufrufen | offen | | |
| NFR-011.1 | Das Demosystem läuft auf Linux. | `setup`, `start`, Anmelden, Bestellungen laden | offen | | |
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Testseite; die sieben Schritte erst mit dem fertigen Client | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

## Offene Punkte des Durchstichs

| Punkt | Was zu tun ist | Folge | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| Plattformtest macOS | `bash test-mac.sh` nach [demo/platform-test/README.md](../../demo/platform-test/README.md) | Fehlschlag: [ADR 0003](../../docs/adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md) neu bewerten | offen | | |
| Plattformtest Windows | `test-windows.ps1` nach derselben Anleitung | Fehlschlag: ADR 0003 neu bewerten | offen | | |
| Cookie `__Host-login` (`SameSite=Strict`) am Callback in Chrome | Mit der Demo anmelden; die Anmeldung muss auf der Startseite enden und „Bestellungen laden“ muss Daten zeigen. `curl` setzt `SameSite` nicht durch und kann das nicht belegen | Kommt das Cookie nicht an: ADR 0003 und den Login-Ablauf neu bewerten | offen | | |
| dasselbe in Edge | wie oben | wie oben | offen | | |
| dasselbe in Firefox | wie oben | wie oben | offen | | |
| Laden mit Refresh höchstens 1 s (NFR-009) | Nach T-031 und dem Einbau in das BFF messen und `measurement.sh` ergänzen | Grenze verfehlt: Ursache klären, gegebenenfalls [ADR 0004](../../docs/adr/0004-keycloak-als-identity-server.md) neu bewerten | offen | | |
| Zeit und Speicher auf dem Vortragsrechner | NFR-009.1 und NFR-010.1 dort prüfen | 120 s oder 4 GB verfehlt: ADR 0004 neu bewerten | offen | | |

## Automatisch geprüft

| REQ/NFR | Geprüft wird | Skript |
|---|---|---|
| NFR-009 (ohne Refresh) | Start bis bereit, Dauer von `GET /api/bestellungen` | `demo/checks/measurement.sh` |
| NFR-010 | Arbeitsspeicher je Dienst und zusammen | `demo/checks/measurement.sh` |

Der Nachweis zu NFR-011 unter Linux mit Chromium und Firefox fehlt noch; er folgt mit der End-to-End-Prüfung in `demo/e2e/`.
