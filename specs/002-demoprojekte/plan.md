# Plan: Demoprojekte zu Token Handler und Backend for Frontend

- Status: approved
- Spec: ./spec.md (version 1)

## Approach
Library, BFF und Bestell-API entstehen als Maven-Module, der Client als Angular-Projekt. Docker Compose startet alles hinter einem gemeinsamen Eingang mit HTTPS. Das OAuth-Protokoll übernimmt Spring Security; die Library ergänzt nur Ablage, Cookies, CSRF-Header, Ablaufzeiten und Widerruf ([ADR 0002](../../docs/adr/0002-token-handler-auf-spring-security-mit-eigener-session-ablage.md)).

Zuerst entsteht ein **Durchstich**: Hostnamen, Zertifikat, Keycloak, Login und ein API-Aufruf. Er prüft die riskanteste Annahme zunächst auf dem Entwicklungsrechner, später auf macOS und Windows mit WSL2 ([ADR 0003](../../docs/adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md)) und misst Startzeit und Speicher ([ADR 0004](../../docs/adr/0004-keycloak-als-identity-server.md)). Erst danach werden Library und Client ausgebaut, das Gegenbeispiel kommt zuletzt.

## Architecture
```mermaid
flowchart LR
  accTitle: Aufbau des Demosystems
  accDescr: Der Browser erreicht über den HTTPS-Eingang den Client, das BFF und Keycloak. Das BFF enthält die Token-Handler-Library, ruft Keycloak über denselben Eingang und die Bestell-API direkt im internen Netz auf.
  B["Browser"] -->|"app.example.com"| E["Eingang (nginx)<br/>HTTPS, Client-Dateien"]
  B -->|"login.example.com"| E
  E -->|"/bff, /api"| F["BFF<br/>mit Token-Handler-Library"]
  E --> K["Keycloak"]
  F -->|"login.example.com"| E
  F -->|"Access Token"| A["Bestell-API"]
  A -->|"Schlüssel laden"| E
```

- **Eine Adresse für den Identity Server:** Browser, BFF und Bestell-API nutzen alle `https://login.example.com`. Im Compose-Netz zeigt der Name auf den Eingang. So stimmt der Aussteller im Token überall überein.
- **Erreichbarkeit:** Nur der Eingang veröffentlicht einen Port, und zwar auf `127.0.0.1:443`. Die Bestell-API ist nur im internen Netz erreichbar.
- **Vertrauen:** Die Java-Dienste erhalten einen Truststore mit dem lokalen Zertifikat. Die Zertifikatsprüfung wird nirgends abgeschaltet.

### Grenze zwischen Library und BFF
| Library | BFF |
|---|---|
| `/bff/login`, `/bff/callback`, `/bff/user`, `/bff/logout` | Erlaubte Kombinationen aus Methode, Pfad und Ziel |
| Session-Ablage, Cookies, Ablaufzeiten | Routing mit Spring Cloud Gateway MVC |
| Prüfung von Session (401) und Header (403) für konfigurierte Pfade | 404 für alles Übrige |
| Gültiges Access Token zur aktuellen Session liefern, inklusive Refresh | Token setzen, Cookies entfernen, Fehler der API in 502 übersetzen |

Die Library kennt das Gateway nicht. Ein Architekturtest sichert das ab.

### Verhalten, das der Standard nicht liefert
Am Quellcode von Spring Security 7.2.1 und Spring Session 4.2.0 geprüft, sofern nicht als offen markiert:

