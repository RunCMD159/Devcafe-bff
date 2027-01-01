# Spec: Demoprojekte zu Token Handler und Backend for Frontend

- Status: approved
- Idea: ./idea.md
- Version: 2

## Context
Ein lokal lauffähiges Demosystem zeigt die sieben Schritte aus [Kapitel 7](../../docs/praesentation/07-live-demo.md) der Präsentation. Es besteht aus Client, BFF, Token-Handler-Library, Bestell-API und Identity Server. Vortragende nutzen es live, Teilnehmende starten es später auf dem eigenen Rechner. Problem, Optionen und Risiken stehen in [idea.md](./idea.md).

Kapitel 7 und die [Vertiefung](../../docs/praesentation/vertiefung-ablaeufe.md) sind die Vorgabe für das sichtbare Verhalten. Diese Spezifikation ergänzt vor allem Fehlerfälle und Grenzen. Anforderungen ohne eigenes Kapitel dort sind Festlegungen dieser Spezifikation.

## Begriffe
Token Handler, BFF und Vortragspfad sind wie in der [Spezifikation der Präsentation](../001-bff-praesentation/spec.md) verwendet.

| Begriff | Bedeutung in dieser Spezifikation |
|---|---|
| Demosystem | Alle Teile zusammen, ohne das Gegenbeispiel |
| Client | Browser-Anwendung unter `app.example.com` |
| Library | Token Handler als eigenständiges, wiederverwendbares Modul |
| Bestell-API | Nachgelagerte API mit erfundenen Bestellungen |
| Identity Server | Authorization Server unter `login.example.com` |
| Gegenbeispiel | Eigener, unsicherer Browser-Client mit lesbarem Token |
| Vorbereitung | Einmaliges Laden, Bauen und Einrichten mit Netzwerk |

## Scope
**In:**
- Token-Handler-Library in Version 0.x für Spring Boot mit Servlet-Stack
- BFF, Client, Bestell-API und vorkonfigurierter Identity Server
- Start, Einrichtung und Rückbau auf macOS, Windows mit WSL2 und Linux
- Automatische Prüfung der sieben Demo-Schritte
- Optionales Gegenbeispiel

**Out (non-goals):**
- Stabile API, Veröffentlichung und dauerhafte Pflege der Library
- WebFlux und Quarkus
- Clientseitige Sessions, gemeinsamer Session-Speicher und mehrere BFF-Instanzen
- Back-Channel Logout
- Produktiver Betrieb und Cloud-Deployment
- Native Mobile App
- Eigene Implementierung von OAuth, OpenID Connect oder Kryptografie
- Screenshots und Probelauf (T-017 der Präsentation)

## User stories
- Als **Vortragende:r** möchte ich die sieben Schritte offline und mit vorhersehbaren Ergebnissen zeigen, damit der Vortrag nicht von Zufällen abhängt.
- Als **Teilnehmende:r** möchte ich die Demo nur mit Docker und einer Anleitung starten, damit ich das Gezeigte selbst nachvollziehen kann.
- Als **Entwickler:in** möchte ich den Token Handler als getrennten Baustein lesen und einbinden, damit ich ihn vom BFF unterscheiden kann.
- Als **Lernende:r** möchte ich das BFF mit einem unsicheren Client vergleichen, damit ich den Unterschied selbst sehe.

## Requirements

### Login und Session

### REQ-025: Login starten
Wenn der Browser `/bff/login` aufruft, muss das BFF ihn mit Authorization Code und PKCE zum Identity Server weiterleiten.

Acceptance criteria:
- [ ] Given ein abgemeldeter Browser, when er `GET /bff/login` aufruft, then erhält er 302 zu `login.example.com` mit `response_type=code`, `state`, `code_challenge` und `code_challenge_method=S256`.
- [ ] Given diese Antwort, when sie geprüft wird, then setzt sie das Cookie `__Host-login` und enthält keinen PKCE-Verifier.

