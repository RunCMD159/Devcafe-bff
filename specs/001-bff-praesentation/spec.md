# Spec: DevCafe-Präsentation zu Token Handler und Backend for Frontend

- Status: approved
- Idea: ./idea.md
- Version: 2

## Context
Die Präsentation vermittelt im DevCafe gemeinsames Grundwissen zu Token Handler und Backend for Frontend (BFF). Sie beginnt managementtauglich und wird danach technisch tiefer. Markdown ist die einzige Quelle, gezeigt wird ein Export im Browser oder als PDF. Die Inhalte entstehen vor den Demoprojekten, der Vortrag findet erst mit lauffähiger Live-Demo statt. Problem, Optionen und Risiken stehen in [idea.md](./idea.md).

## Begriffe
| Begriff | Bedeutung in dieser Spezifikation |
|---|---|
| Präsentation | Alle Kapitel zusammen, einschließlich Übersichtsseite und Vertiefungen |
| Vortragspfad | Die Teile, die im Vortrag gezeigt werden, in fester Reihenfolge |
| Vertiefung | Inhalt zum Nachlesen, nicht Teil des Vortragspfads |
| Token Handler | Baustein für Login, Token-Ablage, Refresh und Session-Cookies |
| BFF | Backend für genau ein Frontend; nutzt den Token Handler und ergänzt Routing und frontendspezifische APIs |

## Scope
**In:**
- Übersichtsseite, Kapitel und Vertiefungen in Markdown
- Vortragspfad mit Zeitbudget
- Ablaufdiagramme, ELI5-Erklärungen und Vergleiche
- Kapitel zu nativen Mobile Apps mit Best Practices
- Export für den Browser und als PDF
- Ablauf der Live-Demo und Ersatz bei einem Ausfall

**Out (non-goals):**
- OAuth-/OIDC-Grundkurs
- Vergleich von Identity-Providern oder kommerziellen Gateways
- Ausführliche Behandlung von Supply-Chain-Schutz und Tests
- Demo einer nativen Mobile App
- Umsetzung der Demoprojekte (eigene Spezifikation)
- PowerPoint

## User stories
- Als **Manager:in** möchte ich Nutzen und Risiken ohne Vorwissen verstehen, damit ich technische Vorschläge einordnen kann.
- Als **Entwickler:in** möchte ich die Abläufe und nötigen Absicherungen kennen, damit ich eine Architektur beurteilen kann.
- Als **Vortragende:r** möchte ich einen zeitlich geplanten Pfad mit Demo-Ersatz, damit der Vortrag auch bei Störungen funktioniert.
- Als **Leser:in** möchte ich Details und Quellen später nachschlagen, damit ich nicht auf den Vortrag angewiesen bin.

## Requirements

### Aufbau

### REQ-001: Übersichtsseite
Die Präsentation muss mit einer Übersichtsseite beginnen, die Problem, Token Handler, BFF und deren Nutzen ohne vorausgesetztes Fachwissen erklärt.

Acceptance criteria:
- [ ] Given die Übersichtsseite, when ihr Text geprüft wird, then ist jeder Fachbegriff bei der ersten Verwendung in höchstens zwei Sätzen erklärt.
- [ ] Given die Übersichtsseite, when sie geprüft wird, then enthält sie weder Code noch Protokollparameter.
- [ ] Given eine nicht technische Testperson, when sie nur die Übersichtsseite gelesen hat, then kann sie Token Handler und BFF in eigenen Worten unterscheiden.

### REQ-002: Vortragspfad
Die Präsentation muss einen Vortragspfad ausweisen, der Reihenfolge und geplante Dauer jedes Abschnitts nennt.

Acceptance criteria:
- [ ] Given der Vortragspfad, when er geprüft wird, then hat jeder Abschnitt eine Minutenangabe und einen funktionierenden Link.
- [ ] Given ein Kapitel mit Vertiefung, when es geöffnet wird, then ist die Vertiefung sichtbar als solche gekennzeichnet.

### Inhalte

### REQ-003: Aktuelle Sicherheitsmechanismen
Die Präsentation muss die gängigen Mechanismen zur Absicherung von Webanwendungen mit Vor- und Nachteilen vergleichen.

Acceptance criteria:
- [ ] Given die Vergleichstabelle, when sie geprüft wird, then enthält sie mindestens: serverseitige Session ohne OAuth, OAuth-Client im Browser, Token-Mediating Backend und BFF.
- [ ] Given ein Mechanismus in der Tabelle, when sein Eintrag gelesen wird, then nennt er Token-Speicherort, mindestens einen Vorteil und mindestens einen Nachteil.

