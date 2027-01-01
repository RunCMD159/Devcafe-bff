# token-handler

> **Version 0.x – nicht für den Produktiveinsatz freigegeben.** Die Library gehört zu einem Demoprojekt. Java-Schnittstellen und Einstellungen sind kein stabiler Vertrag und können sich ohne Vorwarnung ändern. Lies vor dem Einbinden die [bekannten Grenzen](#bekannte-grenzen).

Die Library macht eine Spring-Boot-Anwendung zum Token Handler: Sie übernimmt Login, Ablage der Tokens, Refresh, Session-Cookie und Logout. Der Browser erhält nur ein Cookie mit zufälliger Kennung, keine Access oder Refresh Tokens. Das OAuth-Protokoll übernimmt Spring Security.

Sie kennt weder Gateway noch Routing. Was hinter den geschützten Pfaden passiert, bestimmt deine Anwendung.

## Voraussetzungen

- Java 21, Spring Boot 4.2.1, Servlet-Stack (kein WebFlux, kein Quarkus)
- Die Anwendung ist für den Browser per HTTPS erreichbar, auch über einen vorgeschalteten Proxy. Die `__Host-`-Cookies funktionieren sonst nicht.
- Ein Identity Server mit OpenID Connect:
  - Discovery unter `<issuer>/.well-known/openid-configuration`, alle Endpunkte per HTTPS
  - Authorization Code mit PKCE, ID Token mit RS256 signiert
  - Client-Anmeldung mit `client_secret_basic` oder `client_secret_post`
  - Widerruf nach RFC 7009 (`revocation_endpoint`), sonst bleiben Refresh Tokens nach dem Logout gültig
  - für den Logout auch beim Identity Server ein `end_session_endpoint`

## Einbinden

Die Library ist nicht veröffentlicht. Sie entsteht als Modul dieses Maven-Projekts:

```xml
<dependency>
  <groupId>de.devcafe</groupId>
  <artifactId>token-handler</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Danach genügt die Konfiguration. Eigener Sicherheitscode ist nicht nötig:

```properties
token-handler.issuer=https://login.example.com/realms/devcafe
token-handler.client-id=bestell-bff
token-handler.redirect-uri=https://app.example.com/bff/callback

# Das Client-Secret steht in der Datei /run/secrets/token-handler.client-secret
spring.config.import=optional:configtree:/run/secrets/
```

Das Client-Secret gehört in eine Datei, nicht in die Konfiguration, die Umgebung oder das Repository. Die Redirect-URI und die Rücksprungadresse nach dem Logout müssen beim Identity Server eingetragen sein.

Dem Zertifikat des Identity Servers muss der Truststore der JVM vertrauen (`javax.net.ssl.trustStore`). Die Prüfung lässt sich nicht abschalten.

Eine vollständige, minimale Anwendung liegt in [`token-handler-example`](../token-handler-example).

## Schnittstellen

### Endpunkte

Die Pfade sind fest und gelten unterhalb des Context Path.

| Aufruf | Wirkung | Antworten |
|---|---|---|
| `GET /bff/login` | Leitet zum Identity Server weiter und setzt `__Host-login` | 302, 503 |
| `GET /bff/callback` | Schließt den Login ab, setzt `__Host-session`, leitet zur Startseite (eine Ebene über `/bff`) | 303, 400, 503 |
| `GET /bff/user` | Liefert `{"anzeigename": "…"}` | 200, 401, 403, 503 |
| `POST /bff/logout` | Beendet die Session, widerruft das Refresh Token und liefert `{"logoutUrl": "…"}` | 200, 401, 403, 503 |

`/bff/login` und `/bff/callback` sind Navigationen des Browsers. Jeder andere Aufruf unter `/bff/**` und unter den geschützten Pfaden braucht eine Session (sonst 401) und den Header `X-CSRF: 1` (sonst 403). Fehler folgen RFC 9457 (Problem Details). Fällt die Session-Ablage aus, antworten sie mit 503; das Cookie bleibt.

Nach dem Logout öffnet der Client die `logoutUrl` im Browser, damit auch der Identity Server abmeldet. Ohne `end_session_endpoint` ist sie die Rücksprungadresse.

### Access Token verwenden

```java
@GetMapping("/api/orders")
List<Order> orders() {
  String token = accessTokens.validOne().getTokenValue();
  // an die nachgelagerte API weitergeben, nie an den Browser
}
```

`AccessTokens.validOne()` liefert das Token der Session zum aktuellen Request und erneuert es bei Bedarf: ab 10 Sekunden Restlaufzeit, bei Tokens unter 20 Sekunden Laufzeit ab der Hälfte. Ohne brauchbares `expires_in` gelten 60 Sekunden. Ein Refresh findet nur statt, wenn die Anwendung so nachfragt.

Der Aufruf gehört in den Request-Thread eines geschützten Pfads. In Controllern und `RouterFunction`s beantwortet die Library die Ausnahmen selbst: `SessionEnded` mit 401, `AccessTokenUnavailable` mit 503 (die Session bleibt bestehen).

### Eigene Session-Ablage

Stellt die Anwendung eine Bean vom Typ `SessionStore` bereit, verwendet die Library nur diese. Die Ablage muss:

- gleichzeitige Aufrufe vertragen,
- `update` und `delete` je ID atomar ausführen; nach dem Löschen darf kein `update` die Session wieder anlegen,
- alte Einträge selbst entfernen (die Library räumt nur ihre eigene Ablage auf),
- IDs und Inhalte aus Logs heraushalten.

`Session` enthält die Tokens und über die Client-Registrierung auch das Client-Secret. Eine Ablage außerhalb des Arbeitsspeichers muss diese Werte entsprechend schützen. Kennungen und Ablauf bestimmt weiterhin die Library.

Öffentlich sind nur die Typen im Paket `de.devcafe.tokenhandler`. Die Unterpakete sind intern.

## Verhalten gegenüber deiner Anwendung

- **Alles Übrige ist gesperrt.** Pfade außerhalb von `/bff/**` und den geschützten Pfaden sind nicht erreichbar, auch keine statischen Dateien oder Health-Endpunkte. Gib sie bei Bedarf mit einer eigenen `SecurityFilterChain` frei; für deren Pfade trägst du die Verantwortung.
- **Kein CORS.** Die Library erteilt auf ihren Pfaden keine CORS-Freigabe. Ein eigener `CorsFilter` vor Spring Security würde das umgehen; richte für geschützte Pfade keine Freigabe ein.
- **Abgewiesene Pfade.** Was die Firewall von Spring Security ablehnt, beantwortet die Library für die ganze Anwendung mit 404. Eine eigene Bean `RequestRejectedHandler` ersetzt das.
- **Keine `HttpSession`.**
- **Inaktiv bleibt sie nur in einem Fall:** Ist keine Eigenschaft `token-handler.*` gesetzt und bringt die Anwendung eine eigene `ClientRegistrationRepository` und eine eigene `SecurityFilterChain` mit, hält sich die Library zurück und schreibt eine Warnung. Sonst bricht der Start bei fehlenden oder unsicheren Werten ab.
- **Nur für Tests:** Beans mit den Namen `tokenHandlerClock` (`Clock`) und `tokenHandlerSslContext` (`SSLContext`) ersetzen Uhr und Vertrauensanker.

Der Identity Server wird erst beim ersten Login gefragt, nicht beim Start. Aufrufe an ihn haben ein Zeitlimit von 5 Sekunden und folgen keinen Weiterleitungen.

## Einstellungen

Alle Namen beginnen mit `token-handler.`.

| Einstellung | Standard | Regel |
|---|---|---|
| `issuer` | – (Pflicht) | HTTPS, ohne Benutzer, Query und Fragment |
| `client-id` | – (Pflicht) | nicht leer |
| `client-secret` | – (Pflicht) | nicht leer |
| `redirect-uri` | – (Pflicht) | HTTPS, endet auf `/bff/callback`, ohne Query und Fragment |
| `logout-redirect-uri` | Startseite: eine Ebene über `/bff` der `redirect-uri` | HTTPS, ohne Query und Fragment |
| `scopes` | `openid`, `profile` | muss `openid` enthalten |
| `protected-paths` | `/api/**` | mindestens ein Pfad, jeder beginnt mit `/`; `/bff/**` ist immer geschützt |
| `session.inactivity` | `30m` | größer 0, höchstens `30m` |
| `session.max-duration` | `8h` | größer 0, höchstens `8h` |
| `pending-logins.validity` | `10m` | größer 0, höchstens `10m` |
| `pending-logins.max-count` | `1000` | 1 bis 100000 |
| `cleanup-interval` | `1m` | größer 0, höchstens `10m` |

Die Grenzen der Session lassen sich nur verkürzen. Anfragen, die am fehlenden CSRF-Header scheitern, zählen nicht als Aktivität.

## Bekannte Grenzen

- **Ablage im Speicher.** Die mitgelieferte Ablage verliert alle Sessions beim Neustart und teilt sie nicht zwischen Instanzen.
- **Offene Logins liegen immer im Speicher**, auch mit eigener Session-Ablage. Login und Callback müssen dieselbe Instanz erreichen.
- **Refresh-Sperre nur je Instanz.** Mehrere Instanzen mit gemeinsamer Ablage können dieselbe Session gleichzeitig erneuern. Lehnt der Identity Server eine davon mit `invalid_grant` ab und liegt inzwischen ein anderes Refresh Token in der Ablage, bleibt die Session bestehen. Es bleibt ein Zeitfenster: Hat die erfolgreiche Instanz beim Nachlesen noch nicht gespeichert oder speichert sie zwischen Nachlesen und Löschen, wird die Session trotzdem gelöscht (`SessionStore` kennt kein bedingtes Löschen). Erkennt der Identity Server die Wiederverwendung eines rotierten Tokens, beendet er außerdem selbst den ganzen Login.
- **Vormerkung für späten Widerruf nur je Instanz und kurzlebig** (etwa eine Minute). Kommt ein Refresh nach dem Logout mit neuen Tokens zurück, widerruft sie nur die Instanz, die den Logout ausgeführt hat. Ein Logout auf einer anderen Instanz widerruft das Token aus einem gleichzeitigen Refresh nicht.
- **Keine Obergrenze für Sessions, kein Rate Limiting.** Jeder Login legt eine Session an. Nur offene Logins sind begrenzt; viele Aufrufe von `/bff/login` verdrängen die ältesten, auch die anderer Benutzer. Begrenze die Aufrufe vor der Anwendung (Proxy oder Gateway), auch für `/bff/login`.
- **Abgelaufene Sessions werden nicht widerrufen.** Läuft eine Session ab, verwirft die Library ihre Tokens, ohne den Identity Server zu informieren. Dort bleiben sie bis zu ihrem eigenen Ablauf gültig.
- **Die Anmeldung beim Identity Server kann die Session überleben**, nach ihrem Ablauf oder einem Neustart des BFF. Der nächste Klick auf „Anmelden“ meldet dann den vorherigen Benutzer ohne Passwort wieder an, und ein Logout ist ohne Session im BFF nicht möglich. Gegenmaßnahmen: die Sitzungszeiten des Identity Servers an die des BFF angleichen (bei Keycloak „SSO Session Idle“ und „SSO Session Max“) oder eine neue Anmeldung mit `prompt=login` oder `max_age` verlangen. Beides bietet die Library nicht als Einstellung.
- **Ersetzte Tokens bei erneutem Login.** Meldet sich derselbe Browser in derselben Sitzung des Identity Servers erneut an, bleibt das Refresh Token der ersetzten Session dort bis zum Logout oder zum Ende dieser Sitzung gültig. Ein Widerruf würde auch den neuen Login beenden.
- **Speichern schlägt zweimal fehl.** Lässt sich bei einem Refresh mit Rotation das neue Token nicht speichern, widerruft die Library es. Läuft gleichzeitig ein neuer Login in derselben Sitzung des Identity Servers, kann das auch diesen beenden.
- **Widerruf ohne Wiederholung.** Schlägt er fehl, bleibt nur eine Warnung im Log. Ein bereits ausgestelltes Access Token wird nie widerrufen und gilt bis zu seinem Ablauf.
- **Die `logoutUrl` enthält das ID Token** (`id_token_hint`). Sie gelangt damit in den Browser und kann in dessen Verlauf und in Logs des Identity Servers oder eines Proxys stehen. Logge sie nicht.
- **Kein Back-Channel Logout.** Beendet der Identity Server den Login, merkt die Library das erst beim nächsten Refresh.