### REQ-026: Login abschließen
Wenn der Browser mit gültigem `code` und `state` zu `/bff/callback` zurückkehrt, muss das BFF eine neue Session anlegen.

Acceptance criteria:
- [ ] Given eine erfolgreiche Anmeldung, when der Callback beantwortet wird, then lautet die Antwort 303 zur Startseite, setzt `__Host-session` und löscht `__Host-login`.
- [ ] Given ein vor dem Login gesetzter Wert für `__Host-session`, when der Login abgeschlossen ist, then ist der alte Wert ungültig.

### REQ-027: Login schlägt fehl
Wenn der Callback ungültig ist, muss das BFF die Anmeldung ohne Session abbrechen.

Acceptance criteria:
- [ ] Given ein fehlender, falscher oder bereits benutzter `state`, when der Callback eintrifft, then lautet die Antwort 400 und es wird kein `__Host-session` gesetzt.
- [ ] Given eine Fehlerantwort des Identity Servers oder ein abgelehnter `code`, when der Callback eintrifft, then lautet die Antwort 400 und nennt weder `code` noch Tokens.

### REQ-028: Session-Cookie
Das BFF muss die Session ausschließlich über ein geschütztes Cookie mit zufälliger Kennung zuordnen.

Acceptance criteria:
- [ ] Given das Cookie `__Host-session`, when seine Attribute geprüft werden, then trägt es `HttpOnly`, `Secure`, `SameSite=Strict` und `Path=/`, aber kein `Domain`.
- [ ] Given zwei Anmeldungen desselben Benutzers, when die Cookie-Werte verglichen werden, then sind sie verschieden und enthalten kein Token.

### REQ-029: Keine Tokens im Browser
Das BFF muss Access und Refresh Token vom Browser fernhalten.

Acceptance criteria:
- [ ] Given die sieben Demo-Schritte, when alle Anfragen und Antworten des Browsers aufgezeichnet werden, then enthält keine davon ein Access oder Refresh Token.
- [ ] Given ein angemeldeter Browser, when JavaScript `document.cookie`, `localStorage`, `sessionStorage` und IndexedDB liest, then findet es weder Tokens noch `__Host-session`.

### REQ-030: Ablauf der Session
Wenn eine Session 30 Minuten inaktiv oder 8 Stunden alt ist, muss das BFF sie serverseitig beenden.

Acceptance criteria:
- [ ] Given eine Session, die eines der beiden Limits überschritten hat, when der Browser eine API-Anfrage stellt, then lautet die Antwort 401.
- [ ] Given eine Session mit laufenden Anfragen, when 8 Stunden seit dem Login vergangen sind, then ist sie trotz Aktivität beendet.

### REQ-031: Angemeldeter Benutzer
Wenn der Client `GET /bff/user` aufruft, muss das BFF den Anzeigenamen des angemeldeten Benutzers liefern.

Acceptance criteria:
- [ ] Given eine gültige Session, when die Anfrage mit `X-CSRF: 1` gestellt wird, then enthält die Antwort nur den Anzeigenamen.
- [ ] Given keine gültige Session, when die Anfrage gestellt wird, then lautet die Antwort 401.

### API-Aufrufe

### REQ-032: API-Aufruf weiterleiten
Wenn eine erlaubte API-Anfrage eintrifft, muss das BFF sie mit dem Access Token der Session weiterleiten.

Acceptance criteria:
- [ ] Given eine gültige Session, when der Browser `GET /api/bestellungen` mit `X-CSRF: 1` sendet, then erhält er 200 und die Bestellungen.
- [ ] Given eine Anfrage mit Cookies und eigenem `Authorization`-Header, when sie bei der Bestell-API ankommt, then enthält sie nur das Access Token der Session und kein Cookie.

### REQ-033: Prüfreihenfolge
Das BFF muss bei API-Anfragen zuerst die Session, dann den CSRF-Header und zuletzt das Ziel prüfen.