### REQ-004: Veraltete Verfahren
Wenn die Präsentation ein nicht mehr empfohlenes Verfahren erwähnt, muss sie es als veraltet kennzeichnen und die empfohlene Alternative nennen.

Acceptance criteria:
- [ ] Given die Kapitel, when nach Implicit Grant und Resource Owner Password Credentials Grant gesucht wird, then sind beide mindestens einmal erwähnt, als veraltet markiert und mit Alternative versehen.

### REQ-005: Token Handler
Die Präsentation muss die Aufgaben eines Token Handlers erklären.

Acceptance criteria:
- [ ] Given das Kapitel, when es gelesen wird, then behandelt es Login, Token-Ablage, Refresh, Session-Cookies und Logout.
- [ ] Given das Kapitel, when es gelesen wird, then beantwortet es, welche Daten der Browser erhält und welche nicht.

### REQ-006: Backend for Frontend
Die Präsentation muss die Aufgaben eines BFF erklären.

Acceptance criteria:
- [ ] Given das Kapitel, when es gelesen wird, then behandelt es Routing, frontendspezifische APIs und die Weitergabe des Access Tokens an nachgelagerte APIs.

### REQ-007: Begriffsabgrenzung
Die Präsentation muss die Arbeitsdefinitionen von Token Handler und BFF gegeneinander und gegen abweichende Verwendungen abgrenzen.

Acceptance criteria:
- [ ] Given die Abgrenzung, when sie gelesen wird, then zeigt ein Diagramm den Token Handler als Baustein des BFF.
- [ ] Given die Abgrenzung, when sie gelesen wird, then weist ein Hinweis auf das gleichnamige Architekturmuster von Curity hin.

### REQ-008: Entscheidungshilfe
Die Präsentation muss anhand beantwortbarer Fragen zu einer Empfehlung für eine Architektur führen.

Acceptance criteria:
- [ ] Given die Entscheidungshilfe, when ein beliebiger Pfad verfolgt wird, then endet er mit genau einer Empfehlung und einer Begründung.
- [ ] Given die Entscheidungshilfe, when alle Pfade geprüft werden, then führt mindestens einer zu einer Lösung ohne BFF.

### REQ-009: Vor- und Nachteile
Die Präsentation muss Vor- und Nachteile von Token Handler und BFF darstellen.

Acceptance criteria:
- [ ] Given die Darstellung, when sie gelesen wird, then deckt sie Sicherheit, Betrieb, Skalierung und Entwicklungsaufwand ab.
- [ ] Given die Darstellung, when sie gelesen wird, then nennt sie mindestens drei Nachteile.

### REQ-010: Zusätzliche Absicherungen
Die Präsentation muss die beim Einsatz eines BFF zusätzlich notwendigen Absicherungen als Checkliste nennen.

Acceptance criteria:
- [ ] Given die Checkliste, when sie geprüft wird, then enthält sie mindestens: Cookie-Attribute, CSRF-Schutz, Content Security Policy, Session-Ablauf, Logout und Beschränkung der erreichbaren Ziel-APIs.
- [ ] Given ein Punkt der Checkliste, when er gelesen wird, then nennt er die abgewehrte Bedrohung.
- [ ] Given der Punkt zum CSRF-Schutz, when er gelesen wird, then erklärt er, wann SameSite-Cookies allein nicht ausreichen.

### REQ-011: Verbleibendes Risiko
Wenn die Präsentation den Sicherheitsgewinn eines BFF beschreibt, muss sie im selben Kapitel das verbleibende Risiko durch Schadcode im Browser nennen.

Acceptance criteria:
- [ ] Given das Kapitel, when es gelesen wird, then steht dort ausdrücklich, dass Schadcode weiterhin Anfragen über den Browser an das BFF senden kann.
- [ ] Given die gesamte Präsentation, when sie geprüft wird, then bezeichnet keine Stelle ein BFF als Schutz vor XSS.

### REQ-012: Ablaufdiagramme
Die Präsentation muss die zentralen Abläufe eines BFF als Diagramme zeigen.

Acceptance criteria:
- [ ] Given die Kapitel, when die Diagramme geprüft werden, then gibt es je eines für Login, API-Aufruf, Token-Refresh und Logout.
- [ ] Given ein Ablaufdiagramm, when es gelesen wird, then ist erkennbar, wo sich Tokens und Cookies befinden.

### REQ-013: ELI5 und Vergleiche
Die Präsentation muss Token Handler, BFF und Token-Diebstahl jeweils mit einer einfachen Erklärung und einem Alltagsvergleich beschreiben.

Acceptance criteria:
- [ ] Given jedes der drei Themen, when der zugehörige Abschnitt geprüft wird, then enthält er eine gekennzeichnete ELI5-Erklärung mit höchstens fünf Sätzen und einen Alltagsvergleich.

