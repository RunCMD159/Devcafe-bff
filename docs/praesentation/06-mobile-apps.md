# Mobile Apps

Eine native App ist wie eine Browser-Anwendung ein Public Client: Sie kann kein fest
eingebautes Geheimnis bewahren. Sie kann Token aber anders ablegen.

## Warum die Token-Ablage anders ist

- **Browser:** Schadcode im Browser hat dieselben Rechte wie die Anwendung
  ([RFC 10017, 5](quellen.md#rfc-10017)). Weder localStorage noch sessionStorage noch
  IndexedDB verhindern das Abgreifen von Token vollständig ([RFC 10017, 8.5](quellen.md#rfc-10017)).
- **Native App:** Sie teilt keinen JavaScript-Kontext mit einer Webseite und kann den sicheren
  Speicher des Betriebssystems nutzen.
- **iOS:** Die Keychain ist eine verschlüsselte Datenbank für kleine Geheimnisse
  ([Apple Keychain](quellen.md#apple-keychain)).
- **Android:** Der Keystore speichert Schlüssel, nicht die Token. Ein üblicher Weg: die Token
  mit einem Schlüssel aus dem Keystore verschlüsseln und so ablegen.

Das ist kein absoluter Schutz. Eine kompromittierte App kann Keystore-Schlüssel eventuell
benutzen ([Android Keystore](quellen.md#android-keystore)).

## Wann trotzdem ein Backend?

Unsere Einschätzung: Im Standardfall braucht eine native App kein BFF
(siehe [Entscheidungshilfe](04-entscheidungshilfe.md)). Ein eigenes Backend lohnt sich,
zum Beispiel wenn:

- ein Drittdienst ein Geheimnis verlangt, das nicht in die App gehört,
- die App eigene, zugeschnittene APIs braucht,
- Web und App dieselben Regeln an einer Stelle nutzen sollen.

## Best Practices

| Praxis | Verbindlichkeit | Quelle |
|---|---|---|
| Login im externen Browser | MUST | [RFC 8252, 5](quellen.md#rfc-8252) |
| Eingebettete WebView für den Login | MUST NOT | [RFC 8252, 8.12](quellen.md#rfc-8252) |
| Authorization Code mit PKCE | MUST | [RFC 9700, 2.1.1](quellen.md#rfc-9700) |
| Beanspruchte https-URI als Redirect, wo möglich | SHOULD | [RFC 8252, 7.2](quellen.md#rfc-8252) |
| Redirect URI exakt vergleichen, Loopback-Port ausgenommen (Authorization Server) | MUST | [RFC 9700, 2.1](quellen.md#rfc-9700) |
| Token im sicheren Speicher des Betriebssystems | Gängige Umsetzung; der Control verlangt nur sichere Speicherung | [MASVS-STORAGE-1](quellen.md#masvs) |
| Kein Client-Secret in der App: nicht vertraulich | Als Public Client registrieren: MUST | [RFC 8252, 8.4, 8.5](quellen.md#rfc-8252) |

Ausnahme beim letzten Punkt: Geheimnisse, die je App-Instanz einzeln ausgestellt werden
([RFC 8252, 8.4](quellen.md#rfc-8252)).

## Vertiefung: Redirect-Varianten

Über die Redirect URI kommt die Antwort vom Browser zurück in die App. Authorization Server
müssen alle drei Varianten anbieten ([RFC 8252, 7](quellen.md#rfc-8252)).

| Variante | Regel | Quelle |
|---|---|---|
| Beanspruchte https-URI | Wo möglich vorziehen (SHOULD) | [RFC 8252, 7.2](quellen.md#rfc-8252) |
| Private-Use-URI-Schema | Eigene Domain, umgekehrt geschrieben (MUST) | [RFC 8252, 7.1](quellen.md#rfc-8252) |
| Loopback-IP | Jeder Port erlaubt (MUST) | [RFC 8252, 7.3](quellen.md#rfc-8252) |

Für Loopback ist die IP-Adresse gemeint; `localhost` wird nicht empfohlen
([RFC 8252, 8.3](quellen.md#rfc-8252)).

## Vertiefung: Refresh Token

- Refresh Token für Public Clients müssen an den Sender gebunden sein oder rotiert werden
  ([RFC 9700, 2.2.2](quellen.md#rfc-9700)).
- Nach längerer Inaktivität sollten sie verfallen ([RFC 9700, 4.14.2](quellen.md#rfc-9700)).

## Vertiefung: Seit RFC 8252

RFC 8252 stammt von 2017. Der RFC-Index führt keine formale Aktualisierung, spätere Regeln
gelten aber auch für Apps:

- Der Implicit Grant ist veraltet. Clients sollten ihn bis auf eng begrenzte Ausnahmen nicht
  nutzen; die Alternative ist der Authorization Code mit PKCE ([RFC 9700, 2.1.1 und 2.1.2](quellen.md#rfc-9700)).
- Alle Authorization Server müssen PKCE unterstützen
  ([RFC 9700, 2.1.1](quellen.md#rfc-9700)).
- Gegen Mix-up-Angriffe nennt RFC 9700 vorrangig den Parameter `iss`; eigene Redirect URIs je
  Authorization Server sind dort die Ausweichlösung ([RFC 9700, 2.1](quellen.md#rfc-9700)).