Acceptance criteria:
- [ ] Given keine Session und kein Header, when eine API-Anfrage eintrifft, then lautet die Antwort 401.
- [ ] Given eine gültige Session, when eine Anfrage an ein nicht erlaubtes Ziel keinen Header trägt, then lautet die Antwort 403.
- [ ] Given eine abgewiesene Anfrage, when die Bestell-API geprüft wird, then ist dort nichts angekommen.

### REQ-034: Fehlender CSRF-Header
Wenn eine Anfrage des Client-Codes den Header `X-CSRF: 1` nicht trägt, muss das BFF sie ablehnen.

Acceptance criteria:
- [ ] Given eine gültige Session, when `GET /api/bestellungen`, `GET /bff/user` oder `POST /bff/logout` ohne Header oder mit anderem Wert eintrifft, then lautet die Antwort 403.
- [ ] Given ein CORS-Preflight von einer fremden Origin, auch von einer Nachbar-Subdomain, when er eintrifft, then enthält die Antwort keine CORS-Freigabe.

### REQ-035: Nicht erlaubte Ziele
Wenn eine API-Anfrage keiner erlaubten Kombination aus Methode und Pfad entspricht, muss das BFF sie mit 404 ablehnen. Weist der Webserver eine Anfrage wegen unzulässiger Zeichen im Pfad schon vor jeder Verarbeitung ab, ist auch 400 zulässig.

Acceptance criteria:
- [ ] Given eine gültige Session mit Header, when ein unbekannter Pfad, eine nicht erlaubte Methode oder ein Pfad mit kodierten Zeichen wie `%2e%2e` angefragt wird, then lautet die Antwort 404, bei Abweisung durch den Webserver (etwa `%2F`, `%5c`, `%00`) 404 oder 400, und kein Aufruf verlässt das BFF.
- [ ] Given eine Anfrage mit fremdem Host in Pfad, Parameter oder Header, when sie verarbeitet wird, then geht das Access Token an keinen anderen Host als die Bestell-API.

### REQ-036: Bestell-API nicht nutzbar
Wenn die Bestell-API nicht innerhalb von 5 Sekunden verwertbar antwortet, muss das BFF 502 zurückgeben.

Acceptance criteria:
- [ ] Given eine gestoppte oder hängende Bestell-API, when der Client Bestellungen lädt, then erhält er nach höchstens 6 Sekunden 502 ohne interne Details.
- [ ] Given eine Weiterleitung oder ein 401 der Bestell-API, when das BFF sie erhält, then folgt es ihr nicht und antwortet mit 502; die Session bleibt bestehen.

### REQ-037: Zugriff auf die Bestell-API
Wenn eine Anfrage kein gültiges Access Token für die Bestell-API trägt, muss die Bestell-API sie mit 401 ablehnen.

Acceptance criteria:
- [ ] Given ein fehlendes, abgelaufenes, manipuliertes oder für einen anderen Empfänger ausgestelltes Token, when die Bestell-API direkt aufgerufen wird, then lautet die Antwort 401.

### Refresh

### REQ-038: Access Token erneuern
Wenn das Access Token bei einer API-Anfrage abgelaufen ist, muss das BFF es ohne Beteiligung des Browsers erneuern.

Acceptance criteria:
- [ ] Given ein abgelaufenes Access Token, when der Client Bestellungen lädt, then erhält er 200, und der Browser sendet keine Anfrage an `login.example.com`.
- [ ] Given ein Access Token mit mehr als 10 Sekunden Restlaufzeit, when der Client Bestellungen lädt, then findet kein Refresh statt.
- [ ] Given ein neues Refresh Token in der Antwort des Identity Servers, when der nächste Refresh stattfindet, then wird das neue verwendet.

### REQ-039: Gleichzeitige Anfragen beim Refresh
Während ein Refresh für eine Session läuft, muss das BFF weitere Anfragen derselben Session dessen Ergebnis nutzen lassen.

