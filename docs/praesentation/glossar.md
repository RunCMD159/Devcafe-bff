# Glossar

Die wichtigsten Fachbegriffe der Präsentation in alphabetischer Reihenfolge, kurz erklärt.

| Begriff | Bedeutung |
|---|---|
| Access Token | Digitaler Ausweis, mit dem eine Anwendung auf eine Schnittstelle (API) zugreift. Er gilt nur begrenzte Zeit. |
| Authorization Code | Einmalig nutzbarer Zwischenschein, den die Anwendung nach dem Login erhält. Sie tauscht ihn beim Authorization Server gegen Token. |
| Authorization Server (Identity Server) | Der zentrale Dienst, bei dem man sich anmeldet und der die Token ausstellt. |
| BFF (Backend for Frontend) | Backend für genau ein Frontend. Es nutzt den Token Handler und ergänzt Routing und frontendspezifische APIs. |
| Confidential Client | Anwendung, die ein Geheimnis sicher aufbewahren und sich damit beim Authorization Server ausweisen kann, etwa ein Serverdienst. |
| CORS | Browserregel, die festlegt, welche fremden Webadressen eine Schnittstelle ansprechen und die Antwort lesen dürfen. |
| CSP (Content Security Policy) | Vorgabe des Servers an den Browser, welche Inhalte und Skripte eine Seite laden und ausführen darf. Sie ist ein zusätzlicher Schutz gegen XSS. |
| CSRF (Cross-Site Request Forgery) | Angriff, bei dem eine fremde Seite den Browser dazu bringt, im Namen des angemeldeten Nutzers eine Aktion auszulösen. |
| HttpOnly | Kennzeichen eines Cookies, das verhindert, dass Skripte auf der Seite den Inhalt lesen. |
| ID Token | Bestätigung des Authorization Servers, wer sich angemeldet hat. Sie ist für die Anwendung bestimmt, nicht für den Zugriff auf Schnittstellen. |
| Lockfile | Datei, die die genau verwendeten Versionen aller Fremdbausteine festhält, damit jeder Bau dieselben nutzt. |
| OAuth 2.0 | Verbreiteter Standard, mit dem eine Anwendung begrenzten Zugriff auf Daten erhält, ohne das Passwort des Nutzers zu kennen. |
| OpenID Connect | Erweiterung von OAuth 2.0 für die Anmeldung: Die Anwendung erfährt verlässlich, wer der Nutzer ist. |
| PKCE | Zusatzschutz beim Login: Nur wer den Vorgang begonnen hat, kann den Authorization Code einlösen. |
| Public Client | Anwendung, die kein Geheimnis sicher aufbewahren kann, etwa Code im Browser oder eine App auf dem Handy. |
| Redirect URI | Vorab registrierte Adresse, an die der Authorization Server nach dem Login zurückleitet. |
| Refresh Token | Länger gültiger Schein, mit dem eine Anwendung neue Access Token holt, ohne dass man sich erneut anmeldet. |
| Refresh Token Rotation | Bei jeder Erneuerung wird ein neues Refresh Token ausgegeben und das alte ungültig. So fällt eine doppelte Nutzung auf. |
| Resource Server | Der Dienst, der die geschützten Daten oder Funktionen bereitstellt und dafür ein gültiges Access Token verlangt. |
| Reverse Proxy (Gateway) | Vorgeschalteter Server, der Anfragen annimmt und an dahinterliegende Dienste weiterleitet. |
| SameSite | Kennzeichen eines Cookies, das steuert, ob der Browser es auch bei Anfragen von fremden Seiten mitschickt. |
| Same-Site / Same-Origin | Same-Origin bedeutet gleiches Protokoll, gleicher Rechnername und gleicher Port. Same-Site ist großzügiger: Auch verschiedene Subdomains derselben Domain zählen dazu. |
| SBOM (Software Bill of Materials) | Stückliste einer Software mit allen enthaltenen Bausteinen und deren Versionen. |
| Secure | Kennzeichen eines Cookies, das die Übertragung nur über verschlüsselte Verbindungen erlaubt. |
| Sender-Constrained Token (DPoP) | Token, das an den rechtmäßigen Besitzer gebunden ist und allein gestohlen nutzlos ist. DPoP ist ein Verfahren dafür, bei dem die Anwendung den Besitz eines Schlüssels nachweist. |
| Session-Cookie | Kleines Datenstück im Browser, das eine angemeldete Sitzung wiedererkennbar macht. Der Browser schickt es automatisch mit. |
| SSRF (Server-Side Request Forgery) | Angriff, bei dem ein Server dazu gebracht wird, Anfragen an ungewollte Ziele zu senden. |
| state | Zufallswert, den die Anwendung beim Login mitgibt und bei der Rückkehr prüft, damit keine fremde Antwort untergeschoben wird. |
| Token Handler | Baustein, der Login, Token-Ablage, Refresh und Session-Cookies übernimmt. Der Hersteller Curity nennt „Token Handler“ außerdem ein eigenes Architekturmuster. |
| Token-Mediating Backend | Backend, das die Anmeldung übernimmt, dem Browser aber das Access Token aushändigt. Die Anwendung ruft die Schnittstellen dann direkt auf. |
| WebView | In eine App eingebettetes Browserfenster, das die App beobachten und steuern kann. Für den Login darf es nicht verwendet werden. |
| XSS (Cross-Site Scripting) | Angriff, bei dem fremder Programmcode in eine Webseite eingeschleust und im Browser des Nutzers ausgeführt wird. |
