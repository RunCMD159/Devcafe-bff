# Idea: Demoprojekte zu Token Handler und Backend for Frontend

- Status: approved
- Owner: fschmuck
- Date: 2026-12-30
- Grundlage: [Live-Demo, Kapitel 7](../../docs/praesentation/07-live-demo.md), [docs/vision.md](../../docs/vision.md), [Idee der Präsentation](../001-bff-praesentation/idea.md)

## Problem
Die Präsentation erklärt Token Handler und BFF, kann ihre Kernaussage aber noch nicht zeigen: JavaScript im Browser kann die Tokens nicht lesen, Schadcode aber weiterhin Anfragen über das BFF senden. Der Vortrag findet erst statt, wenn die Live-Demo läuft.

- **Vortragende** brauchen eine Demo, die in etwa 10 Minuten verlässlich durchläuft, auch ohne Netzwerk.
- **Teilnehmende** wollen das Gezeigte später auf dem eigenen Rechner nachvollziehen.
- **Teams mit Spring Boot** sollen den Token Handler später in eigenen Projekten nutzen können, statt ihn jeweils neu zu bauen.

**Annahme:** Der Bedarf der Teams ist nicht belegt. Konkrete Projekte sind noch nicht benannt.

## Goal and success signal
**Ziel:** Die sieben Schritte aus Kapitel 7 laufen lokal genau so ab, wie sie dort beschrieben sind.

**Signal (Vorschlag):** Eine Person, die nicht mitentwickelt hat, startet die Demo auf ihrem Rechner nur mit der Anleitung und erhält bei allen sieben Schritten das erwartete Ergebnis.

## Rahmen
- **Vorgabe:** Aktionen, Endpunkte, Statuscodes und Voraussetzungen stehen in Kapitel 7 und in der [Vertiefung](../../docs/praesentation/vertiefung-ablaeufe.md). Weicht die Demo ab, werden beide angepasst.
- **Stack aus der Vision:** Java-Library, Spring mit Spring Cloud Gateway MVC, Angular, leichtgewichtiger Identity Server im Container
- **Plattformen:** macOS (auch ARM) und Windows mit WSL2 für Teilnehmende, Linux für die Entwicklung
- **Voraussetzung für Teilnehmende:** nur Docker und ein Browser
- **Netzwerk:** nur für das einmalige Laden und Bauen, danach läuft alles offline
- **Session:** serverseitig, im Speicher des BFF
- **Pflicht laut Idee der Präsentation:** Sicherheit, Schutz vor Supply-Chain-Angriffen und Tests
- **Neustart:** Früherer Code dient nicht als Grundlage.
- **Daten:** nur erfundene Benutzer und Bestellungen
- **Termin:** keiner festgelegt

## Umfang
| Teil | Aufgabe in der Demo | Priorität |
|---|---|---|
| Token-Handler-Library, Version 0.x | Login, Token-Ablage, Refresh, Session-Cookie, Logout; für Spring Boot mit Servlet-Stack | Pflicht |
| BFF | Nutzt die Library, prüft den CSRF-Header und leitet nur an erlaubte Ziele weiter | Pflicht |
| Bestell-API | Liefert erfundene Bestellungen nur mit gültigem Access Token | Pflicht |
| Angular-Client | Anmelden, Bestellungen laden, Abmelden; speichert nichts im Browser | Pflicht |
| Identity Server | Fertiges Produkt mit vorbereiteten Benutzern und kurzer Laufzeit des Access Tokens | Pflicht |
| Start und Anleitung | Ein Weg für alle Plattformen, inklusive Hostnamen und HTTPS | Pflicht |
| Gegenbeispiel | Browser-Client mit lesbarem Token zum Ausprobieren; als unsicher markiert, standardmäßig aus, nicht im Vortragspfad | Optional |

## Non-goals
- Stabile API, Veröffentlichung und dauerhafte Pflege der Library: eigene Spezifikation nach dem Vortrag
- Unterstützung für WebFlux oder Quarkus
- Clientseitige Sessions, Redis und mehrere BFF-Instanzen
- Back-Channel Logout
- Produktiver Betrieb der Demo, Cloud-Deployment
- Native Mobile App
- Eigene Implementierung von OAuth, OpenID Connect oder Kryptografie
- Screenshots und Probelauf: bleiben in T-017 der Präsentation