Acceptance criteria:
- [ ] Given ein abgelaufenes Access Token, when 10 Anfragen derselben Session gleichzeitig eintreffen, then gibt es genau einen Refresh und alle Anfragen erhalten 200.

### REQ-040: Refresh Token ungültig
Wenn der Identity Server das Refresh Token ablehnt, muss das BFF die Session beenden.

Acceptance criteria:
- [ ] Given ein widerrufenes Refresh Token und ein abgelaufenes Access Token, when der Client Bestellungen lädt, then lautet die Antwort 401 und löscht `__Host-session`.

### REQ-041: Identity Server nicht erreichbar
Wenn der Identity Server beim Einlösen des Codes oder beim Refresh nicht innerhalb von 5 Sekunden antwortet, muss das BFF 503 zurückgeben.

Acceptance criteria:
- [ ] Given ein gestoppter Identity Server und ein abgelaufenes Access Token, when der Client Bestellungen lädt, then erhält er nach höchstens 6 Sekunden 503, und die Session bleibt bestehen.
- [ ] Given ein gestoppter Identity Server, when der Callback eintrifft, then lautet die Antwort 503 und es entsteht keine Session.

### Logout

### REQ-042: Logout
Wenn der Client `POST /bff/logout` aufruft, muss das BFF die Session beenden und die Logout-Adresse des Identity Servers liefern.

Acceptance criteria:
- [ ] Given eine gültige Session, when der Logout abgeschlossen ist, then ist `__Host-session` gelöscht, und eine Anfrage mit dem alten Cookie-Wert erhält 401.
- [ ] Given derselbe Logout, when das Refresh Token danach beim Identity Server verwendet wird, then lehnt dieser es ab.
- [ ] Given die gelieferte Adresse, when der Browser sie öffnet, then kehrt er zur Anwendung zurück, und eine erneute Anmeldung verlangt Zugangsdaten.

### REQ-043: Logout bei gestörtem Identity Server
Wenn der Widerruf des Refresh Token fehlschlägt, muss das BFF die lokale Session trotzdem beenden.

Acceptance criteria:
- [ ] Given ein gestoppter Identity Server, when der Client sich abmeldet, then ist die Session nach höchstens 6 Sekunden beendet und das Log enthält eine Warnung ohne Tokenwert.

### Client

### REQ-044: Oberfläche des Clients
Der Client muss Anmelden, Laden der Bestellungen und Abmelden als sichtbare Aktionen anbieten.

Acceptance criteria:
- [ ] Given ein abgemeldeter Benutzer, when die Anwendung geöffnet wird, then ist nur „Anmelden“ als Aktion verfügbar, und es startet kein automatischer Login.
- [ ] Given ein angemeldeter Benutzer, when er „Bestellungen laden“ wählt, then sieht er die Bestellungen und seinen Anzeigenamen.
- [ ] Given ein abgeschlossener Logout, when die Anwendung wieder erscheint, then ist sie im abgemeldeten Zustand und startet keinen neuen Login.

### REQ-045: Fehler im Client
Wenn ein Aufruf fehlschlägt, muss der Client eine verständliche Meldung auf Deutsch anzeigen.

Acceptance criteria:
- [ ] Given eine Antwort 401, when sie eintrifft, then zeigt der Client, dass die Sitzung beendet ist, und bietet „Anmelden“ an.
- [ ] Given 502, 503 oder keine Verbindung, when der Aufruf endet, then erscheint eine Meldung mit der Möglichkeit, es erneut zu versuchen.
- [ ] Given eine leere Bestellliste, when sie geladen ist, then steht dort, dass es keine Bestellungen gibt.

### Library

### REQ-046: Eigenständige Library
Die Library muss Login, Token-Ablage, Refresh, Session-Cookie und Logout ohne Bezug zur Demo bereitstellen.

