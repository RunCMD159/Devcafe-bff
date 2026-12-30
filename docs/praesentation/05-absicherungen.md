# Absicherungen

Das BFF hält die Token vom Browser fern. Damit das trägt, braucht es weitere Maßnahmen.

## Checkliste

| Maßnahme | Konkret | Abgewehrte Bedrohung | Quelle |
|---|---|---|---|
| Cookie-Attribute | `Secure`, `HttpOnly`, `SameSite=Strict`, `Path=/`, ohne `Domain` | Mitlesen, Auslesen per Skript, CSRF, Versand an Subdomains | [RFC 10017, 6.1.3.2](quellen.md#rfc-10017) |
| CSRF-Schutz | `SameSite=Strict` und Pflicht-Header `X-CSRF: 1` | Fremde Seiten lösen Aktionen mit dem Cookie aus | [RFC 10017, 6.1.3.3](quellen.md#rfc-10017) |
| Content Security Policy | Strict CSP mit Nonces oder Hashes, als zusätzliche Schicht | Ausführung von Schadcode (XSS) | [OWASP CSP, Strict CSP](quellen.md#owasp-csp) |
| Session-Ablauf | Limit bei Inaktivität und absolutes Limit, serverseitig geprüft | Missbrauch einer offenen oder gestohlenen Session | [OWASP Session, Idle und Absolute Timeout](quellen.md#owasp-session) |
| Logout | Session im BFF ungültig machen, Token widerrufen | Session bleibt nach dem Abmelden nutzbar | [OWASP Session, Logout Button](quellen.md#owasp-session), [RFC 7009, 2](quellen.md#rfc-7009) |
| Logout beim Authorization Server | Browser an dessen Logout-Endpunkt weiterleiten | Unbemerkte Neuanmeldung über die dortige Sitzung | [OIDC RP-Logout, 2](quellen.md#oidc-rp-logout) |
| Erlaubte Ziel-APIs | Allowlist für Hosts und Pfade, keinen Weiterleitungen folgen | SSRF, Token fließen an fremde Hosts ab | [RFC 10017, 6.1.3.6](quellen.md#rfc-10017), [OWASP SSRF, Case 1](quellen.md#owasp-ssrf) |

CSP ist nicht die primäre Abwehr gegen XSS ([OWASP XSS, Other Controls](quellen.md#owasp-xss)).

## CSRF: Warum SameSite nicht immer reicht

`SameSite=Strict` genügt nur, wenn keine andere Anwendung „same-site“ mit dem BFF ist, also dieselbe registrierte Domain (eTLD+1) nutzt ([RFC 10017, 6.1.3.3.1](quellen.md#rfc-10017)).

- **Nachbar-Subdomain:** Eine Anwendung unter `*.example.com` ist same-site mit `app.example.com`. Der Browser sendet das Cookie mit.
- **Übernommene Subdomain:** Wer sie kontrolliert, stellt Anfragen mit diesem Cookie.
- **`SameSite=Lax`:** Das Cookie geht auch mit, wenn eine fremde Site per GET auf die Seite navigiert. Lax allein ist keine robuste Abwehr ([Cookies-Entwurf, 5.6.7.1](quellen.md#cookies-entwurf)). GET darf deshalb nichts ändern ([OWASP CSRF, Introduction](quellen.md#owasp-csrf)).

Der eigene Header `X-CSRF: 1` schließt diese Lücke:

1. Ein fremdes HTML-Formular kann den Header nicht setzen.
2. Ein fremdes Skript kann ihn nur nach einer Vorabfrage des Browsers senden (CORS-Preflight).
3. Das BFF erlaubt fremde Origins dort nicht. Der Browser sendet die eigentliche Anfrage nicht.

Einfache Anfragen wie GET oder Formular-POST kommen ohne Preflight an. Deshalb muss das BFF bei diesem Verfahren den Header in jeder eingehenden Anfrage prüfen ([RFC 10017, 6.1.3.3.2](quellen.md#rfc-10017)). Die CORS-Liste der erlaubten Origins bleibt eng ([OWASP CSRF, Employing Custom Request Headers](quellen.md#owasp-csrf)).

Seitennavigationen wie `/bff/login` und `/bff/callback` können keinen eigenen Header tragen. Der Header gilt deshalb für Aufrufe aus dem Frontend-Code. Den Callback muss das BFF anders gegen CSRF schützen, etwa mit PKCE oder `state` ([RFC 9700, 2.1](quellen.md#rfc-9700)).

## Beispiel

```http
# Antwort nach dem Login.
# HttpOnly: Schadcode im Browser soll das Cookie nicht lesen können.
HTTP/1.1 303 See Other
Set-Cookie: __Host-session=beispielwert; Path=/; Secure; HttpOnly; SameSite=Strict
Location: /

# Späterer API-Aufruf.
# X-CSRF: Fremde Origins brauchen dafür einen Preflight, den das BFF ablehnt.
# SameSite allein würde eine Nachbar-Subdomain nicht aufhalten.
POST /api/bestellungen HTTP/1.1
Host: app.example.com
Cookie: __Host-session=beispielwert
X-CSRF: 1
```

## Verbleibendes Risiko

**Schadcode im Browser kann weiterhin Anfragen über den Browser an das BFF senden** ([RFC 10017, 5.1.4 und 6.1.4](quellen.md#rfc-10017)). Das BFF verhindert Token-Diebstahl im Browser, aber nicht diese Anfragen im Namen des Nutzers. Cookie-Attribute und CSRF-Header verhindern das nicht.

Dagegen hilft, die Ausführung von Schadcode zu verhindern ([RFC 10017, 6.1.4.1](quellen.md#rfc-10017)):

- Output Encoding: Fremde Daten werden als Text ausgegeben, nicht als Code ([OWASP XSS, Defense Philosophy](quellen.md#owasp-xss)).
- CSP als zusätzliche Schicht.

Rate Limiting und Anomalieerkennung im BFF können Missbrauch zusätzlich begrenzen oder sichtbar machen ([RFC 10017, 6.1.4.1](quellen.md#rfc-10017)).

## Supply Chain und Tests

Das BFF verwaltet die Token und leitet die API-Aufrufe weiter. Eine manipulierte Abhängigkeit im BFF hätte darauf Zugriff. Im Frontend wäre sie Schadcode im Browser. Deshalb zählt der Schutz der Supply Chain, also der Software-Lieferkette ([OWASP Top 10 A03](quellen.md#owasp-top-10-a03), [SLSA](quellen.md#slsa)).

Tests sichern die Schutzmaßnahmen ab: Ein falsches Cookie-Attribut oder eine zu weite Allowlist fällt im normalen Betrieb oft nicht auf.

Die geplanten Demoprojekte werden beides zeigen.

## Vertiefung: Cookie-Präfixe

Ein Präfix im Namen lässt den Browser Bedingungen prüfen. `__Host-` verlangt `Secure`, `Path=/` und kein `Domain`-Attribut ([Cookies-Entwurf, 4.1.3.2](quellen.md#cookies-entwurf)). Der Cookies-Entwurf ist noch kein RFC.

Beim BFF sollte der Cookie-Name mit einem Präfix beginnen, das das Setzen per HTTP anzeigt, zum Beispiel `__Host-Http-` ([RFC 10017, 6.1.3.2](quellen.md#rfc-10017)). Dieses Beispiel beschreibt aber nur ein [abgelaufener Entwurf](quellen.md#layered-cookies). Die Beispiele hier nutzen deshalb `__Host-`.

## Vertiefung: Back-Channel Logout

Endet die Sitzung beim Authorization Server, kann er das BFF direkt benachrichtigen. Er sendet ein signiertes Logout Token per POST, ohne Umweg über den Browser ([OIDC Back-Channel, 2.5](quellen.md#oidc-back-channel)).

- Das BFF muss das Token vor dem Abmelden prüfen ([OIDC Back-Channel, 2.6](quellen.md#oidc-back-channel)).
- Das Token nennt den Nutzer (`sub`), die Sitzung (`sid`) oder beides.
- Das BFF braucht dafür eine serverseitige Zuordnung zu seinen Sessions. Eine Session, die nur im Cookie liegt, erreicht dieser Aufruf nicht.