## Options considered
| Option | Sketch | Pros | Cons | Effort (S/M/L) |
|---|---|---|---|---|
| A: BFF ohne Library | Der Token Handler ist ein Paket im BFF und nutzt Bordmittel von Spring Security | Am wenigsten Code, schnellster Weg zum Vortrag | Weicht von der Vision ab; der Token Handler ist nicht als eigener Baustein sichtbar; für andere Projekte nur kopierbar | M |
| **B: Schlanke Library auf Spring Security** | Eigenes Modul, das Spring Security konfiguriert und nur das Fehlende ergänzt; das BFF ist der erste Nutzer | Zeigt die Trennung aus Kapitel 3 im Code; geprüfte Basis für OAuth; spätere Nutzung bleibt möglich | Mehr Aufwand für Schnitt und Tests; gebunden an Spring | M–L |
| C: Library mit frameworkfreiem Kern | Eigener OAuth-Ablauf mit Adaptern je Framework | Auch für Quarkus nutzbar | Viel eigener Sicherheitscode, größtes Fehlerrisiko, für die Zielprojekte nicht nötig | L |
| D: Fertiges Produkt | Vorhandener Auth-Proxy vor der API, nur konfiguriert | Kaum eigener Code | Innenleben nicht zeigbar; Abläufe aus Kapitel 7 vermutlich nicht genau abbildbar | S–M |
| Nichts tun | Vortrag nur mit Diagrammen | Kein Aufwand | Widerspricht dem Beschluss, erst mit Demo vorzutragen; die Kernaussage bleibt Behauptung | – |

**Chosen:** B, weil Library und BFF dieselbe Grenze haben wie Token Handler und BFF im Vortrag und kein eigener OAuth-Code entsteht. Die Library bleibt vor dem Vortrag bei 0.x.

**Reihenfolge innerhalb von B:**
1. Durchstich: Start auf allen Plattformen, Login und ein API-Aufruf
2. Alle sieben Schritte mit automatischen Tests
3. Gegenbeispiel, falls noch Zeit ist

Zeigt der Durchstich, dass die Library kaum mehr als Konfiguration enthält, ist A die Rückfalloption.

## Risks and unknowns
| Risk / unknown | Impact | How to resolve (spike, question, assumption) |
|---|---|---|
| **Riskanteste Annahme:** Teilnehmende können Hostnamen und ein vertrautes HTTPS-Zertifikat nur mit Docker und einer Anleitung einrichten | Die Demo läuft nur auf dem Vortragsrechner | Durchstich zuerst auf je einem Rechner mit macOS und mit Windows und WSL2; Container können Hosts-Datei und Zertifikatsspeicher des Rechners nicht ohne Weiteres ändern |
| `*.localhost` spart dieses Setup, passt aber nicht zu Kapitel 7 (siehe unten) | Andere Cookie-Einstellungen als im Vortrag erklärt | Im Durchstich mit den festen Hostnamen vergleichen, dann in der Spezifikation entscheiden |
| Ein lokal vertrautes Zertifikat wird falsch eingerichtet, etwa mit einem im Repository geteilten privaten Schlüssel | Angriffsfläche auf den Rechnern der Teilnehmenden | Schlüssel nur je Rechner erzeugen, nie einchecken, Entfernen dokumentieren |
| Die Library wird zu früh produktiv eingesetzt | Sicherheitslücken in fremden Projekten | Als 0.x kennzeichnen, nicht veröffentlichen, Grenzen im README nennen |
| Kein Team braucht die Library | Aufwand für die spätere Reife ist umsonst | Vor der Folgespezifikation mindestens ein konkretes Projekt benennen |
| Session im Speicher genügt echten Projekten nicht | Späterer Umbau der Library | Ablage austauschbar halten, aber nur eine Variante umsetzen |
| Standardverhalten von Spring Security weicht von Kapitel 7 ab, etwa bei der Prüfreihenfolge 401, 403, 404 | Demo und Vortrag widersprechen sich | Statuscodes und Reihenfolge als Tests aus Kapitel 7 ableiten |
| Der Identity Server startet langsam; im früheren Projekt dauerte Keycloak in Tests 1,5 bis 4 Minuten | Lange Testläufe, Wartezeit vor der Demo | Startzeit im Durchstich messen, Produkt erst danach im Plan festlegen |
| Das Gegenbeispiel wird als Vorlage kopiert | Unsichere Anwendungen | Deutlich kennzeichnen, getrennt ablegen, standardmäßig nicht starten |
| Abhängigkeiten aus Maven, npm und Container-Images | Supply-Chain-Angriff auf Rechner der Teilnehmenden | Versionen und Image-Digests fixieren, Scans als Pflichtprüfung |

### Befund: `*.localhost`
Test am 2026-12-30 mit Chromium 161 (Headless): Der Browser löst `app.localhost` ohne Hosts-Eintrag auf und nimmt dort auch über HTTP ein `Secure`-Cookie an. Chromium behandelt `app.localhost` und `login.localhost` aber als verschiedene Sites. Das Login-Cookie mit `SameSite=Strict` kam beim Callback nicht an. Es bräuchte `Lax`, wie die Vertiefung für diesen Fall beschreibt. Andere Browser sind nicht getestet.

## Open questions
Keine blockiert die Spezifikation.
- Welches Projekt würde die Library als Erstes nutzen? Nötig vor der Folgespezifikation.
- Wer testet den Durchstich auf macOS und auf Windows mit WSL2?
- Unter welcher Lizenz und über welches Repository erhalten Teilnehmende den Code? Ein Remote gibt es noch nicht.
