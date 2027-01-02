# Abnahme: Demoprojekte

## Kopf

- **Zweck:** Diese Checkliste hält fest, was Menschen zu [spec.md](./spec.md) prüfen müssen: REQ-049, REQ-052, NFR-009 bis NFR-011, NFR-019 und NFR-020.
- **Geprüfter Stand (Commit-SHA):** 
- **Ausfüllhinweis:** Das Ergebnis ist genau eine Angabe: `offen`, `erfüllt` oder `nicht erfüllt`. Prüfer:in und Datum werden bei jeder Prüfung eingetragen. Solange nichts geprüft ist, bleibt das Ergebnis auf `offen`. Automatische Prüfungen ersetzen keinen dieser Einträge.
- **Nummern:** `REQ-049.1` ist das erste Akzeptanzkriterium von REQ-049. NFR haben keine Given/When/Then-Kriterien; ihre Punkte leiten sich aus dem Text der NFR ab.
- **Anleitung:** [demo/README.md](../../demo/README.md)

## Maschinelle Prüfungen vom 2027-01-02

Alle nur **unter Linux**. Ergebnisse des Entwicklungsstands, keine Abnahme. Für macOS und Windows gibt es keine.

| Prüfung | Bestanden |
|---|---|
| `demo/checks/operations.sh` | 186 von 186 |
| `demo/checks/setup.sh` | 160 von 160 |
| `demo/checks/walking-skeleton.sh` | 130 von 130 |
| `demo/checks/measurement.sh` (auch Laden mit Refresh) | 17 von 17 |
| Tests des Clients | 89 von 89 |

Die Browsertests beschreibt [demo/e2e/README.md](../../demo/e2e/README.md).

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

Grenzen der Vorprüfung: `curl` statt Browser, ohne Hosts-Eintrag und ohne Vertrauen im Rechner; Images schon gebaut; Access Token mit 300 s statt 60 s; Refresh damals noch nicht gemessen. Der erste Aufruf liegt nur knapp unter der Grenze.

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
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Alle Zeilen der Tabelle „Sieben Schritte“ dieser Plattform in Chrome | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

### Sieben Schritte ([Kapitel 7](../../docs/praesentation/07-live-demo.md))

In jede Browserspalte `offen`, `erfüllt` oder `nicht erfüllt` eintragen. Browserversionen:

| Schritt | Erwartet | Chrome | Edge | Firefox | Prüfer:in | Datum |
|---|---|---|---|---|---|---|
| Warnung | `https://app.example.com` öffnet ohne Zertifikatswarnung, nur „Anmelden“ wird angeboten | offen | offen | offen | | |
| 1 Login | „Anmelden“ führt zu `login.example.com` und zurück; die Seite zeigt den Namen; keine Antwort enthält ein Access oder Refresh Token | offen | offen | offen | | |
| 2 Cookie | `__Host-session` mit `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/` | offen | offen | offen | | |
| 3 Kein Token | Die Konsolenzeilen aus Kapitel 7 finden weder Token noch Session-Cookie | offen | offen | offen | | |
| 4 CSRF | „Bestellungen laden“ zeigt Daten (200); der Aufruf aus der Konsole ohne Header endet mit 403 | offen | offen | offen | | |
| 5 Refresh | Nach Ablauf des Tokens erneut laden: 200, Log des BFF meldet „Access token refreshed.“, keine Anfrage an `login.example.com` | offen | offen | offen | | |
| 6 Restrisiko | Aufruf aus der Konsole mit `X-CSRF: 1` liefert 200 | offen | offen | offen | | |
| 7 Logout | „Abmelden“ führt über `login.example.com` zurück; derselbe Aufruf endet mit 401; erneute Anmeldung verlangt Zugangsdaten | offen | offen | offen | | |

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
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Alle Zeilen der Tabelle „Sieben Schritte“ dieser Plattform in Chrome | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

### Sieben Schritte ([Kapitel 7](../../docs/praesentation/07-live-demo.md))

In jede Browserspalte `offen`, `erfüllt` oder `nicht erfüllt` eintragen. Browserversionen:

| Schritt | Erwartet | Chrome | Edge | Firefox | Prüfer:in | Datum |
|---|---|---|---|---|---|---|
| Warnung | `https://app.example.com` öffnet ohne Zertifikatswarnung, nur „Anmelden“ wird angeboten | offen | offen | offen | | |
| 1 Login | „Anmelden“ führt zu `login.example.com` und zurück; die Seite zeigt den Namen; keine Antwort enthält ein Access oder Refresh Token | offen | offen | offen | | |
| 2 Cookie | `__Host-session` mit `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/` | offen | offen | offen | | |
| 3 Kein Token | Die Konsolenzeilen aus Kapitel 7 finden weder Token noch Session-Cookie | offen | offen | offen | | |
| 4 CSRF | „Bestellungen laden“ zeigt Daten (200); der Aufruf aus der Konsole ohne Header endet mit 403 | offen | offen | offen | | |
| 5 Refresh | Nach Ablauf des Tokens erneut laden: 200, Log des BFF meldet „Access token refreshed.“, keine Anfrage an `login.example.com` | offen | offen | offen | | |
| 6 Restrisiko | Aufruf aus der Konsole mit `X-CSRF: 1` liefert 200 | offen | offen | offen | | |
| 7 Logout | „Abmelden“ führt über `login.example.com` zurück; derselbe Aufruf endet mit 401; erneute Anmeldung verlangt Zugangsdaten | offen | offen | offen | | |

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
| NFR-011.2 | Die Anwendung funktioniert in der aktuellen Version von Chrome. | Alle Zeilen der Tabelle „Sieben Schritte“ dieser Plattform in Chrome | offen | | |
| NFR-011.3 | Die Anwendung funktioniert in der aktuellen Version von Edge. | wie NFR-011.2 | offen | | |
| NFR-011.4 | Die Anwendung funktioniert in der aktuellen Version von Firefox. | wie NFR-011.2 | offen | | |

### Sieben Schritte ([Kapitel 7](../../docs/praesentation/07-live-demo.md))

In jede Browserspalte `offen`, `erfüllt` oder `nicht erfüllt` eintragen. Browserversionen:

| Schritt | Erwartet | Chrome | Edge | Firefox | Prüfer:in | Datum |
|---|---|---|---|---|---|---|
| Warnung | `https://app.example.com` öffnet ohne Zertifikatswarnung, nur „Anmelden“ wird angeboten | offen | offen | offen | | |
| 1 Login | „Anmelden“ führt zu `login.example.com` und zurück; die Seite zeigt den Namen; keine Antwort enthält ein Access oder Refresh Token | offen | offen | offen | | |
| 2 Cookie | `__Host-session` mit `HttpOnly`, `Secure`, `SameSite=Strict`, `Path=/` | offen | offen | offen | | |
| 3 Kein Token | Die Konsolenzeilen aus Kapitel 7 finden weder Token noch Session-Cookie | offen | offen | offen | | |
| 4 CSRF | „Bestellungen laden“ zeigt Daten (200); der Aufruf aus der Konsole ohne Header endet mit 403 | offen | offen | offen | | |
| 5 Refresh | Nach Ablauf des Tokens erneut laden: 200, Log des BFF meldet „Access token refreshed.“, keine Anfrage an `login.example.com` | offen | offen | offen | | |
| 6 Restrisiko | Aufruf aus der Konsole mit `X-CSRF: 1` liefert 200 | offen | offen | offen | | |
| 7 Logout | „Abmelden“ führt über `login.example.com` zurück; derselbe Aufruf endet mit 401; erneute Anmeldung verlangt Zugangsdaten | offen | offen | offen | | |

## Offene Punkte

| Punkt | Was zu tun ist | Folge | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| Plattformtest macOS | `bash test-mac.sh` nach [demo/platform-test/README.md](../../demo/platform-test/README.md) | Fehlschlag: [ADR 0003](../../docs/adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md) neu bewerten | offen | | |
| Plattformtest Windows | `test-windows.ps1` nach derselben Anleitung | Fehlschlag: ADR 0003 neu bewerten | offen | | |
| Cookie `__Host-login` (`SameSite=Strict`) am Callback in Chrome | Mit der Demo anmelden; die Anmeldung muss auf der Startseite enden und „Bestellungen laden“ muss Daten zeigen. `curl` setzt `SameSite` nicht durch und kann das nicht belegen | Kommt das Cookie nicht an: ADR 0003 und den Login-Ablauf neu bewerten | offen | | |
| dasselbe in Edge | wie oben | wie oben | offen | | |
| dasselbe in Firefox | wie oben | wie oben | offen | | |
| Laden mit Refresh höchstens 1 s (NFR-009) | `measurement.sh` prüft das mit `curl` (2027-01-02 bestanden); auf dem Vortragsrechner im Browser bestätigen | Grenze verfehlt: Ursache klären, gegebenenfalls [ADR 0004](../../docs/adr/0004-keycloak-als-identity-server.md) neu bewerten | offen | | |
| Zeit und Speicher auf dem Vortragsrechner | NFR-009.1 und NFR-010.1 dort prüfen | 120 s oder 4 GB verfehlt: ADR 0004 neu bewerten | offen | | |

