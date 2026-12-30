# 0002: Token-Handler-Library auf Spring Security mit eigener, schmaler Session-Ablage

- Status: accepted
- Date: 2026-12-30
- Related: specs/002-demoprojekte/spec.md (REQ-025 bis REQ-030, REQ-038 bis REQ-043, REQ-046, REQ-047)

## Context
Die Library soll Login, Token-Ablage, Refresh, Session-Cookie und Logout übernehmen, ohne OAuth oder Kryptografie selbst zu implementieren. Die Session liegt im Speicher, die Ablage muss austauschbar sein. Mehrere Anfragen einer Session können gleichzeitig eintreffen.

Am Quellcode geprüft (Spring Security 7.2.1, Spring Session 4.2.0):
- `MapSessionRepository.save` ersetzt die gespeicherte Session durch die ganze Kopie der Anfrage. Endet eine parallele Anfrage später, überschreibt sie ein erneuertes Refresh Token oder legt eine abgemeldete Session wieder an.
- PKCE ist auch für Confidential Clients voreingestellt.
- Einen Aufruf zum Widerrufen von Tokens gibt es nicht.

## Decision
We will das OAuth-Protokoll vollständig Spring Security überlassen und nur dessen Erweiterungspunkte für die Ablage implementieren. Dahinter steht eine eigene Schnittstelle mit wenigen, atomaren Operationen: anlegen, lesen, ändern, löschen. Ändern gelingt nur, solange die Session existiert. Die `HttpSession` wird nicht verwendet.

## Options
| Option | Pros | Cons |
|---|---|---|
| **Eigene, schmale Ablage** | Refresh und Logout sind atomar; weniger Abhängigkeiten; für Lernende gut lesbar | Session-ID, Cookie und Ablaufzeiten sind eigener Sicherheitscode und brauchen gründliche Tests |
| Spring Session | Verbreitet, fertige Ablagen für Redis und JDBC | Ablage im Speicher hat die beschriebenen Wettläufe; Umgehung wäre ebenfalls eigener Code |
| `HttpSession` des Servers | Kein zusätzlicher Code | Cookie-Trennung zwischen Login und Session, absolutes Limit und austauschbare Ablage passen schlecht dazu |

## Consequences
- Eigener Sicherheitscode beschränkt sich auf Session-ID (`SecureRandom`, 256 Bit), Cookie, Ablaufzeiten, CSRF-Header und Widerruf.
- Ein Adapter für Redis oder Spring Session ist möglich, gehört aber zur Folgespezifikation.
- Die Sperre je Session gilt nur innerhalb einer Instanz. Das steht bei den bekannten Grenzen (NFR-020).