Acceptance criteria:
- [ ] Given eine minimale fremde Spring-Boot-Anwendung, when sie nur die Library einbindet und konfiguriert, then bestehen dort die Prüfungen zu REQ-025 bis REQ-028 sowie REQ-038 bis REQ-043.
- [ ] Given die Library, when ihre Abhängigkeiten geprüft werden, then hängt sie weder vom BFF noch von dessen Routing ab.

### REQ-047: Austauschbare Token-Ablage
Wo eine Anwendung eine eigene Ablage für Sessions und Tokens bereitstellt, muss die Library diese verwenden.

Acceptance criteria:
- [ ] Given eine Test-Ablage in der Anwendung, when Login, Refresh und Logout ablaufen, then gehen alle Zugriffe an diese Ablage und keine Daten an die mitgelieferte.

### REQ-048: Ungültige Konfiguration
Wenn eine Pflichtangabe fehlt oder unsicher ist, muss die Library den Start der Anwendung abbrechen.

Acceptance criteria:
- [ ] Given ein fehlendes Client-Secret oder eine Adresse des Identity Servers ohne HTTPS, when die Anwendung startet, then bricht sie mit einer Meldung ab, die die betroffene Einstellung nennt, aber keinen geheimen Wert.

### Start und Betrieb

### REQ-049: Einrichtung
Die Anleitung muss die Vorbereitung für macOS, Windows mit WSL2 und Linux Schritt für Schritt beschreiben.

Acceptance criteria:
- [ ] Given ein Rechner nur mit Docker und Browser, when eine nicht beteiligte Person der Anleitung folgt, then erreicht sie die Anwendung unter `https://app.example.com` ohne Zertifikatswarnung.
- [ ] Given jeder Schritt, der Administratorrechte braucht, when er gelesen wird, then nennt er Zweck und Wirkung.

### REQ-050: Start
Wenn das Demosystem gestartet wird, muss ein einziger Befehl alle Teile bereitstellen und deren Bereitschaft melden.

Acceptance criteria:
- [ ] Given eine abgeschlossene Vorbereitung und kein Netzwerk, when der Startbefehl ausgeführt wird, then meldet er die Bereitschaft, und alle sieben Schritte funktionieren.
- [ ] Given ein Neustart, when das System bereit ist, then sind Benutzer und Bestellungen im Ausgangszustand.

### REQ-051: Start nicht möglich
Wenn eine Voraussetzung für den Start fehlt, muss der Startbefehl mit einer Meldung abbrechen, die Ursache und Abhilfe nennt.

Acceptance criteria:
- [ ] Given ein belegter Port, ein fehlender Hosts-Eintrag oder ein fehlendes Zertifikat, when der Startbefehl läuft, then endet er mit Fehlerstatus und nennt genau diese Ursache.

### REQ-052: Rückbau
Die Anleitung muss beschreiben, wie sich alle Änderungen am Rechner rückgängig machen lassen.

Acceptance criteria:
- [ ] Given eine eingerichtete Demo, when dem Rückbau gefolgt wird, then sind Hosts-Einträge, vertrautes Zertifikat, Container und Images der Demo entfernt.

### REQ-053: Refresh sichtbar machen
Wenn ein Refresh stattfindet, muss das BFF genau einen lesbaren Log-Eintrag schreiben.

Acceptance criteria:
- [ ] Given ein erfolgreicher Refresh, when das Log gelesen wird, then nennt ein Eintrag das Ereignis und den Zeitpunkt, aber weder Token noch Session-ID.

### REQ-054: Kurze Laufzeit des Access Token
Das Demosystem muss eine einstellbare Laufzeit des Access Token mit dem Standardwert 60 Sekunden verwenden.

Acceptance criteria:
- [ ] Given die Standardeinstellung, when nach dem Login 60 Sekunden vergehen, then löst der nächste API-Aufruf einen Refresh aus.
- [ ] Given ein geänderter Wert, when das System neu startet, then gilt der neue Wert ohne Änderung am Code.

### Gegenbeispiel (optional)

