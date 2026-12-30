# Entscheidungshilfe

Vier Fragen mit Ja oder Nein führen zu genau einer Empfehlung. Beantworten Sie die Fragen für jedes Frontend einzeln.

## Entscheidungsbaum

```mermaid
flowchart TD
  accTitle: Entscheidungsbaum zur Wahl der Architektur
  accDescr: Native Apps folgen den Regeln für native Apps ohne BFF. Web-Anwendungen ohne Access Token nutzen eine Server-Session ohne BFF. Mit Access Token führen sensible Daten oder ein betreibbares Backend zum BFF, sonst bleibt der OAuth-Client im Browser.
  F1{{"1. Native Mobile App?"}}
  F2{{"2. API verlangt Access Token?"}}
  F3{{"3. Geschäftlich, sensibel<br/>oder personenbezogen?"}}
  F4{{"4. Eigenes Backend<br/>betreibbar?"}}
  A(["A: Native App ohne BFF"])
  B(["B: Server-Session ohne BFF"])
  C(["C: BFF"])
  D(["D: Browser-Client ohne BFF"])
  F1 -->|Ja| A
  F1 -->|Nein| F2
  F2 -->|Nein| B
  F2 -->|Ja| F3
  F3 -->|Ja| C
  F3 -->|Nein| F4
  F4 -->|Ja| C
  F4 -->|Nein| D
```

Kernaussage: Mit Access Token im Web ist das BFF der Regelfall, aber nicht jede Anwendung braucht eines.

## Die Pfade

| Antworten | Empfehlung | Begründung |
|---|---|---|
| 1 Ja | A: Native App ohne BFF | Die App meldet über einen externen Browser an; das muss sie ([RFC 8252, 5](quellen.md#rfc-8252)). Mehr in [Mobile Apps](06-mobile-apps.md). |
| 1 Nein, 2 Nein | B: Server-Session ohne BFF | Ohne Access Token braucht es keine Token-Verwaltung. Ein Session-Cookie genügt. CSRF-Schutz bleibt nötig ([OWASP Session, SameSite Attribute](quellen.md#owasp-session)). |
| 1 Nein, 2 Ja, 3 Ja | C: BFF | Für solche Anwendungen „strongly recommended“ ([RFC 10017, 6.1.4.3](quellen.md#rfc-10017)). |
| 1 Nein, 2 Ja, 3 Nein, 4 Ja | C: BFF | Sicherstes der drei OAuth-Muster im Browser ([RFC 10017, 6](quellen.md#rfc-10017)). |
| 1 Nein, 2 Ja, 3 Nein, 4 Nein | D: Browser-Client ohne BFF | Keiner der Fälle, für die der RFC davon abrät ([RFC 10017, 6.3.4.3](quellen.md#rfc-10017)). PKCE ist ein Muss ([6.3.2.1](quellen.md#rfc-10017)). Schadcode kann Token stehlen. |

Pfad D ist nach unserer Einschätzung selten: Wer Nutzer anmeldet, verarbeitet meist personenbezogene Daten. Pfad C gilt auch, wenn das Team den Backend-Betrieb erst aufbauen muss.

## Vor- und Nachteile

Die Angaben zu Betrieb und Aufwand sind eigene Einschätzungen.

### Token Handler

| Bereich | Vorteil | Nachteil |
|---|---|---|
| Sicherheit | JavaScript im Browser kann keine Token lesen. | Ein Fehler trifft Login und alle Sessions. |
| Betrieb | Login und Refresh liegen an einer Stelle. | Weiterer kritischer Baustein mit Updates und Geheimnissen. |
| Skalierung | Sessions im Cookie brauchen keinen gemeinsamen Speicher. | Sessions im Server brauchen bei mehreren Instanzen einen gemeinsamen Speicher. |
| Aufwand | Wiederverwendbar für mehrere BFFs. | Refresh, Logout und Ausfälle sind zu behandeln. |

### Backend for Frontend

| Bereich | Vorteil | Nachteil |
|---|---|---|
| Sicherheit | Verhindert Token-Diebstahl im Browser. | Braucht eigene CSRF-Abwehr; das ist ein Muss ([RFC 10017, 6.1.3.3](quellen.md#rfc-10017)). |
| Betrieb | Zentraler Ort für Rate Limiting ([RFC 10017, 6.1.4.1](quellen.md#rfc-10017)). | Fällt es aus, fällt das Frontend aus. |
| Skalierung | Wächst mit seinem Frontend. | Jeder API-Aufruf läuft durch das BFF: mehr Last und Latenz. |
| Aufwand | APIs passend zum Frontend. | Ein Backend je Frontend: Code, Tests, Deployment. |

Zu den Sessions: Serverseitige Sessions empfiehlt der RFC beim BFF nur für kleine Installationen ([RFC 10017, 6.1.2.3](quellen.md#rfc-10017)). Liegen Access Token im Cookie, sollte dessen Inhalt verschlüsselt sein ([RFC 10017, 6.1.3.2](quellen.md#rfc-10017)).

## Was bleibt: Schadcode im Browser

Das BFF hält Token vom Browser fern und verhindert so Token-Diebstahl im Browser. **Schadcode im Browser kann aber weiterhin Anfragen über den Browser an das BFF senden** ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)). Die Abwehr von XSS bleibt deshalb nötig ([RFC 10017, 6.1.4.1](quellen.md#rfc-10017)).

## Vertiefung: Token-Mediating Backend

Der Baum führt nicht zum Token-Mediating Backend. Dort erhält der Browser das Access Token, und Schadcode kann es stehlen ([RFC 10017, 6.2.4](quellen.md#rfc-10017)). Wer es dennoch erwägt, dem wird dringend geraten, zuerst ein vollwertiges BFF zu prüfen ([RFC 10017, 6.2.4.4](quellen.md#rfc-10017)).
