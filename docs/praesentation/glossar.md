# Glossar

Die wichtigsten Fachbegriffe der Präsentation in alphabetischer Reihenfolge, kurz erklärt.

| Begriff | Bedeutung |
|---|---|
| Access Token | Digitaler Schlüssel, mit dem eine Anwendung auf eine Schnittstelle (API) zugreift. Er gilt nur begrenzte Zeit. |
| Allowlist | Liste ausdrücklich erlaubter Ziele oder Werte. Alles, was nicht darauf steht, wird abgelehnt. |
| API | Schnittstelle, über die ein Programm Daten oder Funktionen eines anderen nutzt. |
| Authorization Code | Einmalig nutzbarer Zwischenschein, den die Anwendung nach dem Login erhält. Sie tauscht ihn beim Authorization Server gegen Token. |
| Authorization Code Grant | OAuth-Ablauf, bei dem die Anwendung nach dem Login zuerst einen Authorization Code erhält und ihn danach gegen Token tauscht. |
| Authorization Server (Identity Server) | Der zentrale Dienst, bei dem man sich anmeldet und der die Token ausstellt. |
| Back-Channel Logout | Der Authorization Server meldet eine Abmeldung direkt an den Server der Anwendung, ohne Umweg über den Browser. |
| Backend | Teil einer Anwendung, der auf einem Server läuft und für Nutzer unsichtbar ist. |
| Beanspruchte https-URI | Webadresse, die das Betriebssystem einer bestimmten App zuordnet, weil deren Anbieter die Domain nachweislich kontrolliert. Der Browser öffnet damit die App. |
| BFF (Backend for Frontend) | Backend für genau ein Frontend. Es nutzt den Token Handler und ergänzt Routing und frontendspezifische APIs. |
| Client-Secret | Geheimnis, mit dem sich eine Anwendung beim Authorization Server ausweist. Es gehört nur auf einen Server, nie in den Browser oder in eine App. |
| Confidential Client | Anwendung, die ein Geheimnis sicher aufbewahren und sich damit beim Authorization Server ausweisen kann, etwa ein Serverdienst. |
| Cookie-Präfix | Namensanfang eines Cookies wie `__Host-`, bei dem der Browser bestimmte Schutzbedingungen erzwingt. |
| CORS | Browserregel, die festlegt, welche fremden Webadressen eine Schnittstelle ansprechen und die Antwort lesen dürfen. |
| CSP (Content Security Policy) | Vorgabe des Servers an den Browser, welche Inhalte und Skripte eine Seite laden und ausführen darf. Sie ist ein zusätzlicher Schutz gegen XSS. |
| CSRF (Cross-Site Request Forgery) | Angriff, bei dem eine fremde Seite den Browser dazu bringt, im Namen des angemeldeten Nutzers eine Aktion auszulösen. |
| ELI5 | „Explain like I’m five“: eine bewusst einfache Erklärung ohne Vorwissen. |
| eTLD+1 | Registrierbare Domain: die öffentliche Endung plus ein Namensteil davor, etwa `example.com`. Sie entscheidet mit, was als Same-Site gilt. |
| Frontend | Teil einer Anwendung, den Nutzer sehen und bedienen, hier meist im Browser. |
| Header | Zusatzangabe in einer Anfrage oder Antwort. In dieser Präsentation dient der eigene Header `X-CSRF` der Abwehr von CSRF. |
| HttpOnly | Kennzeichen eines Cookies, das verhindert, dass Skripte auf der Seite den Inhalt lesen. |
| ID Token | Bestätigung des Authorization Servers, wer sich angemeldet hat. Sie ist für die Anwendung bestimmt, nicht für den Zugriff auf Schnittstellen. |
| ID Token Hint (id_token_hint) | Angabe beim Logout, mit der die Anwendung dem Authorization Server über das ID Token zeigt, um wessen Sitzung es geht. |
| Implicit Grant | Veralteter OAuth-Ablauf, bei dem das Access Token direkt mit der Weiterleitung in den Browser kommt. Alternative: Authorization Code Grant mit PKCE. |
| Keychain / Keystore | Sichere Speicher des Betriebssystems: Die Keychain (Apple) verwahrt kleine Geheimnisse, der Keystore (Android) verwahrt Schlüssel. |
| Lockfile | Datei, die die genau verwendeten Versionen aller Fremdbausteine festhält, damit jeder Bau dieselben nutzt. |
| Logout Token | Signierte Nachricht, mit der der Authorization Server beim Back-Channel Logout mitteilt, welcher Nutzer oder welche Sitzung abgemeldet ist. |
| Loopback | Netzwerkadresse, mit der ein Gerät sich selbst erreicht, etwa `127.0.0.1`. |
| Mix-up-Angriff | Angriff auf Anwendungen mit mehreren Authorization Servern: Die Anwendung wird verleitet, einen Code oder ein Token an den falschen Server zu senden. |
| mTLS | Verschlüsselte Verbindung, bei der sich beide Seiten mit einem Zertifikat ausweisen, nicht nur der Server. |
| Nachgelagerte API (Ziel-API) | Schnittstelle hinter dem BFF, die es mit dem Access Token aufruft. |
| Nonce | Zufallswert, der nur einmal verwendet wird. Bei CSP kennzeichnet er erlaubte Skripte, bei OpenID Connect bindet er das ID Token an den Login. |
| OAuth 2.0 | Verbreiteter Standard, mit dem eine Anwendung begrenzten Zugriff auf Daten erhält, ohne das Passwort des Nutzers zu kennen. |
| OAuth Agent / OAuth Proxy | Die zwei Bausteine im Token-Handler-Muster von Curity: Der Agent übernimmt den Login und stellt Cookies aus, der Proxy tauscht das Cookie gegen das Access Token. |
| OpenID Connect | Erweiterung von OAuth 2.0 für die Anmeldung: Die Anwendung erfährt verlässlich, wer der Nutzer ist. |
| Origin | Herkunft einer Seite aus Protokoll, Rechnername und Port. Der Browser trennt Seiten verschiedener Origins voneinander. |
| Output Encoding | Fremde Daten werden so ausgegeben, dass der Browser sie als Text behandelt und nicht als Code ausführt. |
| PKCE | Zusatzschutz beim Login: Nur wer den Vorgang begonnen hat, kann den Authorization Code einlösen. |
| Preflight | Vorabfrage des Browsers im Rahmen von CORS: Er fragt den Server, ob eine Anfrage von einer fremden Origin erlaubt ist, bevor er sie sendet. |
| Private-Use-URI-Schema | Eigenes Adressformat einer App, etwa `com.example.app:/`. Öffnet der Browser eine solche Adresse, startet die App. |
| private_key_jwt | Verfahren, mit dem sich eine Anwendung beim Authorization Server ausweist: Sie signiert eine kurze Nachricht mit ihrem privaten Schlüssel. |
| Public Client | Anwendung, die kein Geheimnis sicher aufbewahren kann, etwa Code im Browser oder eine App auf dem Handy. |
| Rate Limiting | Begrenzung, wie viele Anfragen in einer bestimmten Zeit angenommen werden. |
| Redirect URI | Vorab registrierte Adresse, an die der Authorization Server nach dem Login zurückleitet. |
| Refresh Token | Länger gültiger Schein, mit dem eine Anwendung neue Access Token holt, ohne dass man sich erneut anmeldet. |
| Refresh Token Rotation | Bei jeder Erneuerung wird ein neues Refresh Token ausgegeben und das alte ungültig. So fällt eine doppelte Nutzung auf. |
| Resource Owner Password Credentials Grant | Veralteter OAuth-Ablauf, bei dem die Anwendung das Passwort des Nutzers selbst entgegennimmt. Alternative: Authorization Code Grant mit PKCE. |
| Resource Server | Der Dienst, der die geschützten Daten oder Funktionen bereitstellt und dafür ein gültiges Access Token verlangt. |
| Reverse Proxy (Gateway) | Vorgeschalteter Server, der Anfragen annimmt und an dahinterliegende Dienste weiterleitet. |
| Routing | Weiterleiten einer Anfrage an die dafür zuständige API. |
| S256 | Methode bei PKCE: Die Anwendung schickt zuerst nur den SHA-256-Hash (`code_challenge`) und erst beim Einlösen den geheimen Ausgangswert (Verifier). |
| Same-Site / Same-Origin | Same-Origin bedeutet gleiches Protokoll, gleicher Rechnername und gleicher Port. Same-Site ist großzügiger: Auch verschiedene Subdomains derselben Domain zählen dazu. |
| SameSite | Kennzeichen eines Cookies, das steuert, ob der Browser es auch bei Anfragen von fremden Seiten mitschickt. |
| SBOM (Software Bill of Materials) | Stückliste einer Software mit allen enthaltenen Bausteinen und deren Versionen. |
| Secure | Kennzeichen eines Cookies, das die Übertragung nur über verschlüsselte Verbindungen erlaubt. |
| Sender-Constrained Token (DPoP) | Token, das an den rechtmäßigen Besitzer gebunden ist und allein gestohlen nutzlos ist. DPoP ist ein Verfahren dafür, bei dem die Anwendung den Besitz eines Schlüssels nachweist. |
| Session (server- oder clientseitig) | Angemeldete Sitzung. Serverseitig liegen ihre Daten auf dem Server und das Cookie enthält nur eine Kennung; clientseitig stehen die Daten selbst im Cookie. |
| Session-Cookie | Kleines Datenstück im Browser, das eine angemeldete Sitzung wiedererkennbar macht. Der Browser schickt es automatisch mit. |
| Session-ID | Zufällige Kennung im Session-Cookie, über die der Server die Session findet. |
| SLSA | Richtlinien, mit denen sich die Software-Lieferkette schrittweise absichern lässt. |
| SSRF (Server-Side Request Forgery) | Angriff, bei dem ein Server dazu gebracht wird, Anfragen an ungewollte Ziele zu senden. |
| state | Zufallswert, den die Anwendung beim Login mitgibt und bei der Rückkehr prüft, damit keine fremde Antwort untergeschoben wird. |
| Subdomain | Domain unterhalb einer anderen, etwa `app.example.com` unter `example.com`. |
| Supply Chain | Software-Lieferkette: alle fremden Bausteine und Werkzeuge, aus denen eine Anwendung entsteht. |
| Token | Digitaler Nachweis, den der Authorization Server ausstellt. In dieser Präsentation sind meist Access, Refresh oder ID Token gemeint. |
| Token Handler | Baustein, der Login, Token-Ablage, Refresh und Session-Cookies übernimmt. Der Hersteller Curity nennt „Token Handler“ außerdem ein eigenes Architekturmuster. |
| Token Injection | Angriff, bei dem einer Anwendung ein fremdes oder gestohlenes Token untergeschoben wird. |
| Token Revocation (Widerruf) | Die Anwendung meldet dem Authorization Server, dass ein Token nicht mehr gelten soll. |
| Token-Mediating Backend | Backend, das die Anmeldung übernimmt, dem Browser aber das Access Token aushändigt. Die Anwendung ruft die Schnittstellen dann direkt auf. |
| Web Storage / IndexedDB | Speicher im Browser (`localStorage`, `sessionStorage`, IndexedDB), auf den jedes Skript der Seite zugreifen kann. |
| WebView | In eine App eingebettetes Browserfenster, das die App beobachten und steuern kann. Für den Login darf es nicht verwendet werden. |
| XSS (Cross-Site Scripting) | Angriff, bei dem fremder Programmcode in eine Webseite eingeschleust und im Browser des Nutzers ausgeführt wird. |