## Automatisch geprüft

| REQ/NFR | Geprüft wird | Skript |
|---|---|---|
| NFR-009 | Start bis bereit, Dauer von `GET /api/bestellungen` mit und ohne Refresh | `demo/checks/measurement.sh` |
| NFR-010 | Arbeitsspeicher je Dienst und zusammen | `demo/checks/measurement.sh` |

Zu NFR-011 unter Linux siehe [demo/e2e/README.md](../../demo/e2e/README.md). Ein Ergebnis für die sieben Schritte in Chromium und Firefox ist hier noch nicht eingetragen.

## Anleitung, Kommentare, Library

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-019.1 | Jede sicherheitsrelevante Stelle hat einen englischen Kommentar mit dem Grund. | Liste unten; auch auf fehlende Stellen achten | offen | | |
| NFR-019.2 | Oberfläche und Anleitung sind auf Deutsch. | Anwendung, `demo/README.md` | offen | | |
| NFR-020.1 | Version und Anleitung kennzeichnen die Library als 0.x ohne Freigabe für den Produktiveinsatz und nennen die Grenzen, mindestens Ablage im Speicher und fehlendes Rate Limiting. | `token-handler/pom.xml`, `token-handler/README.md`, `demo/README.md` „Grenzen der Demo“ | offen | | |

## Sicherheitsrelevante Codestellen (NFR-019)

Stand: Commit 3806cbf. Zeilennummern verschieben sich mit jeder Änderung. „Kommentar“ heißt: An der Stelle oder in der Dokumentation der Klasse steht ein Grund. Die Gründe zum Realm stehen in `demo/keycloak/README.md`, weil JSON keine Kommentare erlaubt. Die Einschätzung stammt aus einem maschinellen Durchgang, nicht aus dem Review.

### token-handler

Pfade relativ zu `token-handler/src/main/java/de/devcafe/tokenhandler/`.

| Stelle | Zweck | Kommentar |
|---|---|---|
| `config/FilterChainConfiguration.java:62` | Filterkette für geschützte Pfade und `/bff/**` | ja |
| `config/FilterChainConfiguration.java:80` | Eigener CSRF-Header statt Spring-Token, Session-Prüfung davor | ja |
| `config/FilterChainConfiguration.java:89` | Keine CORS-Freigabe | ja |
| `config/FilterChainConfiguration.java:92` | Ohne `HttpSession`, kein Merken von Anfragen | ja |
| `config/FilterChainConfiguration.java:98` | `Cache-Control: no-store` | ja |
| `config/FilterChainConfiguration.java:110` | Alles Übrige sperren | ja |
| `config/FilterChainConfiguration.java:121` | Übrige Kette: CORS, Request-Cache, Logout aus | ja |
| `config/TokenHandlerProperties.java:66` | Start bei unsicheren Werten abbrechen | ja |
| `config/TokenHandlerProperties.java:123` | Client-Secret nicht ausgeben | ja |
| `config/TokenHandlerAutoConfiguration.java:39` | Prüfung vor jeder Bean | ja |
| `config/LibraryResponsible.java:31` | Wann die Library sich zurückhält | ja |
| `web/CsrfHeaderFilter.java:35` | Pflicht-Header `X-CSRF: 1` | ja |
| `web/SessionFilter.java:45` | Anmeldung nur über `__Host-session` | ja |
| `web/SessionAuthentication.java:49` | Benutzer nicht ins Log | ja |
| `web/ProblemResponses.java:17` | Fehlerantwort ohne Details | ja |
| `web/RejectedRequest.java:22` | Abgewiesene Pfade als 404, ohne Log des Inhalts | ja |
| `web/TokenErrorResponses.java:28` | 401 und Cookie löschen, 503 | ja |
| `web/UserController.java:15` | Nur den Anzeigenamen liefern | ja |
| `store/Cookies.java:46` | `__Host-`, `HttpOnly`, `Secure`, `SameSite=Strict` | ja |
| `store/Identifiers.java:11` | Zufällige Kennungen | ja |
| `store/PendingLogins.java:23` | `state` binden, Einmalnutzung, Obergrenze | ja |
| `store/Sessions.java:46` | Neue Kennung je Login, Ablauf, Widerrufsvormerkung | ja |
| `store/Sessions.java:91` | Ablauf atomar prüfen | ja |
| `store/InMemorySessionStore.java:36` | Gelöschte Session nicht wieder anlegen | ja |
| `store/ExpiryRules.java:11` | Grenzen der Session | ja |
| `store/Cleaner.java:29` | Nur den Fehlertyp loggen | ja |
| `SessionStore.java:32` | Vertrag für eigene Ablagen (atomar) | ja |
| `Session.java:35` | Tokens nicht ins Log | ja |
| `login/LoginSetup.java:73` | Code-Flow über Spring Security, nur `GET /bff/login` | ja |
| `login/LoginSetup.java:93` | `Referrer-Policy: no-referrer` für Login und Callback | ja |
| `login/LoginSetup.java:121` | ID Token prüfen | ja |
| `login/LoginFilter.java:53` | Doppelte Parameter und falsche Methode abweisen | ja |
| `login/LoginRequestRepository.java:46` | Login nur einmal verwendbar | ja |
| `login/LoginSuccess.java:57` | Session Fixation, alte Session beenden | ja |
| `login/LoginSuccess.java:111` | Kein offener Redirect | ja |
| `login/LoginFailure.java:28` | Nur bekannte Fehlercodes loggen | ja |
| `login/TokenHandover.java:17` | Keine zweite Token-Kopie | ja |
| `login/TokenRefresh.java:77` | Nur ein Refresh je Session | ja |
| `login/TokenRefresh.java:161` | Session nur bei `invalid_grant` beenden | ja |
| `login/LogoutController.java:44` | Erst lokal beenden, dann widerrufen | ja |
| `login/Revocation.java:61` | Client beim Widerruf ausweisen | ja |
| `login/Registration.java:103` | Aussteller und HTTPS der Endpunkte prüfen | ja |
| `login/Registration.java:117` | Client nie ohne Nachweis | ja |
| `login/IdentityServerConnection.java:39` | Zeitlimit, keine Weiterleitungen | ja |

