# Plan: DevCafe-Präsentation zu Token Handler und Backend for Frontend

- Status: approved
- Spec: ./spec.md (version 2)

## Approach
Die Präsentation besteht aus kurzen Markdown-Kapiteln unter `docs/praesentation/`. Die Übersichtsseite enthält die geordnete Kapitelliste; aus ihr entstehen Navigation und PDF-Reihenfolge, damit es nur eine Quelle dafür gibt. Diagramme stehen als Mermaid-Blöcke direkt im Text und bleiben dadurch auch auf einer Git-Plattform lesbar.

Ein kleines Node-Skript erzeugt daraus statisches HTML und ein PDF ([ADR 0001](../../docs/adr/0001-praesentation-mit-eigenem-schlanken-export.md)). Zuerst entsteht ein Durchstich mit einem Kapitel und einem Diagramm bis zum fertigen PDF. Er prüft das größte technische Risiko, bevor alle Inhalte geschrieben werden.

## Architecture
```mermaid
flowchart LR
  accTitle: Ablauf des Präsentations-Exports
  accDescr: Markdown-Kapitel werden geprüft, in HTML umgewandelt und als Browser-Seiten sowie als PDF ausgegeben.
  MD["Markdown-Kapitel"] --> P["Prüfen: Reihenfolge, interne Links"]
  P -->|Fehler| X["Abbruch mit Datei und Ursache"]
  P --> H["HTML erzeugen (marked)"]
  H --> D["Diagramme als SVG (mermaid in Chromium, ohne Netzwerk)"]
  D -->|Fehler| X
  D --> W["HTML-Seiten"]
  D --> F["PDF (Chromium)"]
```

- **Ausgabe:** HTML-Seiten mit eingebettetem SVG, einer lokalen CSS-Datei und ohne JavaScript. Eine Content Security Policy sperrt externe Ressourcen.
- **Ausgabeordner:** `dist/praesentation/`, wird nicht versioniert. Er wird erst ersetzt, wenn der Export vollständig gelungen ist.
- **PDF:** alle Kapitel in einem Dokument mit verlinktem Inhaltsverzeichnis, A4.

## Kapitel und Zeitbudget
| Kapitel | Inhalt | REQ | Minuten |
|---|---|---|---|
| Übersicht | Problem, Token Handler, BFF, Nutzen | REQ-001, REQ-007 | 5 |
| 1 Sicherheitsmechanismen | Vergleich, veraltete Verfahren, Token-Diebstahl | REQ-003, REQ-004, REQ-013 | 7 |
| 2 Token Handler | Aufgaben, Browser-Sicht, ELI5 | REQ-005, REQ-013 | 5 |
| 3 Backend for Frontend | Aufgaben, Abgrenzung, ELI5 | REQ-006, REQ-007, REQ-013 | 5 |
| 4 Entscheidungshilfe | Entscheidungsbaum, Vor- und Nachteile | REQ-008, REQ-009 | 5 |
| 5 Absicherungen | Checkliste, verbleibendes Risiko, Supply Chain und Tests | REQ-010, REQ-011, REQ-015 | 5 |
| 6 Mobile Apps | Einordnung, Best Practices | REQ-014 | 3 |
| 7 Live-Demo | Ablauf und Ersatz | REQ-019, REQ-020 | 10 |
| **Summe** | | NFR-001 | **45** |
| Vertiefung Abläufe | Login, API-Aufruf, Refresh, Logout, Codebeispiele | REQ-012, REQ-016 | – |
| Glossar und Quellen | Begriffe, Quellen mit Prüfdatum | REQ-017, REQ-018 | – |

Die Minuten sind ungefähre Richtwerte. Passen Vortrag und Fragen im Probelauf nicht in 60 Minuten, werden zuerst Teile aus Kapitel 1 und 4 in Vertiefungen verschoben.