### REQ-055: Unsicherer Vergleichs-Client
Wo das Gegenbeispiel aktiviert ist, muss es einen Browser-Client bereitstellen, dessen Access Token für JavaScript lesbar ist.

Acceptance criteria:
- [ ] Given ein angemeldeter Benutzer im Gegenbeispiel, when die Codezeilen aus Schritt 3 in der Konsole laufen, then ist das Access Token sichtbar.
- [ ] Given jede Seite des Gegenbeispiels, when sie angezeigt wird, then steht dort sichtbar „Unsicheres Beispiel – nicht als Vorlage verwenden“.

### REQ-056: Gegenbeispiel getrennt halten
Solange das Gegenbeispiel nicht ausdrücklich aktiviert ist, muss das Demosystem ohne es laufen.

Acceptance criteria:
- [ ] Given der normale Startbefehl, when das System bereit ist, then ist das Gegenbeispiel nicht erreichbar, und der Identity Server lehnt dessen Anmeldung ab.
- [ ] Given das aktivierte Gegenbeispiel, when die Prüfungen der sieben Schritte laufen, then bestehen sie unverändert.

## Non-functional requirements

### NFR-008: Übereinstimmung mit dem Vortrag
Alle sieben Schritte aus Kapitel 7 müssen automatisch gegen das vollständige lokale Demosystem geprüft werden. 10 Durchläufe in Folge müssen ohne Fehler enden.

### NFR-009: Dauer
Nach der Vorbereitung muss das System auf dem Vortragsrechner in höchstens 120 Sekunden bereit sein. Das Laden der Bestellungen darf auch mit Refresh höchstens 1 Sekunde dauern.

### NFR-010: Ressourcen
Das laufende Demosystem ohne Gegenbeispiel darf höchstens 4 GB Arbeitsspeicher belegen.

### NFR-011: Plattformen
Das Demosystem muss auf macOS (ARM), Windows 11 mit WSL2 und Linux laufen. Die sieben Schritte müssen in den aktuellen Versionen von Chrome, Edge und Firefox funktionieren. Nachweis: automatisch unter Linux mit Chromium und Firefox, sonst manuelles Protokoll.

### NFR-012: Geheimnisse
Client-Secret, private Schlüssel und Zertifikate müssen je Rechner erzeugt werden und dürfen weder im Repository noch in Images stehen. Fest dokumentiert sind nur die Passwörter erfundener Benutzer. Nachweis: Secret-Scan mit 0 Funden.

### NFR-013: Lokales Zertifikat
Das Zertifikat darf nur für die Hostnamen der Demo gelten und höchstens 90 Tage gültig sein. Muss der Rechner einer eigenen Zertifizierungsstelle vertrauen, darf diese keine anderen Namen bestätigen können.

### NFR-014: Netzwerk-Angriffsfläche
Alle Ports müssen nur auf der lokalen Schnittstelle des Rechners erreichbar sein. Die Bestell-API darf vom Browser aus nur über das BFF erreichbar sein; aktiviertes Gegenbeispiel ausgenommen.

### NFR-015: Sichere Antworten
Alle Seiten des Clients müssen eine Content Security Policy ohne `unsafe-inline` und `unsafe-eval` für Skripte senden, dürfen nicht in fremde Frames eingebettet werden und laden 0 externe Ressourcen. Antworten unter `/bff` und `/api` müssen `Cache-Control: no-store` tragen.

### NFR-016: Protokollierung
Fehlgeschlagener Login, abgewiesener CSRF-Header, abgelehntes Ziel, Refresh und Logout müssen je einen Log-Eintrag erzeugen. Logs dürfen auf keiner Stufe der Standardkonfiguration Tokens, Codes, Cookies, Session-IDs oder Passwörter enthalten. Nachweis: Test, der die Logs der sieben Schritte nach den echten Werten durchsucht.