### bff

| Stelle | Zweck | Kommentar |
|---|---|---|
| `bff/src/main/java/de/devcafe/bff/OrdersRoute.java:42` | Nur `GET /api/bestellungen` weiterleiten | ja |
| `bff/src/main/java/de/devcafe/bff/OrdersRoute.java:56` | Nur die wörtliche Schreibweise des Pfads | ja |
| `bff/src/main/java/de/devcafe/bff/OrdersRoute.java:70` | Nur eigene Header an die API | ja |
| `bff/src/main/java/de/devcafe/bff/OrdersRoute.java:81` | Antwort der API filtern und begrenzen | ja |
| `bff/src/main/java/de/devcafe/bff/BffProperties.java:19` | Festes Ziel für das Access Token | ja |
| `bff/src/main/java/de/devcafe/bff/SecurityConfiguration.java:24` | Nur der Bereitschaftspfad zusätzlich offen | ja |
| `bff/src/main/java/de/devcafe/bff/SecurityConfiguration.java:29` | Ohne Session, Request-Cache, Logout | ja |
| `bff/src/main/resources/application.properties:12` | Client-Secret aus Datei | ja |
| `bff/src/main/resources/application.properties:16` | HTTP nur im internen Netz | ja |
| `bff/src/main/resources/application.properties:21` | Keine Weiterleitungen folgen | ja |
| `bff/src/main/resources/application.properties:23` | Zeitlimits zur Bestell-API | ja |
| `bff/src/main/resources/application.properties:28` | Keine statischen Dateien ausliefern | ja |

### order-api

| Stelle | Zweck | Kommentar |
|---|---|---|
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:54` | Feste Adresse der Schlüssel | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:57` | Ablauf ohne Toleranz prüfen | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:60` | Empfänger (`aud`) prüfen | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:66` | Aussteller nur mit HTTPS | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:85` | Alles gesperrt, was nicht erlaubt ist | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:97` | Ohne Session | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:101` | 401 statt 403, 404 für gesperrte Pfade | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:128` | Metadaten nicht ohne Token veröffentlichen | ja |
| `order-api/src/main/java/de/devcafe/orderapi/SecurityConfiguration.java:138` | Header `WWW-Authenticate: Bearer` | ja |
| `order-api/src/main/resources/application.properties:5` | Keine Dateien ausliefern | ja |

### client

