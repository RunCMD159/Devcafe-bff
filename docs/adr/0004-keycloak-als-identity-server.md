# 0004: Keycloak als Identity Server der Demo

- Status: accepted
- Date: 2026-12-30
- Related: specs/002-demoprojekte/spec.md (REQ-042, REQ-050, REQ-054, NFR-009, NFR-010)

## Context
Die Demo braucht ein fertiges Produkt mit OpenID Connect, PKCE, Token-Widerruf, Logout mit Rückkehradresse und einstellbarer Laufzeit des Access Token. Es muss offline, auf ARM und mit reproduzierbarem Ausgangszustand laufen. Im früheren Projekt dauerte der Start von Keycloak in Tests 1,5 bis 4 Minuten.

## Decision
We will Keycloak mit einem vorab optimierten Image, importiertem Realm und ohne dauerhafte Datenbank verwenden. Java-Tests nutzen Keycloak nicht, sondern einen kleinen Test-Server auf Basis des JDK. Nur die End-to-End-Prüfung läuft gegen Keycloak.

## Options
| Option | Pros | Cons |
|---|---|---|
| **Keycloak** | Verbreitet, deckt alle Abläufe ab, Realm als Datei, Images für AMD64 und ARM64 | Größter Speicher- und Startzeitbedarf im System |
| Spring Authorization Server | Schlank, bekannter Stack | Eigene Anwendung statt fertigem Produkt, Login und Benutzer selbst zu bauen |
| Dex | Sehr klein | Eignung für Logout und Widerruf nicht geprüft |

## Consequences
- Startzeit und Speicher werden im Durchstich gemessen. Werden NFR-009 oder NFR-010 verfehlt, wird die Wahl neu bewertet.
- Client-Secret und Laufzeiten kommen über Platzhalter für Umgebungsvariablen in den Realm-Import.
- Jeder Neustart stellt den Ausgangszustand her.