### NFR-017: Supply Chain
Alle Abhängigkeiten müssen auf exakte Versionen und Container-Images auf Digests fixiert sein. Neue Versionen werden frühestens 7 Tage nach Veröffentlichung übernommen, Installationsskripte sind standardmäßig gesperrt. Scans melden 0 bekannte Schwachstellen der Stufen „hoch“ und „kritisch“; Ausnahmen brauchen Begründung und Ablaufdatum. Für Library, BFF, API und Client entsteht je eine SBOM.

### NFR-018: Barrierefreiheit
Der Client muss WCAG 2.2 AA in einer automatisierten Prüfung mit 0 Verstößen bestehen, per Tastatur bedienbar und bei 200 % Zoom sowie 320 px Breite nutzbar sein. Fehlermeldungen werden Screenreadern angekündigt.

### NFR-019: Verständlicher Code
Jede sicherheitsrelevante Stelle muss einen englischen Kommentar mit dem Grund haben. Oberfläche und Anleitung sind auf Deutsch. Nachweis: Review anhand einer Liste dieser Stellen.

### NFR-020: Reifegrad der Library
Version und Anleitung müssen die Library als 0.x ohne Freigabe für den Produktiveinsatz kennzeichnen und ihre bekannten Grenzen nennen, mindestens die Ablage im Speicher und das fehlende Rate Limiting.

Nicht anwendbar: Rate Limiting (nur lokal erreichbar), Datenmigration, Feature Flags und LLM-Risiken.

## Data and privacy
Keine echten personenbezogenen Daten. Benutzer und Bestellungen sind erfunden. Sessions und Tokens liegen nur im Arbeitsspeicher des BFF und sind nach dessen Neustart weg. Es gibt weder Analyse- noch Tracking-Funktionen und keine Drittanbieter.

## Interfaces and contracts
Neue Schnittstellen, es gibt noch keine bestehenden Nutzer. Fehlerantworten enthalten Status und kurze Beschreibung, keine internen Details.

| Schnittstelle | Erfolg | Fehler | Herkunft |
|---|---|---|---|
| `GET /bff/login` | 302 | – | Kapitel 7, Vertiefung |
| `GET /bff/callback` | 303 | 400, 503 | Kapitel 7, Vertiefung |
| `GET /bff/user` | 200 mit Anzeigename | 401, 403 | Kapitel 2, hier festgelegt |
| `POST /bff/logout` | 200 mit `logoutUrl` | 401, 403 | Vertiefung |
| `GET /api/bestellungen` | 200 mit Bestellungen | 401, 403, 404, 502, 503 | Vertiefung |

Alle Aufrufe außer Login und Callback brauchen `X-CSRF: 1`. Die Einstellungen der Library sind bei 0.x noch kein stabiler Vertrag.

## Assumptions
- `app.example.com` und `login.example.com` lassen sich auf allen Plattformen lokal einrichten. Der Durchstich prüft das zuerst. Scheitert er, ändern sich REQ-028, REQ-049 und die Hostnamen in einer neuen Version, ebenso Kapitel 7 und die Vertiefung.
- Safari wird nicht zugesichert, da sein Verhalten nicht geprüft ist.
- 30 Minuten, 8 Stunden, 5, 60, 120 Sekunden, 1 Sekunde, 4 GB und 90 Tage sind Vorschläge ohne Messung. Der Durchstich überprüft Startzeit und Speicher.
- Der Vortragsrechner läuft unter Linux.

## Open questions
Keine blockiert den Plan.
- Wer testet auf macOS und auf Windows mit WSL2? Nötig für die Abnahme des Durchstichs.
- Über welches Repository und unter welcher Lizenz erhalten Teilnehmende den Code? Nötig vor der Weitergabe.
- Welches Projekt nutzt die Library als Erstes? Nötig vor der Folgespezifikation.

## Changelog
- v1 (2026-12-30): Erste Fassung
- v2 (2027-01-01): REQ-035 erlaubt 400, wenn der Webserver einen Pfad schon vor der Verarbeitung abweist
