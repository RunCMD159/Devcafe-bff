# Idea: DevCafe-Präsentation zu Token Handler und Backend for Frontend

- Status: approved
- Owner: fschmuck
- Date: 2026-12-29
- Grundlage: [docs/vision.md](../../docs/vision.md)

## Problem
Webanwendungen lassen sich auf mehrere Arten absichern, etwa mit Tokens im Browser, serverseitigen Sessions oder einem BFF. Den Teilnehmenden des DevCafe fehlt ein gemeinsames Verständnis dieser Möglichkeiten, ihrer Risiken und der Begriffe „Token Handler“ und „Backend for Frontend“.

**Annahme:** Diese Wissenslücke besteht im Publikum. Belege wie Rückfragen, Tickets oder Vorfälle liegen noch nicht vor.

Das Publikum ist überwiegend technisch. Der Einstieg muss aber auch für Management verständlich sein.

## Goal and success signal
**Ziel:** gemeinsames Grundwissen. Alle verstehen die Begriffe und Risiken; eine konkrete Folgeentscheidung ist nicht nötig.

**Signal (Vorschlag):** Am Ende des Vortrags können Freiwillige aus Technik und Management in eigenen Worten erklären, was ein Token Handler ist, was ein BFF ist und welches Risiko beide verringern.

## Rahmen
- Vortrag von ca. 45–60 Minuten, kein fester Termin
- Markdown als einzige Quelle, vorerst kein PowerPoint
- Gezeigt wird ein Export als PDF oder im Browser, inklusive dargestellter Diagramme
- Grobe Erklärung zuerst, technische Tiefe auf späteren Seiten
- Ablaufgrafiken, ELI5-Erklärungen und Vergleiche
- Reihenfolge: zuerst die Präsentation erstellen, danach die Demoprojekte umsetzen
- Der Vortrag findet erst statt, wenn die Live-Demo läuft

## Arbeitsdefinition
- **Token Handler:** Baustein, der Login, Token-Ablage, Refresh und Session-Cookies übernimmt.
- **Backend for Frontend (BFF):** Backend für genau ein Frontend. Es nutzt den Token Handler und ergänzt Routing und frontendspezifische APIs.

Andere Quellen verwenden die Begriffe abweichend. Curity bezeichnet mit „Token Handler“ zum Beispiel ein eigenes Architekturmuster. Die Präsentation weist kurz darauf hin.

## Inhalt
Aus der Vision:
1. Aktuelle Sicherheitsmechanismen für Webanwendungen mit Vor- und Nachteilen
2. Was ist ein Token Handler?
3. Was ist ein Backend for Frontend?
4. Wann sollte was eingesetzt werden?
5. Vor- und Nachteile
6. Notwendige zusätzliche Absicherungen

Ergänzt:

7. Native Mobile Apps: kurze Einordnung und aktuelle Best Practices

Sicherheit ist das durchgehende Thema. Auf Supply-Chain-Schutz und Tests verweist die Präsentation nur kurz.

## Non-goals
- OAuth-/OIDC-Grundkurs: nur so viel, wie zum Verständnis nötig ist
- Vergleich von Identity-Providern oder kommerziellen Gateways
- Ausführliche Behandlung von Supply-Chain-Schutz und Tests
- Demo einer nativen Mobile App
- Umsetzung der Demoprojekte (Library, BFF, Angular-Client, Identity Server)

## Vorgabe für die späteren Demoprojekte
Sicherheit, Schutz vor Supply-Chain-Angriffen und Tests sind dort Pflichtanforderungen. Die Demoprojekte bekommen eine eigene Idee und Spezifikation. Sie sind ein bewusster Neustart, früherer Code dient nicht als Grundlage.

## Options considered
| Option | Sketch | Pros | Cons | Effort (S/M/L) |
|---|---|---|---|---|
| A: Ein Dokument | Eine Markdown-Datei, vorne einfach, hinten technisch | Am einfachsten, kein Tooling | Lang, im Vortrag schwer zu navigieren | S |
| **B: Kapitel** | Übersichtsseite plus kurze Kapitel, Vertiefungen getrennt vom Vortragspfad | Bedient beide Zielgruppen, auch als Dokumentation nutzbar | Links und roter Faden brauchen Pflege, Export braucht ein Tool | M |
| C: Markdown-Folien | Foliensatz (z. B. Marp) plus separate Dokumentation | Wirkt am ehesten wie ein Vortrag | Doppelte Inhalte, zusätzliche Tool-Abhängigkeit | M–L |
| Nichts tun | Auf vorhandene Quellen verlinken | Kein Aufwand | Kein gemeinsamer Einstieg, für Management ungeeignet | – |

**Chosen:** B, weil es „grob zuerst, Tiefe später“ direkt abbildet und Vortrag und Dokumentation aus derselben Quelle entstehen. Für den Export ist ein Tool nötig; die Auswahl erfolgt im Plan.

## Risks and unknowns
| Risk / unknown | Impact | How to resolve (spike, question, assumption) |
|---|---|---|
| **Riskanteste Annahme:** Das Publikum kann Token Handler und BFF nach der Einführung auseinanderhalten | Das Hauptziel wird verfehlt | Übersichtsseite vorab je einer technischen und einer nicht technischen Person zeigen und den Unterschied erklären lassen |
| Zu viel Stoff für 45–60 Minuten, zusätzlich mit Live-Demo und Mobile Apps | Kernaussagen gehen unter | Vortragspfad mit Zeitbudget festlegen, Mobile Apps im Vortrag kurz halten, Probelauf messen |
| Sicherheitsaussagen sind falsch oder veraltet | Falsche Empfehlungen im Publikum | Aussagen anhand von Primärquellen prüfen (IETF, OWASP) und diese verlinken |
| BFF wird als vollständiger Schutz verstanden, etwa gegen XSS | Trügerische Sicherheit | Verbleibende Risiken wie XSS und CSRF ausdrücklich nennen |
| Diagramme gehen beim Export verloren oder sind unlesbar | Abläufe sind schwer verständlich | Früh ein Testkapitel mit Diagramm als PDF und für den Browser exportieren |
| Das Export-Tool bringt fremde Abhängigkeiten mit | Eigenes Supply-Chain-Risiko | Möglichst schlankes Tool wählen, Version fixieren |
| Der Vortrag hängt von der Demo ab | Termin verschiebt sich, oder die Demo fällt live aus | Demo eng zuschneiden, Aufzeichnung oder Screenshots als Ersatz bereithalten |

## Open questions
- Keine, die die Spezifikation blockieren.