### REQ-014: Native Mobile Apps
Die Präsentation muss native Mobile Apps gegenüber Browser-Anwendungen einordnen und aktuelle Best Practices nennen.

Acceptance criteria:
- [ ] Given das Kapitel, when es gelesen wird, then erklärt es, warum sich die Token-Ablage in Mobile Apps vom Browser unterscheidet und wann ein eigenes Backend trotzdem sinnvoll ist.
- [ ] Given die Best Practices, when sie geprüft werden, then behandeln sie mindestens: Login über den externen Browser statt eingebetteter WebView, Authorization Code mit PKCE, sichere Redirects, Token-Ablage im sicheren Speicher des Betriebssystems und den Verzicht auf eingebettete Client-Secrets.

### REQ-015: Verweis auf Supply Chain und Tests
Die Präsentation muss kurz auf Supply-Chain-Schutz und Tests in den Demoprojekten verweisen.

Acceptance criteria:
- [ ] Given der Verweis, when er geprüft wird, then umfasst er höchstens 150 Wörter und nennt die Bedeutung beider Themen für ein BFF.

### REQ-016: Codebeispiele
Wo die Präsentation Codebeispiele enthält, muss sie die sicherheitsrelevanten Stellen kommentieren.

Acceptance criteria:
- [ ] Given ein Codebeispiel, when es geprüft wird, then erklärt mindestens ein Kommentar den Grund für die sicherheitsrelevante Stelle.

### REQ-017: Quellen
Die Präsentation muss normative Sicherheitsaussagen mit einer Primärquelle belegen.

Acceptance criteria:
- [ ] Given eine Aussage mit „muss“, „sollte“ oder „empfohlen“ zu einem Sicherheitsthema, when sie geprüft wird, then verweist sie auf eine IETF-, OWASP- oder Herstellerquelle mit Abschnitt.
- [ ] Given eine Quelle, when sie im Verzeichnis nachgeschlagen wird, then sind Titel, Link und Prüfdatum angegeben.

### REQ-018: Entwürfe als Quelle
Wenn eine zitierte Quelle nur ein Entwurf ist, muss die Präsentation sie als Entwurf kennzeichnen.

Acceptance criteria:
- [ ] Given ein Internet-Draft im Quellenverzeichnis, when der Eintrag gelesen wird, then stehen dort „Entwurf“ und die Versionsnummer.

### Live-Demo

### REQ-019: Demo-Ablauf
Die Präsentation muss für die Live-Demo die Schritte und die jeweils zu zeigende Aussage beschreiben.

Acceptance criteria:
- [ ] Given der Demo-Ablauf, when er geprüft wird, then hat jeder Schritt eine Aktion, ein erwartetes Ergebnis und eine Aussage.
- [ ] Given der Demo-Ablauf, when er durchgeführt wird, then zeigt mindestens ein Schritt, dass im Browser kein Access oder Refresh Token für JavaScript lesbar ist.

### REQ-020: Demo fällt aus
Wenn die Live-Demo während des Vortrags nicht funktioniert, muss die Präsentation einen Ersatz bieten, der dieselben Aussagen zeigt.

Acceptance criteria:
- [ ] Given keine laufende Demo und keine Netzwerkverbindung, when der Ersatz geöffnet wird, then ist jeder Demo-Schritt als Screenshot oder Aufzeichnung verfügbar.

### Export

### REQ-021: Browser-Export
Wenn der Browser-Export ausgelöst wird, muss er die gesamte Präsentation als im Browser lesbare Seiten erzeugen.

Acceptance criteria:
- [ ] Given die Markdown-Quellen, when der Export läuft, then sind alle Kapitel über eine Navigation erreichbar.
- [ ] Given der Export, when jedes Kapitel geöffnet wird, then sind alle Diagramme als Grafik sichtbar statt als Quelltext.

### REQ-022: PDF-Export
Wenn der PDF-Export ausgelöst wird, muss er die gesamte Präsentation als ein PDF erzeugen.

Acceptance criteria:
- [ ] Given die Markdown-Quellen, when der Export läuft, then enthält das PDF alle Kapitel in der Reihenfolge der Übersichtsseite und ein Inhaltsverzeichnis.
- [ ] Given das PDF im Format A4, when jede Seite geprüft wird, then ist kein Diagramm, Codeblock oder Tabelleninhalt abgeschnitten.

### REQ-023: Fehlerhafte Quellen
Wenn ein Diagramm nicht dargestellt werden kann, muss der Export mit einem Fehler abbrechen, der die betroffene Datei nennt.

Acceptance criteria:
- [ ] Given ein Diagramm mit Syntaxfehler, when der Export läuft, then endet er mit einem Fehlerstatus und nennt die Datei.

