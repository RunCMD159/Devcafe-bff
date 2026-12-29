# 0001: Präsentation mit eigenem, schlankem Exportskript erzeugen

- Status: accepted
- Date: 2026-12-29
- Related: specs/001-bff-praesentation/spec.md (REQ-021 bis REQ-024, NFR-002, NFR-003, NFR-005)

## Context
Aus Markdown sollen offline nutzbare HTML-Seiten und ein PDF entstehen. Diagramme müssen als Grafik erscheinen, fehlerhafte Diagramme und Links den Export abbrechen. Gleichzeitig soll der Export selbst möglichst wenig Supply-Chain-Risiko einbringen, und alle Werkzeuge müssen auf exakte Versionen fixiert sein.

## Decision
We will die Präsentation mit einem kleinen eigenen Node-Skript exportieren. Es nutzt `marked` für HTML, `mermaid` für Diagramme und `playwright-core` mit dem dazu passenden Chromium für Diagramm-Rendering und PDF.

## Options
| Option | Pros | Cons |
|---|---|---|
| **Eigenes Skript** (`marked`, `mermaid`, `playwright-core`) | Drei direkte Laufzeitpakete, keine Installationsskripte, volle Kontrolle über Abbruch bei Fehlern, Ausgabe ohne JavaScript | Eigener Code muss gepflegt und getestet werden; keine Suche, kein fertiges Theme |
| VitePress plus Mermaid-Erweiterung | Fertige Navigation, Suche und Theme | 18 direkte Abhängigkeiten, Mermaid und PDF brauchen weitere Pakete, Version 2 ist noch Alpha |
| Pandoc plus Mermaid-CLI im Container | Bewährtes PDF, Host bleibt sauber | Weitere Images und Werkzeuge, Diagramme brauchen trotzdem Mermaid und einen Browser |

Das auf dem Rechner installierte Chrome wird nicht verwendet: Es aktualisiert sich selbst und verletzt damit die Versionsfixierung aus NFR-002.

## Consequences
- Der ausgelieferte Export enthält kein JavaScript und lädt nichts nach.
- `mermaid` bringt 22 direkte Abhängigkeiten mit und bleibt der größte Teil der Angriffsfläche. Es läuft nur beim Export, in einer Browserseite ohne Netzwerkzugriff.
- Chromium wird einmalig durch einen ausdrücklichen Befehl geladen, nicht durch ein Installationsskript.
- Suche und Syntaxhervorhebung gibt es vorerst nicht.
- Aktualisierungen erfolgen bewusst und erst 7 Tage nach Veröffentlichung.