| Thema | Befund | Umsetzung |
|---|---|---|
| Zeitpunkt des Refresh | Standard: 60 Sekunden vor Ablauf, also bei jedem Aufruf unserer 60-Sekunden-Tokens | Toleranz auf 10 Sekunden setzen (REQ-038, REQ-054) |
| Gleichzeitiger Refresh | Keine Sperre je Session in der Ablage | Sperre je Session; nach dem Warten Tokens neu lesen, nur bei vorhandener Session speichern (REQ-039) |
| Logout während eines Refresh | Gleichzeitiges Speichern könnte die Session wiederbeleben | Löschen gewinnt immer; ein danach erhaltenes Refresh Token wird widerrufen (REQ-042) |
| Widerruf | Nicht vorhanden | Kleiner Aufruf nach RFC 7009 mit Client-Nachweis und Zeitlimit (REQ-042, REQ-043) |
| Kodierte Pfade | Die Firewall lehnt sie vor allen anderen Prüfungen ab | Antwort auf 404 einstellen; manche Pfade weist schon der Server selbst mit 400 ab, das ist offen (REQ-035) |
| Schutz vor CSRF | Standard nutzt Tokens statt eines festen Headers | Durch die Header-Prüfung ersetzen, nie nur abschalten; die Tests zu REQ-034 entstehen zuerst |
| Offene Logins | Jeder Aufruf von `/bff/login` belegt Speicher | 10 Minuten gültig, Gesamtzahl begrenzt, abgelaufene Einträge regelmäßig entfernen |

## Affected files and modules
| Path | Change | REQ |
|---|---|---|
| `pom.xml`, `mvnw`, `.mvn/` | Übergeordnetes Projekt, fixierte Versionen, Enforcer, SBOM | NFR-017 |
| `token-handler/` | Library mit Auto-Konfiguration, README und Tests | REQ-025 bis REQ-031, REQ-033, REQ-034, REQ-038 bis REQ-043, REQ-046 bis REQ-048, REQ-053, NFR-016, NFR-020 |
| `token-handler-beispiel/` | Minimale fremde Anwendung nur mit der Library; führt die gemeinsamen Prüfungen aus | REQ-046, REQ-047 |
| `bff/` | Routing, erlaubte Ziele, Fehlerübersetzung | REQ-029, REQ-032, REQ-033, REQ-035, REQ-036, NFR-015, NFR-016 |
| `bestell-api/` | Resource Server mit festen Bestellungen, prüft Aussteller, Ablauf und Empfänger | REQ-032, REQ-037 |
| `client/` | Angular-Client; `projects/gegenbeispiel/` für den unsicheren Client | REQ-044, REQ-045, REQ-055, NFR-018 |
| `demo/compose.yaml`, `demo/images/` | Dienste, Speichergrenzen, Images mit Digest | REQ-050, NFR-009, NFR-010, NFR-014, NFR-017 |
| `demo/eingang/` | nginx: HTTPS, Client-Dateien, Sicherheits-Header | NFR-014, NFR-015 |
| `demo/keycloak/` | Realm mit Clients, Benutzern und Laufzeiten | REQ-042, REQ-054, REQ-056 |
| `demo/demo.sh` | Befehle `setup`, `start`, `stop`, `remove`; Schalter für das Gegenbeispiel | REQ-050 bis REQ-052, REQ-056, NFR-012, NFR-013 |
| `demo/README.md` | Einrichtung, Start und Rückbau je Plattform, Messwerte | REQ-049, REQ-052, NFR-011, NFR-019 |
| `demo/plattformtest/` | Eigenständiger Test von Hostnamen, Zertifikat und Cookies auf macOS und Windows, mit Protokoll | REQ-049, NFR-011, NFR-013 |
| `demo/e2e/` | Playwright-Prüfung der sieben Schritte und des Gegenbeispiels | REQ-025, REQ-029, REQ-042, REQ-044, REQ-055, REQ-056, NFR-008, NFR-011, NFR-016, NFR-018 |
| `.gitignore` | `target/`, Angular-Ausgaben, `demo/.lokal/` für erzeugte Geheimnisse | NFR-012 |
| `specs/002-demoprojekte/abnahme.md` | Manuelle Prüfungen je Plattform | REQ-049, REQ-052, NFR-011, NFR-019 |
| `docs/praesentation/07-live-demo.md`, `vertiefung-ablaeufe.md` | Nur falls der Durchstich Abweichungen erzwingt | NFR-008 |

`demo.sh` läuft unter macOS, Linux und in WSL2 und braucht außer Docker nur Standardbefehle der Shell. Hosts-Datei und Zertifikatsspeicher ändert es nicht selbst: Es zeigt die nötigen Befehle an und prüft das Ergebnis.