## Affected files and modules
| Path | Change | REQ |
|---|---|---|
| `docs/praesentation/README.md` | Übersichtsseite und geordnete Kapitelliste | REQ-001, REQ-007 |
| `docs/praesentation/vortragspfad.md` | Reihenfolge, Minuten, Links | REQ-002, NFR-001 |
| `docs/praesentation/01-sicherheitsmechanismen.md` | Kapitel 1 | REQ-003, REQ-004, REQ-013 |
| `docs/praesentation/02-token-handler.md` | Kapitel 2 | REQ-005, REQ-013 |
| `docs/praesentation/03-backend-for-frontend.md` | Kapitel 3 | REQ-006, REQ-007, REQ-011, REQ-013 |
| `docs/praesentation/04-entscheidungshilfe.md` | Kapitel 4 | REQ-008, REQ-009, REQ-011 |
| `docs/praesentation/05-absicherungen.md` | Kapitel 5 | REQ-010, REQ-011, REQ-015 |
| `docs/praesentation/06-mobile-apps.md` | Kapitel 6 | REQ-014 |
| `docs/praesentation/07-live-demo.md` | Schritte; Bilder folgen mit der Demo | REQ-019, REQ-020 |
| `docs/praesentation/vertiefung-ablaeufe.md` | Vier Ablaufdiagramme, kommentierte Beispiele | REQ-012, REQ-016 |
| `docs/praesentation/glossar.md` | Fachbegriffe | NFR-006 |
| `docs/praesentation/quellen.md` | Titel, Link, Status, Prüfdatum | REQ-017, REQ-018, NFR-007 |
| `docs/praesentation/bilder/` | Demo-Screenshots, sobald die Demo existiert | REQ-020, NFR-004 |
| `tools/praesentation/export.mjs` | Ablauf des Exports | REQ-021, REQ-022, REQ-023, REQ-024 |
| `tools/praesentation/style.css` | Bildschirm- und Drucklayout | REQ-022, NFR-005 |
| `tools/praesentation/export.test.mjs` | Tests des Exports | REQ-021 bis REQ-024, NFR-003, NFR-005 |
| `tools/praesentation/inhalt.test.mjs` | Prüfbare Inhaltsregeln | REQ-002, REQ-004, REQ-013, REQ-015, REQ-018, NFR-001, NFR-007 |
| `tools/praesentation/package.json`, `pnpm-lock.yaml`, `pnpm-workspace.yaml`, `.npmrc` | Fixierte Abhängigkeiten und Schutzregeln | NFR-002 |
| `.gitignore` | `node_modules/`, `dist/` | NFR-002 |
| `specs/001-bff-praesentation/abnahme.md` | Checkliste für manuelle Prüfungen | alle manuell geprüften REQ |

## Contracts
Keine APIs oder Schemas. Zwei interne Vereinbarungen:
- Die Kapitelliste der Übersichtsseite bestimmt Navigation und PDF-Reihenfolge. Fehlt dort eine vorhandene Kapiteldatei, bricht der Export ab.
- `07-live-demo.md` ist die Vorgabe für die spätere Spezifikation der Demoprojekte.

## Decisions
| # | Decision | Alternatives | ADR |
|---|---|---|---|
| 1 | Eigenes Exportskript | VitePress, Pandoc mit Mermaid-CLI | [0001](../../docs/adr/0001-praesentation-mit-eigenem-schlanken-export.md) |
| 2 | Tests mit dem in Node enthaltenen Test-Runner | Vitest | – |
| 3 | Mermaid 12.4.1 statt der zwei Wochen alten Hauptversion 13.0.0 | Mermaid 13 | – |
| 4 | Export gekapselt in `tools/praesentation/` | Paketdateien im Projektstamm; würden sich mit den Demoprojekten mischen | – |

### Neue Abhängigkeiten
Am 2026-12-29 in der npm-Registry geprüft: Alle Versionen sind mindestens 7 Tage alt, haben Provenance und keine Installationsskripte.

| Paket | Version | Zweck | Direkte Abhängigkeiten | Lizenz |
|---|---|---|---|---|
| `marked` | 18.4.2 | Markdown zu HTML | 0 | MIT |
| `mermaid` | 12.4.1 | Diagramme | 22 | MIT |
| `playwright-core` | 1.66.1 | Steuert Chromium für SVG, PDF und Tests | 0 | Apache-2.0 |
| `axe-core` (nur Tests) | 4.14.1 | Prüfung der Barrierefreiheit | 0 | MPL-2.0 |

Zusätzlich werden das zu `playwright-core` passende Chromium und Gitleaks als Container-Image mit fixiertem Digest geladen.