| Stelle | Zweck | Kommentar |
|---|---|---|
| `client/src/app/data/csrf.interceptor.ts:8` | `X-CSRF` nur an eigene Pfade | ja |
| `client/src/app/domain/own-paths.ts:6` | Welche Pfade die eigenen sind | ja |
| `client/src/app/domain/responses.ts:44` | Nur sichere Logout-Adresse öffnen | ja |
| `client/src/app/app.config.ts:8` | XSRF-Schutz von Angular aus | ja |
| `client/src/app/app.ts:15` | Nichts im Browser speichern | ja |
| `client/src/app/app.ts:23` | Warnung bei unbestätigter Abmeldung | ja |
| `client/src/app/app.ts:30` | Nur feste Fehlertexte | ja |
| `client/src/app/app.ts:128` | 401 startet keinen Login | ja |
| `client/src/app/app.html:11` | Login nur auf Wunsch | ja |
| `client/check-output.mjs:1` | Build passt zur Content Security Policy | ja |
| `client/pnpm-workspace.yaml:1` | Schutz gegen Angriffe über Pakete | ja |

### demo/gateway

| Stelle | Zweck | Kommentar |
|---|---|---|
| `demo/gateway/nginx.conf:10` | Version des Servers verbergen | ja |
| `demo/gateway/nginx.conf:16` | Kein Zugriffslog (Codes, Tokens) | ja |
| `demo/gateway/nginx.conf:26` | Größenlimits für Anfragen | ja |
| `demo/gateway/nginx.conf:30` | Nur TLS 1.2 und 1.3 | ja |
| `demo/gateway/nginx.conf:34` | Keine TLS-Session-Tickets | ja |
| `demo/gateway/nginx.conf:43` | Getrennte Zähler je Herkunft | ja |
| `demo/gateway/nginx.conf:53` | Begrenzung für `/bff/login` | ja |
| `demo/gateway/nginx.conf:63` | Unbekannte Namen ablehnen | ja |
| `demo/gateway/nginx.conf:74` | Sicherheitsheader der Anwendung | ja |
| `demo/gateway/nginx.conf:79` | Content Security Policy | ja |
| `demo/gateway/nginx.conf:84` | Mehrdeutige Pfade abweisen | ja |
| `demo/gateway/nginx.conf:87` | Weiterleitungs-Header überschreiben | ja |
| `demo/gateway/nginx.conf:105` | Erlaubnisliste für BFF und Dateien | ja |
| `demo/gateway/nginx.conf:131` | Sicherheitsheader des Identity Servers | ja |
| `demo/gateway/nginx.conf:139` | Mehrdeutige Pfade abweisen (Identity Server) | ja |
| `demo/gateway/nginx.conf:153` | Erlaubnisliste Keycloak, keine Verwaltung | ja |
| `demo/gateway/Dockerfile:13` | Abhängigkeiten nach Lockfile und Schutzregeln | ja |
| `demo/gateway/Dockerfile:29` | Nicht als root | ja |
| `demo/gateway/Dockerfile.dockerignore:1` | Nur Benötigtes ins Image | ja |

### demo/keycloak

| Stelle | Zweck | Kommentar |
|---|---|---|
| `demo/keycloak/start.sh:9` | Geheimnisse aus Dateien | ja |
| `demo/keycloak/Dockerfile:18` | Nicht als root | ja |
| `demo/keycloak/realm-devcafe.json:5` | Nur HTTPS (`sslRequired`) | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:6` | Keine Registrierung, kein Passwort-Reset | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:13` | Dauer der Sitzung | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:15` | Refresh Token nur einmal gültig | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:27` | Kein Implicit Flow, kein Passwort-Grant | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:31` | `fullScopeAllowed` aus | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:32` | Feste Rückgabeadresse | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:35` | PKCE S256 | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:46` | Empfänger `order-api` | nur in `demo/keycloak/README.md` |
| `demo/keycloak/realm-devcafe.json:54` | Eingebaute Clients abgeschaltet | nur in `demo/keycloak/README.md` |

### Zusätzlich (außerhalb der genannten Ordner)

| Stelle | Zweck | Kommentar |
|---|---|---|
| `demo/compose.yaml:10` | Container ohne Root und Rechte, Logs begrenzt | ja |
| `demo/compose.yaml:61` | Port nur auf 127.0.0.1 | ja |
| `demo/certificate/functions.sh:9` | Zertifizierungsstelle auf die zwei Namen beschränkt | ja |