## Contracts
Alle Schnittstellen sind neu, es gibt keine Brüche. Endpunkte und Statuscodes stehen in der [Spezifikation](./spec.md#interfaces-and-contracts), Fehler folgen RFC 9457 (Problem Details).

- **Konfiguration der Library:** Präfix `token-handler`, typisiert und beim Start geprüft. Bei 0.x noch kein stabiler Vertrag.
- **Java-Schnittstellen der Library:** Session-Ablage und „gültiges Access Token zur aktuellen Session“. Alles andere ist nicht öffentlich.

## Decisions
| # | Decision | Alternatives | ADR |
|---|---|---|---|
| 1 | Library auf Spring Security mit eigener Session-Ablage | Spring Session, `HttpSession` | [0002](../../docs/adr/0002-token-handler-auf-spring-security-mit-eigener-session-ablage.md) |
| 2 | Feste Hostnamen mit lokalem, eingeschränktem Zertifikat | `*.localhost`, `mkcert`, öffentliche Domain | [0003](../../docs/adr/0003-feste-hostnamen-mit-lokalem-zertifikat.md) |
| 3 | Keycloak, aber nicht in Java-Tests | Spring Authorization Server, Dex | [0004](../../docs/adr/0004-keycloak-als-identity-server.md) |
| 4 | Java 21 als Ziel der Library, Laufzeit in Containern Java 25 | Nur Java 25; schließt Projekte auf 21 aus | – |
| 5 | Client-Dateien liefert der Eingang, nicht das BFF | Auslieferung durch das BFF; vermischt Aufgaben | – |
| 6 | osv-scanner für SBOMs und Images | Dependency-Check (braucht NVD-Schlüssel, nur Java), Trivy | – |
| 7 | Test-Identity-Server mit Bordmitteln des JDK und der bereits enthaltenen JOSE-Bibliothek | WireMock, Testcontainers; je eine weitere Abhängigkeit | – |

### Neue Abhängigkeiten
Am 2026-12-30 in Maven Central, npm und den Container-Registries geprüft. Alle Versionen sind mindestens 7 Tage alt. Die Freigabe dieses Plans gilt auch für diese Liste.

| Abhängigkeit | Version | Zweck |
|---|---|---|
| Spring Boot | 4.2.1 | Basis der Java-Dienste; bringt Spring Security 7.2.1 mit |
| Spring Cloud | 2026.0.1 | Spring Cloud Gateway MVC 5.1.1; nennt selbst Spring Boot 4.2.1 |
| ArchUnit (Tests) | 1.5.1 | Grenze zwischen Library und BFF |
| Maven | 3.10.3 | Über den Wrapper mit Prüfsumme |
| Maven Enforcer | 3.8.0 | Regeln für Abhängigkeiten |
| CycloneDX für Maven | 2.9.3 | SBOM der Java-Module |
| Angular `core` / `build`, `cli` | 22.3.4 / 22.3.2 | Client |
| TypeScript | 6.0.3 | Angular verlangt eine Version unter 6.1, daher nicht 7.x |
| RxJS | 7.8.2 | Von Angular benötigt |
| Vitest, jsdom (Tests) | 5.1.2, 31.3.0 | Unit-Tests des Clients |
| `@playwright/test`, `@axe-core/playwright` (Tests) | 1.66.1, 4.14.1 | End-to-End und Barrierefreiheit |
| `oidc-client-ts` | 3.5.0 | Nur Gegenbeispiel, damit dort kein eigener OAuth-Code entsteht |

| Container-Image | Version | Zweck |
|---|---|---|
| `quay.io/keycloak/keycloak` | 26.8.4-2 | Identity Server; ersetzt 26.8.3 und 26.8.4-1 wegen Schwachstellen in glibc, sqlite und nss/nspr |
| `nginx` | 1.30.9-alpine | Eingang |
| `eclipse-temurin` | 25, Alpine | Bauen und Laufzeit der Java-Dienste |
| `node` | 24.24.0-alpine | Bauen des Clients |
| `ghcr.io/google/osv-scanner` | v2.8.0 | Schwachstellen-Scan |

Images werden beim Anlegen auf ihren Digest fixiert. Der Schwachstellen-Scan bewertet die fertigen Images, also das, was läuft. Funde, die nur im Basis-Image oder in einer Bau-Stufe stecken, zeigt er an, ohne abzubrechen. Korrigierte Alpine-Pakete spielen die eigenen Dockerfiles mit fester Version ein. Bei Red Hat zählen nur Korrekturen für die Hauptversion des Images; Meldungen zu anderen Versionen listet der Scan getrennt auf. Für AMD64 und ARM64 bestätigt sind Keycloak und Temurin; nginx und Node sind es für ihre allgemeinen Tags, für die festen Versionen prüft das der Durchstich. Das Image des Scanners und dessen Herausgeber werden vor der ersten Nutzung geprüft. Die pnpm-Regeln aus `tools/praesentation` gelten unverändert auch für `client/` und `demo/e2e/`.

## Threat model (lightweight)
| Asset | Threat (STRIDE) | Mitigation | REQ/NFR |
|---|---|---|---|
| Session | Untergeschobene oder erratene Session-ID (Spoofing) | Neue 256-Bit-ID nach dem Login, `__Host-`-Cookie | REQ-026, REQ-028 |
| Login | Fremde Antwort am Callback (Spoofing) | `state`, PKCE, Nonce, Einmalnutzung | REQ-025, REQ-027 |
| Aktionen des Benutzers | CSRF, auch von einer Nachbar-Subdomain wie dem Gegenbeispiel (Tampering) | Pflicht-Header, keine CORS-Freigabe | REQ-034 |
| Access Token | Weiterleitung an fremde Ziele, SSRF (Information disclosure) | Feste Ziele, keine Weiterleitungen, kodierte Pfade abgelehnt | REQ-035, REQ-036 |
| Tokens und Session-IDs | Sichtbar in Logs oder Fehlern (Information disclosure) | Keine Werte in Meldungen; Test durchsucht die Logs | NFR-016 |
| Bestell-API | Token für andere Empfänger (Elevation of privilege) | Prüfung von Aussteller, Ablauf und Empfänger | REQ-037 |
| BFF | Speicher durch viele offene Logins (Denial of service) | Ablaufzeit, Obergrenze, Aufräumen; nur lokal erreichbar | NFR-014 |
| Rechner der Teilnehmenden | Missbrauch des lokalen Vertrauens (Spoofing) | Name Constraints, Schlüssel gelöscht, 90 Tage, Rückbau | NFR-013, REQ-052 |
| Rechner beim Bauen | Manipuliertes Paket oder Image (Tampering) | Fixierte Versionen und Digests, 7 Tage Wartezeit, gesperrte Skripte, Scans | NFR-017 |
| Repository | Eingecheckte Geheimnisse (Information disclosure) | Erzeugung je Rechner, `.gitignore`, Gitleaks | NFR-012 |
| Fremde Projekte | Gegenbeispiel oder Library 0.x wird übernommen | Deutliche Kennzeichnung, getrennt und standardmäßig aus | REQ-055, REQ-056, NFR-020 |

Schadcode im Browser kann weiterhin Anfragen über das BFF senden. Schritt 6 zeigt das absichtlich.

## Test strategy
| Level | What | Tool | REQ |
|---|---|---|---|
| Unit | Ablage, Ablaufzeiten mit gestellter Uhr, Sperre, Cookie, Konfigurationsprüfung | JUnit, AssertJ | REQ-028, REQ-030, REQ-039, REQ-047, REQ-048 |
| Unit | Zustände und Meldungen des Clients | Vitest | REQ-044, REQ-045 |
| Architektur | Library ohne Bezug zu BFF und Gateway | ArchUnit | REQ-046 |
| Integration | Login, Refresh, Logout und Fehlerfälle in der fremden Anwendung gegen den Test-Identity-Server per HTTPS | Spring Boot Test, JDK-Server | REQ-025 bis REQ-031, REQ-034, REQ-038 bis REQ-043, REQ-046, REQ-053 |
| Integration | Weiterleitung, Reihenfolge 401/403/404, 502, Header und Cookies gegen eine Test-API | Spring Boot Test, JDK-Server | REQ-032, REQ-033, REQ-035, REQ-036 |
| Integration | Ungültige Tokens an der Bestell-API | Spring Boot Test | REQ-037 |
| E2E | Sieben Schritte gegen das vollständige System mit Keycloak, Chromium und Firefox; Aufzeichnung aller Anfragen; Suche nach echten Werten in den Logs | Playwright | REQ-029, REQ-032, REQ-038, REQ-042, REQ-044, REQ-054, NFR-008, NFR-015, NFR-016 |
| E2E | Gegenbeispiel aus und an | Playwright | REQ-055, REQ-056 |
| E2E | Barrierefreiheit, 320 px Breite | axe-core | NFR-018 |
| Betrieb | Fehlende Voraussetzungen, Neustart, Start ohne Netzwerk, Zertifikat, Ports, Zeit und Speicher | Shell-Prüfung mit Docker | REQ-050, REQ-051, NFR-009, NFR-010, NFR-013, NFR-014 |
| Scan | Pakete, Images, Geheimnisse | osv-scanner, `pnpm audit`, Gitleaks | NFR-012, NFR-017 |
| Manuell | Einrichtung und Rückbau je Plattform, Edge und Chrome, Kommentare, Kennzeichnung der Library | `abnahme.md` | REQ-049, REQ-052, NFR-011, NFR-019, NFR-020 |

Die E2E-Prüfung läuft hier gegen echte lokale Container statt gegen eine nachgebaute API, weil NFR-008 genau dieses Zusammenspiel verlangt. Dabei lösen beide Browser die Hostnamen über Testeinstellungen auf, damit Entwickelnde ihre Hosts-Datei dafür nicht ändern müssen.

**Laufzeit:** Java-Module, Client und Scans lassen sich getrennt und gleichzeitig ausführen. Weil der Entwicklungsrechner nur rund 8 GB Arbeitsspeicher hat, laufen Java-Tests und das vollständige Demosystem nacheinander.

## Rollout and rollback
1. **Durchstich:** Zertifikat, Hostnamen, Eingang, Keycloak, einfacher Login und API-Aufruf. Messung von Zeit und Speicher. Vorerst genügt der Test auf dem Entwicklungsrechner; macOS und Windows folgen manuell mit `demo/plattformtest/`.
2. **Library** mit allen Fehlerfällen und fremder Anwendung.
3. **BFF und Bestell-API**, parallel dazu der **Client**.
4. **Gesamtsystem:** Startbefehl, Anleitung, sieben Schritte automatisch.
5. **Gegenbeispiel**, falls gewünscht.
6. **Abnahme**, danach T-017 der Präsentation mit Screenshots und Probelauf.

Es wird nichts veröffentlicht. Code lässt sich über Git zurücknehmen, Änderungen am Rechner über den dokumentierten Rückbau.

## Risks
| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Hostnamen oder Zertifikat scheitern auf einer Plattform, etwa bei Firefox oder durch Vorgaben auf Firmenrechnern | Mittel | Hoch | Durchstich zuerst; Rückfall auf `*.localhost` laut ADR 0003 |
| Port 443 ist auf dem Rechner belegt | Mittel | Mittel | Prüfung mit klarer Meldung; anderer Port nur, wenn der Durchstich das nahelegt |
| Eigener Session-Code enthält Fehler | Mittel | Hoch | Wenig Code, Tests zuerst, besonders für Wettläufe; Sicherheitsreview vor Schritt 4 |
| Keycloak verfehlt 120 Sekunden oder 4 GB | Niedrig | Mittel | Optimiertes Image, feste Speichergrenzen, Messung im Durchstich |
| Frühe Schwachstellen in neuen Hauptversionen oder Images | Mittel | Mittel | Scans im Gate; befristete, begründete Ausnahmen |

## Out of scope / follow-ups
- Folgespezifikation für die Reife der Library: stabile API, Redis oder Spring Session, Rate Limiting, Veröffentlichung unter einer eigenen Gruppen-ID
- CI-Pipeline, sobald ein Remote-Repository feststeht
- Safari
- Kapitel 7 um einen Hinweis auf das Gegenbeispiel ergänzen, falls es umgesetzt wird
