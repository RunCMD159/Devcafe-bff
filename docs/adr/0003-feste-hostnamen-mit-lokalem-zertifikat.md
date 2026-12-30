# 0003: Feste Hostnamen mit lokal erzeugtem, eingeschränktem Zertifikat

- Status: proposed (vorläufig freigegeben bis zum Durchstich)
- Date: 2026-12-30
- Related: specs/002-demoprojekte/spec.md (REQ-049 bis REQ-052, NFR-012, NFR-013)

## Context
Kapitel 7 zeigt `app.example.com` und `login.example.com` per HTTPS. Teilnehmende haben nur Docker und einen Browser. Beide Namen müssen lokal auflösen und das Zertifikat muss vertraut sein, ohne den Rechner dauerhaft zu schwächen.

## Decision
We will die Hostnamen aus Kapitel 7 über Hosts-Einträge verwenden. Ein Container erzeugt je Rechner eine Zertifizierungsstelle, die per Name Constraints nur die Demo-Hostnamen bestätigen darf, und damit das Serverzertifikat. Der private Schlüssel der Zertifizierungsstelle wird danach sofort gelöscht. Beides gilt höchstens 90 Tage.

Für die weitere Umsetzung genügt vorerst ein erfolgreicher Durchstich auf dem Entwicklungsrechner (Linux). Endgültig angenommen ist die Entscheidung erst, wenn der manuelle Test mit `demo/platform-test/` auf macOS und auf Windows mit WSL2 bestanden ist.

## Options
| Option | Pros | Cons |
|---|---|---|
| **Hosts-Einträge und eigene, eingeschränkte Zertifizierungsstelle** | Genau wie im Vortrag; nur Docker nötig; Schlüssel lässt sich nicht missbrauchen | Zwei Schritte mit Administratorrechten oder Bestätigung je Rechner |
| `*.localhost` über HTTP | Kein Setup | Andere Site-Zuordnung als im Vortrag: Das `Strict`-Login-Cookie kommt nicht an; Safari ungeprüft |
| `mkcert` | Bequem, richtet auch Browser ein | Zusätzliches Werkzeug auf jedem Rechner; Schlüssel der Zertifizierungsstelle bleibt liegen und darf alle Namen bestätigen |
| Öffentliche Domain mit echtem Zertifikat | Kein eigenes Vertrauen nötig | Privater Schlüssel müsste verteilt werden; laufende Pflege und Kosten |

## Consequences
- Nach Ablauf oder Verlust wird alles neu erzeugt; ein Erneuern gibt es nicht.
- Der Rückbau entfernt Hosts-Einträge und Zertifikat und ist Teil der Anleitung.
- Solange die Hosts-Einträge bestehen, sind die echten Adressen unter diesen zwei Namen nicht erreichbar.
- Scheitert der Durchstich, ist `*.localhost` mit `SameSite=Lax` für das Login-Cookie die Rückfalloption. Dann ändern sich Spezifikation, Kapitel 7 und Vertiefung.
