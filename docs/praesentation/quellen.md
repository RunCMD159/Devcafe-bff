# Quellen

Dieses Verzeichnis enthält die Quellen der Präsentation mit ihren wichtigsten Aussagen; Schlüsselwörter in Großbuchstaben (MUST, SHOULD, MAY …) stammen aus dem Original, „Beschreibung“ kennzeichnet Aussagen ohne solches Schlüsselwort.

| Kürzel | Quelle | Status | Geprüft am | Relevante Abschnitte |
|---|---|---|---|---|
| RFC 10017 | [OAuth 2.0 for Browser-Based Applications](https://www.rfc-editor.org/rfc/rfc10017) | RFC, Best Current Practice (BCP 212), August 2026 | 2026-12-29 | 5, 6.1–6.3, 7–9 |
| RFC 9700 | [Best Current Practice for OAuth 2.0 Security](https://www.rfc-editor.org/rfc/rfc9700) | RFC, Best Current Practice (BCP 240), Januar 2025 | 2026-12-29 | 2.1–2.5, 4.1, 4.5, 4.7, 4.8, 4.14 |
| RFC 8252 | [OAuth 2.0 for Native Apps](https://www.rfc-editor.org/rfc/rfc8252) | RFC, Best Current Practice (BCP 212), Oktober 2017 | 2026-12-29 | 5–8 |
| RFC 7009 | [OAuth 2.0 Token Revocation](https://www.rfc-editor.org/rfc/rfc7009) | RFC, Proposed Standard, August 2013 | 2026-12-30 | 2, 2.1, 2.2, 3 |
| Cookies-Entwurf | [Cookies: HTTP State Management Mechanism (rfc6265bis)](https://datatracker.ietf.org/doc/html/draft-ietf-httpbis-rfc6265bis-22) | Entwurf, Version 22 (in der Warteschlange des RFC Editors) | 2026-12-29 | 4.1.2, 4.1.3, 5.6.7, 8.8 |
| Layered Cookies | [Cookies: HTTP State Management Mechanism (layered-cookies)](https://datatracker.ietf.org/doc/html/draft-ietf-httpbis-layered-cookies-02) | Entwurf, Version 02 (laut Datatracker abgelaufen) | 2026-12-29 | 4.1.3 |
| OWASP Session | [Session Management Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Session_Management_Cheat_Sheet.html) | OWASP Cheat Sheet | 2026-12-29 | Cookies, Session Expiration |
| OWASP CSRF | [Cross-Site Request Forgery Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html) | OWASP Cheat Sheet | 2026-12-29 | Token-Based Mitigation, Defense In Depth |
| OWASP XSS | [Cross Site Scripting Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Cross_Site_Scripting_Prevention_Cheat_Sheet.html) | OWASP Cheat Sheet | 2026-12-29 | Defense Philosophy, Other Controls |
| OWASP CSP | [Content Security Policy Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Content_Security_Policy_Cheat_Sheet.html) | OWASP Cheat Sheet | 2026-12-29 | Context, Strict CSP |
| OWASP SSRF | [Server Side Request Forgery Prevention Cheat Sheet](https://cheatsheetseries.owasp.org/cheatsheets/Server_Side_Request_Forgery_Prevention_Cheat_Sheet.html) | OWASP Cheat Sheet | 2026-12-29 | Case 1 |
| MASVS | [OWASP MASVS, Control MASVS-STORAGE-1](https://mas.owasp.org/MASVS/controls/MASVS-STORAGE-1/) | OWASP Standard | 2026-12-29 | STORAGE-1, STORAGE-2, [AUTH-1](https://mas.owasp.org/MASVS/controls/MASVS-AUTH-1/) bis AUTH-3 |
| Apple Keychain | [Keychain services](https://developer.apple.com/documentation/security/keychain-services) | Hersteller | 2026-12-29 | Übersicht, [Zugriffsschutz](https://developer.apple.com/documentation/security/restricting-keychain-item-accessibility) |
| Android Keystore | [Android Keystore system](https://developer.android.com/privacy-and-security/keystore) | Hersteller | 2026-12-29 | Security features |
| Curity Pattern | [The Token Handler Pattern for Single Page Applications](https://curity.io/resources/learn/the-token-handler-pattern/) | Hersteller | 2026-12-29 | Gesamter Artikel |
| Curity Design | [Token Handler Design Overview](https://curity.io/resources/learn/token-handler-overview/) | Hersteller | 2026-12-29 | OAuth Agent, OAuth Proxy, CSRF |
| OIDC RP-Logout | [OpenID Connect RP-Initiated Logout 1.0](https://openid.net/specs/openid-connect-rpinitiated-1_0.html) | OpenID Final, September 2022 | 2026-12-29 | 2, 3 |
| OIDC Back-Channel | [OpenID Connect Back-Channel Logout 1.0](https://openid.net/specs/openid-connect-backchannel-1_0.html) | OpenID Final mit Errata Set 1, Dezember 2023 | 2026-12-29 | 2.4–2.8 |
| OWASP Top 10 A03 | [A03:2025 Software Supply Chain Failures](https://top10.owasp.org/2025/A03_2025-Software_Supply_Chain_Failures/) | OWASP Top 10:2025 | 2026-12-29 | Description, How to prevent |
| SLSA | [SLSA v1.2: About](https://slsa.dev/spec/v1.2/about) | Spezifikation 1.2, Approved | 2026-12-29 | What is SLSA |

## RFC 10017

Die BCP-Nummer 212 ist durch den RFC-Index bestätigt; unter BCP 212 steht neben RFC 10017 auch RFC 8252.

### Bedrohung durch Schadcode im Browser

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Schadhaftes JavaScript hat dieselben Rechte wie der Code der Anwendung. | Beschreibung | 5 |
| Kurze Laufzeiten und Refresh Token Rotation schützen nicht gegen fortlaufendes Abgreifen der Token. | Beschreibung | 5.1.2 |
| Schadcode kann bei einem Public Client im Browser über einen unsichtbaren Frame neue, eigene Token beschaffen, sofern die Sitzung beim Authorization Server aktiv ist und dieser stille Abläufe erlaubt; auch DPoP hilft dagegen nicht. | Beschreibung | 5.1.3 |
| Schadcode kann Anfragen über den Browser des Opfers senden („Proxying Requests via the User's Browser“); Maßnahmen auf Anwendungsebene verhindern das nicht. | Beschreibung | 5.1.4 |

### Reihenfolge und Wahl der Architektur

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Die Muster sind in absteigender Sicherheit angeordnet: BFF, dann Token-Mediating Backend, dann OAuth-Client im Browser. | Beschreibung | 6 |
| Das BFF ist Confidential Client, verwaltet die Token in einer Cookie-Session und leitet alle Anfragen an den Resource Server weiter. | Beschreibung | 6.1 |
| Das BFF verhindert Token-Diebstahl und das Beschaffen neuer Token, aber nicht, dass Schadcode über das BFF Anfragen stellt. | Beschreibung | 6.1, 6.1.4.2 |
| Gegen die Übernahme der laufenden Anwendung (Client Hijacking) hilft nur, die Ausführung von Schadcode zu verhindern, etwa durch sicheres Programmieren und CSP. | Beschreibung | 6.1.4.1 |
| Das BFF ist ein geeigneter Ort für Anomalieerkennung und Rate Limiting. | Beschreibung | 6.1.4.1 |
| Die BFF-Architektur wird für Geschäftsanwendungen, sensible Anwendungen und Anwendungen mit personenbezogenen Daten „strongly recommended“. | Beschreibung | 6.1.4.3 |
| Beim Token-Mediating Backend erhält der Browser das Access Token; Schadcode kann es stehlen, Refresh Token bleiben geschützt. | Beschreibung | 6.2, 6.2.4 |
| Vor der Wahl eines Token-Mediating Backends wird dringend geraten, ein vollwertiges BFF zu prüfen („strongly recommended to evaluate“). | Beschreibung | 6.2.4.4 |
| Der reine Browser-Client wird für Geschäftsanwendungen, sensible Anwendungen und personenbezogene Daten nicht empfohlen („not recommended“). | Beschreibung | 6.3.4.3 |

### BFF: OAuth und Session

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Das BFF tritt als Confidential Client mit eigenen Zugangsdaten auf. | MUST | 6.1.3.1 |
| Das BFF nutzt den Authorization Code Grant nach RFC 9700, Abschnitt 2.1.1. | MUST | 6.1.3.1 |
| Das BFF erneuert abgelaufene Access Token mit dem Refresh Token und authentisiert sich dabei als Client. | Beschreibung | 6.1.2.2 |
| Es ist sinnvoll, die Session-Laufzeit an die maximale Laufzeit des Refresh Tokens anzugleichen und die Session bei ungültigem Refresh Token zu beenden. | Beschreibung | 6.1.2.2 |
| Serverseitige Sessions werden beim BFF nur für kleine Installationen empfohlen („only recommended in small-scale scenarios“). | Beschreibung | 6.1.2.3 |
| Bei clientseitigen Sessions genügt das Widerrufen von Access und Refresh Token, um den Zugriff auf geschützte Ressourcen zu beenden. | Beschreibung | 6.1.2.3 |

### BFF: Cookies

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Cookies des BFF tragen das Attribut Secure. | MUST | 6.1.3.2 |
| Cookies des BFF tragen das Attribut HttpOnly. | MUST | 6.1.3.2 |
| Cookies des BFF tragen SameSite=Strict. | SHOULD | 6.1.3.2 |
| Der Cookie-Pfad ist `/`. | SHOULD | 6.1.3.2 |
| Das Attribut Domain wird nicht gesetzt. | SHOULD NOT | 6.1.3.2 |
| Der Cookie-Name beginnt mit einem Präfix, das das Setzen per HTTP anzeigt, zum Beispiel `__Host-Http-`. | SHOULD | 6.1.3.2 |
| Liegen Access Token in clientseitigen Sessions, wird der Cookie-Inhalt verschlüsselt. | SHOULD | 6.1.3.2 |
| Die Verschlüsselung schützt das Token im Cookie, verhindert aber nicht den Missbrauch eines gestohlenen Cookies. | Beschreibung | 6.1.3.2 |
| Ein Abweichen von diesen Einstellungen braucht eine Begründung aus dem Einsatzszenario. | Beschreibung | 6.1.3.2 |

### BFF: CSRF

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Das BFF setzt eine wirksame CSRF-Abwehr um. | MUST | 6.1.3.3 |
| SameSite=Strict genügt nur, wenn das BFF mit keiner anderen Anwendung „same site“ (gleiche eTLD+1) ist; sonst reicht es nicht, etwa bei Übernahme einer Subdomain. | Beschreibung | 6.1.3.3.1 |
| CORS kann als CSRF-Abwehr dienen; sogenannte CORS-safelisted Requests (z. B. GET oder Formular-POST) werden jedoch ohne Preflight gesendet. | Beschreibung | 6.1.3.3.2 |
| Um diese Umgehung zu vermeiden, verlangt das BFF einen eigenen Request-Header. | SHOULD | 6.1.3.3.2 |
| Wird dieses Verfahren genutzt, stellt das BFF sicher, dass jede eingehende Anfrage den Header trägt. | MUST | 6.1.3.3.2 |
| Anti-Forgery-/Double-Submit-Cookies wirken, wenn sie für alle zustandsändernden Anfragen korrekt umgesetzt sind; sie sind nicht zwingend dem CORS-Ansatz vorzuziehen. | Beschreibung | 6.1.3.3.3 |

### BFF: Proxy und Ziel-APIs

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Das BFF kontrolliert ausgehende Anfragen streng und prüft den Zielhost vor dem Weiterleiten. | MUST | 6.1.3.6 |
| Dafür ist eine ausdrückliche Allowlist der erlaubten Resource Server nötig. | Beschreibung | 6.1.3.6 |
| Bei dynamischem Routing über Pfade wird streng geprüft, dass nur erlaubte Ziele erreichbar sind. | MUST | 6.1.3.6 |
| Ein dynamisch konfigurierbarer Proxy lässt nur ausdrücklich erlaubte Hosts und Pfade zu. | MUST | 6.1.3.6 |
| Erlaubte HTTP-Methoden je Endpunkt einzuschränken verkleinert die Angriffsfläche zusätzlich. | Beschreibung | 6.1.3.6 |

### Token-Mediating Backend

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Das Backend ist Confidential Client und nutzt den Authorization Code Grant. | MUST | 6.2.3.1 |
| Für die Cookies gelten dieselben Richtlinien wie beim BFF. | Beschreibung | 6.2.3.2 |
| Die CSRF-Abwehr betrifft die Endpunkte, über die die Anwendung Access Token erhält. | Beschreibung | 6.2.3.3 |
| Ein gespeichertes Token mit mehr Scopes als angefragt wird nicht an das Frontend gegeben. | SHOULD NOT | 6.2.2.3 |
| Stattdessen wird per Refresh Token ein Token mit kleinerem Scope angefordert. | SHOULD | 6.2.2.3 |

### OAuth-Client im Browser

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Public Clients im Browser setzen PKCE um; der Authorization Server unterstützt und erzwingt PKCE für sie. | MUST | 6.3.2.1 |
| Die Anwendung verhindert CSRF auf ihre Redirect URI (PKCE, state oder OpenID-Connect-nonce). | MUST | 6.3.2.2 |
| Der Authorization Server rotiert Refresh Token bei jeder Nutzung oder bindet sie an den Sender. | MUST | 6.3.2.3 |
| Der Authorization Server setzt eine maximale Laufzeit oder lässt ungenutzte Refresh Token verfallen. | MUST | 6.3.2.3 |
| Ein rotiertes Refresh Token verlängert eine vorab festgelegte Laufzeit nicht. | MUST NOT | 6.3.2.3 |
| Die Laufzeit des Refresh Tokens ist an die Session beim Authorization Server gekoppelt. | SHOULD | 6.3.2.3 |
| Der Authorization Server verlangt von Browser-Anwendungen keine Client-Authentisierung mit gemeinsamem Geheimnis. | MUST NOT | 6.3.3.1 |
| Der Authorization Server verlangt exakte Übereinstimmung der Redirect URI. | MUST | 6.3.3.2.1 |

### Abgeratene Muster und Token-Speicherung

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Browser-Clients nutzen den Authorization Code Grant. | MUST | 7.2 |
| Browser-Clients nutzen den Implicit Grant nicht. | MUST NOT | 7.2 |
| Um den Implicit Grant wirksam zu verhindern, gibt der Authorization Server keine Access Token in der Authorization Response aus. | MUST NOT | 7.2 |
| Der Resource Owner Password Credentials Grant wird nicht verwendet. | MUST NOT | 7.3 |
| Browser-Anwendungen mit OAuth oder OpenID Connect nutzen einen Redirect-basierten Ablauf. | MUST | 7.3 |
| Das Muster, den OAuth-Ablauf in einem Service Worker abzuwickeln, wird nicht empfohlen („not recommended“). | Beschreibung | 7.4.1.1 |
| Token per JavaScript in Cookies abzulegen ist zu unterlassen; das ist etwas anderes als das HttpOnly-Cookie eines BFF. | NOT RECOMMENDED | 8.1 |
| Weder localStorage noch sessionStorage noch IndexedDB verhindern das Abgreifen von Token durch Schadcode vollständig. | Beschreibung | 8.5 |
| Access Token erhalten kurze Laufzeiten und wenige Rechte. | Beschreibung | 9.1 |
| Der Authorization Server nimmt keine ungenutzten Claims in das ID Token auf. | SHOULD NOT | 9.1 |

## RFC 9700

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Authorization Server vergleichen Redirect URIs als exakte Zeichenketten; Ausnahme ist nur die Portnummer bei localhost-Redirect-URIs nativer Apps. | MUST | 2.1, 4.1.3 |
| Clients und Authorization Server stellen keine offenen Weiterleitungen (Open Redirector) bereit. | MUST NOT | 2.1 |
| Clients verhindern CSRF am Redirect-Endpunkt; ist PKCE-Unterstützung sichergestellt, dürfen sie sich darauf stützen, in OpenID Connect schützt auch nonce, sonst ist state Pflicht. | MUST | 2.1 |
| Public Clients verwenden PKCE. | MUST | 2.1.1 |
| Auch Confidential Clients verwenden PKCE. | RECOMMENDED | 2.1.1 |
| Als PKCE-Methode wird eine verwendet, die den Verifier nicht offenlegt; derzeit ist das nur S256. | SHOULD | 2.1.1 |
| Authorization Server unterstützen PKCE und erzwingen die Prüfung, wenn eine code_challenge gesendet wurde. | MUST | 2.1.1 |
| Authorization Server verhindern PKCE-Downgrade-Angriffe. | MUST | 2.1.1, 4.8.2 |
| Clients nutzen den Implicit Grant nicht, außer Token Injection ist verhindert und die Leckwege sind entschärft. | SHOULD NOT | 2.1.2 |
| Clients verwenden stattdessen den Response Type code oder einen anderen, bei dem das Access Token erst in der Token Response ausgegeben wird. | SHOULD | 2.1.2 |
| Authorization und Resource Server binden Access Token an den Sender (mTLS oder DPoP). | SHOULD | 2.2.1 |
| Refresh Token für Public Clients sind an den Sender gebunden oder werden rotiert. | MUST | 2.2.2 |
| Access Token erhalten nur die nötigen Rechte. | SHOULD | 2.3 |
| Access Token werden auf einen bestimmten Resource Server (oder wenige) als Audience beschränkt. | SHOULD | 2.3 |
| Ein Resource Server weist ein audience-beschränktes Token ab, das nicht für ihn bestimmt ist. | MUST | 2.3 |
| Der Resource Owner Password Credentials Grant wird nicht verwendet. | MUST NOT | 2.4 |
| Authorization Server erzwingen Client-Authentisierung, wo sich Zugangsdaten sicher ausgeben lassen. | SHOULD | 2.5 |
| Für die Client-Authentisierung werden asymmetrische Verfahren verwendet (mTLS, private_key_jwt). | RECOMMENDED | 2.5 |
| Der Authorization Server entscheidet nach Risikobewertung, ob er Refresh Token ausgibt. | MUST | 4.14.2 |
| Refresh Token sind an den zugestimmten Scope und die Resource Server gebunden. | MUST | 4.14.2 |
| Für Public Clients erkennt der Authorization Server Wiederverwendung durch Sender-Bindung oder Rotation; bei Rotation wird nach erkanntem Missbrauch das aktive Token widerrufen. | MUST | 4.14.2 |
| Refresh Token verfallen, wenn der Client eine Zeit lang inaktiv war. | SHOULD | 4.14.2 |
| Refresh Token dürfen bei Ereignissen wie Passwortwechsel oder Logout widerrufen werden. | MAY | 4.14.2 |

## RFC 8252

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Native Apps führen Authorization Requests in einem externen User-Agent aus. | MUST | 5 |
| Native Apps verwenden dafür keine eingebetteten User-Agents (WebView). | MUST NOT | 8.12 |
| Als externer User-Agent wird der Browser empfohlen, wo unterstützt auch als In-App-Browser-Tab. | RECOMMENDED | 6 |
| Öffentliche native Clients setzen PKCE um, Authorization Server unterstützen es. | MUST | 6, 8.1 |
| Authorization Server lehnen Anfragen nativer Apps ohne PKCE ab. | SHOULD | 8.1 |
| Authorization Server bieten mindestens drei Redirect-Varianten an: Private-Use-URI-Schema, beanspruchte https-URI und Loopback. | MUST | 7 |
| Private-Use-URI-Schemata beruhen auf einem eigenen Domainnamen in umgekehrter Reihenfolge. | MUST | 7.1 |
| Wo möglich, werden beanspruchte https-URIs den anderen Varianten vorgezogen. | SHOULD | 7.2 |
| Bei Loopback-IP-Redirects erlaubt der Authorization Server jeden Port. | MUST | 7.3 |
| `localhost` als Redirect URI wird nicht empfohlen; stattdessen die Loopback-IP. | NOT RECOMMENDED | 8.3 |
| Native Apps nutzen den Implicit Flow nicht. | NOT RECOMMENDED | 8.2 |
| Native Apps werden als Public Clients registriert (Ausnahme: je Instanz ausgestellte Geheimnisse). | MUST | 8.4 |
| Ein in der App fest eingebautes Geheimnis ist nicht vertraulich; Authorization Server sollen dafür keine Client-Authentisierung verlangen. | NOT RECOMMENDED | 8.5 |
| Verlangt ein Server dennoch ein solches Geheimnis, behandelt er die App als Public Client. | MUST | 8.5 |
| Native Apps senden einen zufälligen state-Wert und verwerfen unpassende Antworten. | RECOMMENDED | 8.9 |
| Je Authorization Server wird eine eigene Redirect URI verwendet. | REQUIRED | 8.10 |

### Seit RFC 8252 veröffentlichte Regeln

Der RFC-Index führt für RFC 8252 keine formale Aktualisierung und keine Ablösung. Spätere RFCs setzen aber eigene Akzente:

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Vom Implicit Grant rät RFC 9700 nun für alle Clients ab (bedingtes SHOULD NOT). | SHOULD NOT | RFC 9700, 2.1.2 |
| PKCE-Unterstützung ist nun für alle Authorization Server vorgeschrieben, nicht nur für native Clients. | MUST | RFC 9700, 2.1.1 |
| Gegen Mix-up-Angriffe nennt RFC 9700 vorrangig den Parameter iss (RFC 9207); eigene Redirect URIs sind dort eine Ausweichlösung. | SHOULD | RFC 9700, 2.1 |
| RFC 9700 formuliert die Port-Ausnahme für „localhost redirection URIs“, obwohl RFC 8252 die Loopback-IP statt `localhost` empfiehlt. | Beschreibung | RFC 9700, 2.1 |

## RFC 7009

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Der Widerruf erlaubt es einem Client, seine Token zum Beispiel beim Logout ungültig zu machen. | Beschreibung | 1 |
| Umsetzungen unterstützen den Widerruf von Refresh Token. | MUST | 2 |
| Umsetzungen unterstützen den Widerruf von Access Token. | SHOULD | 2 |
| Der Client sendet dafür einen HTTP POST an den Revocation-Endpunkt; Confidential Clients weisen sich dabei aus. | Beschreibung | 2, 2.1 |
| Der Endpunkt ist nur über HTTPS erreichbar, und der Client prüft das. | MUST | 2 |
| Wird ein Refresh Token widerrufen, macht der Authorization Server auch die Access Token aus derselben Freigabe ungültig, sofern er deren Widerruf unterstützt. | SHOULD | 2.1 |
| Auch bei einem bereits ungültigen Token antwortet der Server mit HTTP 200. | Beschreibung | 2.2 |
| Prüft der Resource Server in sich geschlossene Access Token ohne Rückfrage, braucht ein sofortiger Widerruf eine zusätzliche Abstimmung; kurze Laufzeiten begrenzen die Restzeit. | Beschreibung | 3 |

## Cookies-Entwurf

Der Entwurf soll RFC 6265 ablösen, ist aber am Prüfdatum noch kein RFC.

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Ein Cookie mit Secure wird nur über sichere Kanäle gesendet. | Beschreibung | 4.1.2.5 |
| HttpOnly verbirgt das Cookie vor Nicht-HTTP-Schnittstellen wie Skripten. | Beschreibung | 4.1.2.6 |
| Strict sendet das Cookie nur bei Same-Site-Anfragen, Lax zusätzlich bei Cross-Site-Navigationen auf oberster Ebene mit sicherer Methode, None immer. | Beschreibung | 4.1.2.7, 5.6.7.1 |
| Server verwenden die Namenspräfixe, um mit möglichst vielen Browsern kompatibel zu sein. | SHOULD | 4.1.3 |
| `__Secure-` bedeutet: Das Cookie wurde mit Secure gesetzt. | Beschreibung | 4.1.3.1 |
| `__Host-` bedeutet: Secure, Path=/ und kein Domain-Attribut. | Beschreibung | 4.1.3.2 |
| Die Präfixe `__Http-` und `__Host-Http-` kommen in diesem Entwurf nicht vor. | Beschreibung | 4.1.3 |
| Lax allein ist keine robuste Abwehr gegen CSRF. | Beschreibung | 5.6.7.1 |
| Entwickler werden nachdrücklich angehalten, zusätzlich serverseitige Abwehr (z. B. CSRF-Token) einzusetzen. | Beschreibung | 8.8.1 |

## Layered Cookies

Nur in diesem abgelaufenen Entwurf sind die von RFC 10017 als Beispiel genannten HTTP-Präfixe beschrieben.

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| `__Http-` bedeutet: Das Cookie wurde mit Secure und HttpOnly gesetzt. | Beschreibung | 4.1.3.3 |
| `__Host-Http-` bedeutet: Secure, HttpOnly, Path=/ und kein Domain-Attribut. | Beschreibung | 4.1.3.4 |

## OWASP Session

Die Kleinschreibung „must“ und „should“ ist hier der Wortlaut des Cheat Sheets, kein Schlüsselwort nach IETF-Art.

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Session-IDs haben mindestens 64 Bit Entropie. | must | Session ID Entropy |
| Das Attribut Secure ist zwingend. | mandatory | Secure Attribute |
| Das Attribut HttpOnly ist zwingend; es verhindert nicht, dass Schadcode Anfragen mit dem Cookie auslöst. | mandatory | HttpOnly Attribute |
| Session-Cookies setzen ausdrücklich SameSite=Strict (bevorzugt) oder Lax; SameSite ersetzt kein CSRF-Token. | must | SameSite Attribute |
| Für Session-IDs wird das Präfix `__Host-` empfohlen. | Recommended | Cookie Name Prefixes |
| Domain wird nicht gesetzt; Path wird möglichst eng gesetzt (RFC 10017 verlangt für das BFF dagegen `/`). | recommended | Domain and Path Attributes |
| Die Session-ID wird nach jeder Änderung der Berechtigungsstufe, etwa dem Login, erneuert. | must | Renew the Session ID After Any Privilege Level Change |
| Jede Session hat eine Ablaufzeit bei Inaktivität und eine absolute Ablaufzeit, beide serverseitig durchgesetzt. | should / must | Idle Timeout, Absolute Timeout |
| Beim Logout wird die Session mindestens serverseitig ungültig gemacht. | must | Logout Button |
| Token, Session-IDs und Zugangsdaten werden nicht in localStorage oder sessionStorage gespeichert. | Do not | The localStorage API |

## OWASP CSRF

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Cross-Site Scripting kann jede CSRF-Abwehr aushebeln. | Beschreibung | Introduction |
| Zustandsändernde Vorgänge werden nicht über GET ausgeführt. | Do not | Introduction |
| Das Double-Submit-Cookie wird in der signierten, an die Session gebundenen Form verwendet. | RECOMMENDED | Signed Double-Submit Cookie |
| Die naive Form des Double-Submit-Cookies gilt als abgeraten. | DISCOURAGED | Naive Double-Submit Cookie Pattern |
| Für APIs ist ein eigener Request-Header eine gut geeignete Abwehr; er stützt sich auf den CORS-Preflight und setzt eine enge Liste erlaubter Origins voraus. | Beschreibung | Employing Custom Request Headers for AJAX/API |
| SameSite gilt je registrierbarer Domain, nicht je Origin; Nachbar-Subdomains sind „same-site“. | Beschreibung | Limitations of SameSite |
| Sind nicht alle dort genannten Bedingungen erfüllt, ist SameSite nur Zusatzschutz und wird mit CSRF-Token oder Double-Submit kombiniert. | should | When SameSite May Be Sufficient On Its Own |

## OWASP XSS

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Keine einzelne Technik löst XSS; nötig ist eine Kombination von Abwehrmaßnahmen. | Beschreibung | Introduction |
| Jede Stelle, an der nicht vertrauenswürdige Daten in eine Seite gelangen, braucht Schutz, etwa kontextabhängiges Output Encoding. | Beschreibung | XSS Defense Philosophy |
| Für vom Nutzer verfasstes HTML wird ein gepflegter Sanitizer wie DOMPurify empfohlen. | recommends | HTML Sanitization |
| CSP ist eine zusätzliche Schutzschicht und nicht die primäre Abwehr. | should not | Other Controls |

## OWASP CSP

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| CSP ist eine zusätzliche Schutzschicht (Defense in Depth). | Beschreibung | Introduction |
| Gängige gute Praxis ist eine „Strict CSP“ auf Basis von Nonces oder Hashes. | Beschreibung | CSP Types, Strict CSP |
| `frame-ancestors` hat den Header X-Frame-Options abgelöst. | Beschreibung | Defense against framing attacks |

## OWASP SSRF

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Sind die Ziele bekannt und vertrauenswürdig, ist eine Allowlist der passende Ansatz. | Beschreibung | Case 1 |
| Der HTTP-Client folgt keinen Weiterleitungen, damit die Prüfung nicht umgangen wird. | Disable | Case 1, Application layer |
| Eine Allowlist von Domainnamen allein verhindert kein DNS Rebinding. | Beschreibung | Case 1, Domain name |
| Zusätzlich begrenzt eine Firewall auf Netzwerkebene die erreichbaren Ziele. | Beschreibung | Case 1, Network layer |

## MASVS

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Die App speichert sensible Daten sicher. | Control (Anforderung des Standards) | MASVS-STORAGE-1 |
| Die App verhindert das ungewollte Abfließen sensibler Daten, etwa über Backups oder Logs. | Control (Anforderung des Standards) | MASVS-STORAGE-2 |
| Die App nutzt sichere Authentisierungs- und Autorisierungsprotokolle und folgt deren Best Practices. | Control (Anforderung des Standards) | MASVS-AUTH-1 |

## Apple Keychain

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Die Keychain ist eine verschlüsselte Datenbank für kleine Geheimnisse der Nutzer. | Beschreibung | Keychain services, Übersicht |
| Standardmäßig ist ein Eintrag nur bei entsperrtem Gerät zugänglich. | Beschreibung | Restricting keychain item accessibility |
| Es wird geraten, immer die strengste zur App passende Zugriffsoption zu wählen. | Beschreibung | Restricting keychain item accessibility |

## Android Keystore

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Der Keystore speichert kryptografische Schlüssel so, dass sie schwer vom Gerät zu extrahieren sind. | Beschreibung | Einleitung |
| Schlüsselmaterial gelangt nie in den App-Prozess; ein kompromittierter Prozess kann die Schlüssel aber eventuell benutzen. | Beschreibung | Extraction prevention |
| Schlüssel können an sichere Hardware (TEE oder Secure Element) gebunden werden, sofern das Gerät dies unterstützt. | Beschreibung | Extraction prevention |

## Curity Pattern

„Token Handler“ bezeichnet bei Curity ein eigenes Architekturmuster.

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Das Token Handler Pattern versteht sich als Weiterentwicklung des Backend-for-Frontend-Musters, die Web- und API-Belange trennt. | Beschreibung | The Token Handler Pattern |
| Ein OAuth Agent spricht als Confidential Client mit dem Authorization Server und stellt HttpOnly-Cookies aus. | Beschreibung | OAuth Agent |
| Ein OAuth Proxy, typischerweise als Plugin im API Gateway, tauscht das Cookie gegen das Access Token. | Beschreibung | OAuth Proxy |
| Die Komponenten können zustandsbehaftet oder zustandslos (verschlüsselte Token im Cookie) sein. | Beschreibung | Stateful or stateless |
| Das Muster wehrt nicht alle Angriffe ab: Ein Angreifer kann die Session benutzen, aber nicht stehlen, um sie offline zu nutzen. | Beschreibung | Schlussteil |

## Curity Design

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Der OAuth Agent bietet Endpunkte für Session, Login, Refresh und Logout. | Beschreibung | OAuth Agent |
| Die Cookies sind HttpOnly, Secure, SameSite=Strict, Path=/ und gelten für die exakte Domain des Token Handlers. | Beschreibung | OAuth Agent |
| Gegen CSRF dienen SameSite=Strict, CORS auf die genaue Origin und ein fester, verpflichtender Request-Header. | Beschreibung | Cross Site Request Forgery Protections |

## OIDC RP-Logout

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Die Anwendung (Relying Party) fordert den Logout beim OpenID Provider an, indem sie den Browser an dessen Logout-Endpunkt weiterleitet. | Beschreibung | 2 |
| Der Parameter id_token_hint wird mitgesendet. | RECOMMENDED | 2 |
| Der Provider fragt den Nutzer, ob er auch dort abgemeldet werden soll. | SHOULD | 2 |
| Ohne oder bei unpassendem id_token_hint muss der Provider diese Frage stellen. | MUST | 2 |
| Der Provider leitet nicht zurück, wenn post_logout_redirect_uri nicht exakt einer registrierten URI entspricht. | MUST NOT | 3 |

## OIDC Back-Channel

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Der OpenID Provider meldet den Logout per HTTP POST mit einem Logout Token direkt an die Anwendung, ohne Umweg über den Browser. | Beschreibung | 2.5 |
| Das Logout Token ist signiert; der Algorithmus none ist verboten. | MUST / MUST NOT | 2.4, 2.6 |
| Es enthält sub oder sid oder beides und keine nonce. | MUST / MUST NOT | 2.4 |
| Die Anwendung prüft das Logout Token vor dem Abmelden. | MUST | 2.6 |
| Refresh Token der beendeten Session ohne offline_access werden widerrufen. | SHOULD | 2.7 |
| Refresh Token mit offline_access werden normalerweise nicht widerrufen. | SHOULD NOT | 2.7 |
| Bei erfolgreichem Logout antwortet die Anwendung mit HTTP 200. | MUST | 2.8 |

## OWASP Top 10 A03

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| Versionen aller direkten und transitiven Abhängigkeiten werden nachverfolgt und eine SBOM zentral gepflegt. | should | How to prevent |
| Komponenten werden nur aus offiziellen Quellen über sichere Verbindungen bezogen; signierte Pakete werden bevorzugt. | should | How to prevent |
| Nicht genutzte Abhängigkeiten werden entfernt. | should | How to prevent |

## SLSA

| Aussage | Verbindlichkeit | Abschnitt |
|---|---|---|
| SLSA ist ein schrittweise einführbarer Satz von Richtlinien zur Sicherheit der Software-Lieferkette. | Beschreibung | What is SLSA |