### REQ-024: Defekte interne Links
Wenn ein interner Link kein gültiges Ziel hat, muss der Export mit einem Fehler abbrechen, der Datei und Link nennt.

Acceptance criteria:
- [ ] Given ein Link auf ein nicht vorhandenes Kapitel, when der Export läuft, then endet er mit einem Fehlerstatus und nennt Datei und Link.

## Non-functional requirements

### NFR-001: Vortragsdauer
Der Vortragspfad soll einschließlich Live-Demo ungefähr 45 Minuten dauern, davon etwa 10 Minuten Demo und 3 Minuten Mobile Apps. Das ist ein Richtwert, keine Obergrenze. Verbindlich ist nur, dass Vortrag und Fragen in den Termin von höchstens 60 Minuten passen. Nachweis: gemessener Probelauf.

### NFR-002: Supply Chain des Exports
Alle Werkzeuge des Exports müssen auf exakte Versionen fixiert sein, einschließlich transitiver Abhängigkeiten. Installationsskripte sind standardmäßig gesperrt; jede Ausnahme ist begründet. Ein Schwachstellen-Scan meldet keine bekannten Schwachstellen der Stufe „hoch“ oder „kritisch“.

### NFR-003: Offline-Nutzung
Beide Exporte müssen ohne Netzwerkverbindung vollständig darstellbar sein. Beim Öffnen und Navigieren im Browser-Export gibt es 0 Anfragen an externe Server; davon ausgenommen sind angeklickte Quellenlinks.

### NFR-004: Keine Geheimnisse
Beispiele, Screenshots und Aufzeichnungen müssen frei von echten Zugangsdaten, Tokens, internen Hostnamen und personenbezogenen Daten sein. Nachweis: Secret-Scan mit 0 Funden und Sichtprüfung der Bilder.

### NFR-005: Barrierefreiheit
Der Browser-Export muss WCAG 2.2 AA in einer automatisierten Prüfung mit 0 Verstößen bestehen, per Tastatur bedienbar und bei 200 % Zoom lesbar sein. Jedes Diagramm hat eine Textbeschreibung mit derselben Kernaussage.

### NFR-006: Sprache
Alle Texte müssen auf Deutsch verfasst sein. Etablierte englische Fachbegriffe bleiben unverändert und stehen in einem Glossar.

### NFR-007: Aktualität
Alle Quellen müssen höchstens 30 Tage vor dem Vortrag erneut geprüft worden sein. Nachweis: Prüfdatum im Quellenverzeichnis.

Nicht anwendbar: Anmeldung, Berechtigungen, Rate Limiting, Migration und Leistungsbudgets, da nur statische Inhalte entstehen.

## Data and privacy
Keine personenbezogenen Daten. Der Export enthält weder Analyse- noch Tracking-Funktionen und bindet keine Drittanbieter ein. In der Demo werden nur erfundene Benutzer gezeigt.

## Interfaces and contracts
Keine APIs, Events oder Schemas. Schnittstelle zu den späteren Demoprojekten ist der Demo-Ablauf (REQ-019): Er gibt vor, was die Demo zeigen können muss.

## Maßgebliche Quellen
- [RFC 10017, OAuth 2.0 for Browser-Based Applications](https://www.rfc-editor.org/rfc/rfc10017.html) (August 2026): beschreibt BFF, Token-Mediating Backend und Browser-Based OAuth 2.0 Client in absteigender Sicherheit
- [RFC 9700, OAuth 2.0 Security Best Current Practice](https://www.rfc-editor.org/rfc/rfc9700.html) (Januar 2025)
- [RFC 8252, OAuth 2.0 for Native Apps](https://www.rfc-editor.org/rfc/rfc8252.html) (2017)

Die Anforderungen an Cookies und CSRF-Schutz in RFC 10017, Abschnitt 6.1.3, sind beim Schreiben des Kapitels im Wortlaut zu prüfen.

## Assumptions
- Der Termin dauert bis zu 60 Minuten, davon ungefähr 15 Minuten für Fragen.
- Der Export wird lokal erzeugt und gezeigt, nicht öffentlich gehostet.
- Die Live-Demo läuft lokal auf dem Vortragsrechner.
- Inhalte und Export werden vor den Demoprojekten fertig. REQ-020, der praktische Teil von REQ-019 und der Probelauf für NFR-001 lassen sich erst mit der Demo abnehmen.

## Open questions
- Keine blockierenden. Das Export-Werkzeug wird im Plan ausgewählt.

## Changelog
- v2 (2026-12-29): NFR-001 ist ein Richtwert statt einer festen Obergrenze
- v1 (2026-12-29): Erste Fassung
