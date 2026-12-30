# Sicherheitsmechanismen

Eine Webanwendung mit Login und APIs (Schnittstellen) muss zwei Fragen beantworten: Wer ist angemeldet? Womit darf die Anwendung auf Daten zugreifen?

Bei OAuth 2.0 dienen dazu **Token**, digitale Schlüssel. Entscheidend ist, wo sie liegen. Schadcode im Browser hat dieselben Rechte wie der Code der Anwendung ([RFC 10017, 5](quellen.md#rfc-10017)).

## Vier Mechanismen im Vergleich

| Mechanismus | Token-Speicherort | Vorteil | Nachteil |
|---|---|---|---|
| Serverseitige Session ohne OAuth | Keine Token; Browser hat nur ein Session-Cookie | Einfacher Aufbau | Kein delegierter API-Zugriff nach OAuth; anfällig für CSRF |
| OAuth-Client im Browser | Access und Refresh Token im Browser | Kein eigenes Backend nötig | Schadcode kann Token stehlen und neue beschaffen |
| Token-Mediating Backend | Refresh Token im Backend, Access Token im Browser | Refresh Token bleibt geschützt; Browser ruft APIs direkt auf | Schadcode kann das Access Token stehlen |
| Backend for Frontend (BFF) | Im BFF oder verschlüsselt im `HttpOnly`-Cookie, für JavaScript nicht lesbar | Kein Token-Diebstahl im Browser | Jeder API-Aufruf läuft über das BFF; anfällig für CSRF |

Bei CSRF löst eine fremde Seite in deinem Namen eine Aktion aus, weil der Browser das Cookie automatisch mitschickt. Das BFF muss das abwehren ([RFC 10017, 6.1.3.3](quellen.md#rfc-10017)).

**Sicherheitsreihenfolge** der drei OAuth-Muster, absteigend ([RFC 10017, 6](quellen.md#rfc-10017)):

1. Backend for Frontend
2. Token-Mediating Backend
3. OAuth-Client im Browser

Die Session ohne OAuth gehört nicht zu dieser Reihenfolge.

Das BFF hält Token vom Browser fern und verhindert so Token-Diebstahl im Browser. **Schadcode im Browser kann aber weiterhin Anfragen über den Browser an das BFF senden** ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)). Ein BFF ist kein Schutz vor XSS, also vor eingeschleustem Code.

## Veraltete Verfahren

| Verfahren | Status | Alternative |
|---|---|---|
| Implicit Grant: Access Token kommt direkt mit der Weiterleitung | Veraltet | Authorization Code Grant mit PKCE |
| Resource Owner Password Credentials Grant: Anwendung erhält das Passwort | Veraltet | Authorization Code Grant mit PKCE |

Wie verbindlich ist das?

- **Implicit Grant, allgemein:** Clients sollten ihn nicht nutzen, außer Token Injection (Unterschieben fremder Token) ist verhindert und die Leckwege sind entschärft ([RFC 9700, 2.1.2](quellen.md#rfc-9700)).
- **Implicit Grant, Browser-Clients:** Sie dürfen ihn nicht nutzen (MUST NOT, [RFC 10017, 7.2](quellen.md#rfc-10017)).
- **Password Grant:** Er darf nicht verwendet werden ([RFC 9700, 2.4](quellen.md#rfc-9700); [RFC 10017, 7.3](quellen.md#rfc-10017)).

PKCE bindet den Login an den, der ihn begonnen hat. Public Clients, etwa Code im Browser, müssen es verwenden ([RFC 9700, 2.1.1](quellen.md#rfc-9700)).

## Einfach erklärt

### ELI5: Token-Diebstahl

Ein Token ist wie ein Schlüssel zu deinen Daten. Wer ihn kopiert, kann ihn oft benutzen, als wäre er du. Schadcode im Browser sucht nach solchen Schlüsseln und schickt sie an Fremde. Die öffnen damit deine Daten von ihrem eigenen Computer aus. Darum soll der Schlüssel gar nicht erst im Browser liegen.

### Alltagsvergleich: Token-Diebstahl

Jemand kopiert deine Hotel-Zimmerkarte und geht damit ins Zimmer, ohne dass du etwas merkst.

Beim BFF bleibt die Karte an der Rezeption. Niemand kann sie kopieren. Wer aber in deinem Namen an der Rezeption bestellt, bekommt die Bestellung trotzdem ausgeführt.

## Vertiefung: Warum Token im Browser schwer zu schützen sind

- **Kurze Laufzeiten und Refresh Token Rotation** (jedes Refresh Token gilt nur einmal) schützen nicht, wenn Schadcode laufend neue Token abgreift ([RFC 10017, 5.1.2](quellen.md#rfc-10017)).
- **Neue Token beschaffen:** Ist die Sitzung beim Authorization Server aktiv und erlaubt er stille Abläufe, kann Schadcode über einen unsichtbaren Frame eigene Token holen. Auch an den Sender gebundene Token (DPoP) helfen dagegen nicht ([RFC 10017, 5.1.3](quellen.md#rfc-10017)).
- **Web Storage** (`localStorage`, `sessionStorage`) und IndexedDB verhindern das Abgreifen durch Schadcode nicht vollständig ([RFC 10017, 8.5](quellen.md#rfc-10017)).