## Threat model (lightweight)
| Asset | Threat (STRIDE) | Mitigation | REQ/NFR |
|---|---|---|---|
| Rechner beim Export | Manipuliertes Paket (Tampering, Elevation of privilege) | Exakte Versionen, Lockfile, 7 Tage Wartezeit, gesperrte Installationsskripte, `trustPolicy: no-downgrade` | NFR-002 |
| Rechner beim Export | Schadcode in Mermaid (Information disclosure) | Rendern in der Chromium-Sandbox, Netzwerk gesperrt, `securityLevel: strict` | NFR-002 |
| Exportierte Seiten | Nachgeladene fremde Inhalte (Tampering, Information disclosure) | Kein JavaScript, Content Security Policy, Test auf 0 externe Anfragen | NFR-003 |
| Screenshots und Beispiele | Echte Tokens oder Hostnamen sichtbar (Information disclosure) | Erfundene Daten, Secret-Scan, Sichtprüfung | NFR-004 |
| Fachliche Aussagen | Falsche Sicherheitsempfehlung | Primärquelle je Aussage, Review im Wortlaut | REQ-017 |

## Test strategy
| Level | What | Tool | REQ |
|---|---|---|---|
| Unit | Kapitelreihenfolge, Linkprüfung samt Sprungmarken, Fehlermeldungen | Node-Test-Runner | REQ-024 |
| Unit | Minutenangaben vorhanden, veraltete Verfahren markiert, ELI5-Länge, höchstens 150 Wörter, Entwürfe gekennzeichnet | Node-Test-Runner | REQ-002, REQ-004, REQ-013, REQ-015, REQ-018, NFR-001 |
| Integration | Export kleiner Testquellen; defektes Diagramm und defekter Link brechen ab | Node-Test-Runner, Chromium | REQ-021 bis REQ-024 |
| E2E | Alle Seiten erreichbar, Diagramme sichtbar, 0 externe Anfragen, axe ohne Verstöße, nichts abgeschnitten | Chromium, axe-core | REQ-021, REQ-022, NFR-003, NFR-005 |
| Scan | Abhängigkeiten und Geheimnisse | `pnpm audit`, Gitleaks | NFR-002, NFR-004 |
| Vor dem Vortrag | Quellen höchstens 30 Tage alt; eigener Befehl, damit normale Tests nicht mit der Zeit fehlschlagen | Node-Test-Runner | NFR-007 |
| Manuell | Verständlichkeit, fachliche Richtigkeit, Kapitelinhalte, Sprache, Tastaturbedienung und Zoom | `abnahme.md` | REQ-001, REQ-003, REQ-005 bis REQ-012, REQ-014, REQ-016, REQ-017, NFR-005, NFR-006 |
| Manuell, erst mit Demo | Demo-Schritte, Ersatz ohne Netzwerk, Probelauf | `abnahme.md` | REQ-019, REQ-020, NFR-001, NFR-004 |

Tests entstehen vor dem jeweiligen Code. Negativfälle nutzen eigene kleine Testquellen, nicht die echten Kapitel.

## Rollout and rollback
1. Durchstich: ein Kapitel mit Diagramm als HTML und PDF.
2. Export vollständig mit Fehlerfällen und Tests.
3. Übersicht und Kapitel 1–6, Vertiefung, Glossar, Quellen.
4. Demo-Ablauf als Vorgabe; danach Abnahme aller Inhalte ohne Demo.
5. Nach den Demoprojekten: Screenshots, Probelauf, Endabnahme.

Es wird nichts veröffentlicht. Rückgängig machen heißt, den betreffenden Commit zurückzunehmen; die Markdown-Kapitel bleiben auch ohne Export nutzbar.

Das Git-Repository ist seit 2026-12-29 lokal angelegt, ein Remote gibt es noch nicht.

## Risks
| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Diagramme sind im PDF unlesbar oder abgeschnitten | Mittel | Hoch | Durchstich zuerst; große Abläufe in kleinere Diagramme teilen |
| Vortrag und Fragen passen nicht in 60 Minuten | Mittel | Mittel | Probelauf; Teile aus Kapitel 1 und 4 in Vertiefungen verschieben |
| Sicherheitsaussagen sind ungenau | Mittel | Hoch | RFC 10017, Abschnitt 6.1.3, vor Kapitel 5 im Wortlaut lesen; fachliches Review |
| Chromium-Download wird nicht ausreichend auf Integrität geprüft | Offen | Mittel | Im Durchstich klären; bei Bedarf eigene Prüfsumme festhalten |
| Mermaid erhält eine Schwachstelle | Mittel | Niedrig | Läuft nur beim Export und ohne Netzwerk; bewusst aktualisieren |

## Out of scope / follow-ups
- Suche, Syntaxhervorhebung und öffentliches Hosting
- CI-Pipeline: erst sinnvoll, wenn ein Remote-Repository feststeht
- Eigene Idee und Spezifikation für die Demoprojekte, ausgehend von `07-live-demo.md`
