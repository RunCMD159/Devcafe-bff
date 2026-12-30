# Vertiefung: Abläufe

Vier Abläufe eines BFF mit Beispielen. Die Zeilen „hat: …“ zeigen, wo Token und Cookies liegen.

Wir gehen von einer **serverseitigen Session** aus: Das Cookie enthält nur eine zufällige Session-ID, die Token liegen im BFF. Die Alternative ist eine clientseitige Session mit verschlüsselten Token im Cookie. RFC 10017 empfiehlt serverseitige Sessions nur für kleine Installationen ([RFC 10017, 6.1.2.3](quellen.md#rfc-10017)).

## Login

```mermaid
sequenceDiagram
  accTitle: Login über das BFF
  accDescr: Der Browser startet den Login am BFF und meldet sich beim Authorization Server an. Das BFF löst den Code ein, behält die Token und gibt dem Browser ein neues Session-Cookie.
  participant B as Browser
  participant F as BFF mit Token Handler
  participant A as Authorization Server
  B->>F: GET /bff/login
  Note over F: hat: state, PKCE-Verifier
  F-->>B: Weiterleitung und Login-Cookie
  B->>A: Anfrage mit state, code_challenge
  Note over B,A: Anmeldung beim Authorization Server
  A-->>B: Weiterleitung mit code, state
  B->>F: GET /bff/callback
  Note over F: state prüfen
  F->>A: code, Verifier, Client-Nachweis
  A-->>F: Token
  Note over F: hat: Access, Refresh, ID Token
  F-->>B: neues Session-Cookie
  Note over B: hat: nur<br/>Session-Cookie
```

**Kernaussage:** Das BFF löst den Code ein. Der Browser erhält nur ein Session-Cookie.

- Das BFF ist Confidential Client und muss sich beim Authorization Server authentisieren ([RFC 10017, 6.1.3.1](quellen.md#rfc-10017)). Dafür sind asymmetrische Verfahren wie `private_key_jwt` oder mTLS empfohlen ([RFC 9700, 2.5](quellen.md#rfc-9700)).
- PKCE ist auch für Confidential Clients empfohlen, als Methode sollte S256 dienen ([RFC 9700, 2.1.1](quellen.md#rfc-9700)).
- `state` bindet die Antwort an den Browser, der den Login begonnen hat.
- Nach dem Login vergibt das BFF eine neue Session-ID. OWASP verlangt das nach jedem Wechsel der Berechtigungsstufe („must“, [OWASP Session, Renew the Session ID After Any Privilege Level Change](quellen.md#owasp-session)).

### Weiterleitung zum Authorization Server

```http
HTTP/1.1 302 Found
# Ein Parameter je Zeile nur zur Lesbarkeit.
# Grund für state und code_challenge: Eine fremde oder abgefangene Antwort
# lässt sich so nicht einlösen. Der Verifier bleibt im BFF.
Location: https://login.example.com/authorize?response_type=code
  &client_id=bestell-bff
  &redirect_uri=https://app.example.com/bff/callback
  &scope=openid
  &state=beispiel-state
  &code_challenge=beispiel-challenge
  &code_challenge_method=S256
Set-Cookie: __Host-login=wert-1; Path=/; Secure; HttpOnly; SameSite=Strict
```

### Antwort nach dem Callback

```http
HTTP/1.1 303 See Other
Location: /
# Neuer Wert: Eine vor dem Login untergeschobene Session-ID wird wertlos.
# HttpOnly: Skripte können den Wert nicht lesen und nicht stehlen.
Set-Cookie: __Host-session=wert-2; Path=/; Secure; HttpOnly; SameSite=Strict
# Das Login-Cookie hat seinen Zweck erfüllt und wird gelöscht.
Set-Cookie: __Host-login=; Max-Age=0; Path=/; Secure; HttpOnly
```

`app.example.com` und `login.example.com` sind same-site, deshalb kommt das Login-Cookie beim Callback an. Liegt der Authorization Server auf einer anderen Site, sendet der Browser ein `Strict`-Cookie dort nicht mit ([Cookies-Entwurf, 5.6.7.1](quellen.md#cookies-entwurf)). Das Login-Cookie braucht dann `Lax`.

## API-Aufruf

```mermaid
sequenceDiagram
  accTitle: API-Aufruf über das BFF
  accDescr: Der Browser sendet Session-Cookie und Header X-CSRF an das BFF. Das BFF prüft Session, Header und Ziel und ruft die API mit dem Access Token auf, ohne das Cookie weiterzugeben.
  participant B as Browser
  participant F as BFF mit Token Handler
  participant R as API
  Note over B: hat: Session-Cookie
  Note over F: hat: Access Token, Refresh Token
  B->>F: Anfrage mit Cookie, X-CSRF: 1
  Note over F: Session, Header, Ziel prüfen
  F->>R: Anfrage mit Access Token
  Note over R: erhält kein Cookie
  R-->>F: Daten
  F-->>B: Daten
```

**Kernaussage:** Das BFF tauscht das Cookie gegen das Access Token. Die API sieht das Cookie nie.

### Aufruf im Browser

```ts
const antwort = await fetch('/api/bestellungen', {
  // Grund: Gegen CSRF. Eine fremde Seite darf diesen Header nur nach einem
  // CORS-Preflight senden, und den lehnt das BFF ab.
  // Das Cookie hängt der Browser selbst an.
  headers: { 'X-CSRF': '1' },
});
// Session abgelaufen: neu anmelden.
// Im Browser gibt es kein Token zum Erneuern.
if (antwort.status === 401) window.location.assign('/bff/login');
```

Nutzt das BFF diesen Weg, muss es den Header in jeder eingehenden Anfrage prüfen ([RFC 10017, 6.1.3.3.2](quellen.md#rfc-10017)). Seitennavigationen wie der Callback können keinen eigenen Header tragen und brauchen einen anderen Schutz (siehe [Kapitel 5](05-absicherungen.md#csrf-warum-samesite-nicht-immer-reicht)). Der Schutz setzt eine enge CORS-Freigabe voraus ([OWASP CSRF, Employing Custom Request Headers](quellen.md#owasp-csrf)).

### Prüfung im BFF

```java
// Pseudocode
Session session = sessions.finde(anfrage.cookie("__Host-session"));
if (session == null) return status(401);

// Grund: Das Cookie allein beweist nicht, dass die eigene Anwendung anfragt.
if (!"1".equals(anfrage.header("X-CSRF"))) return status(403);

// Grund: Nur feste Ziele, sonst ginge das Access Token an fremde Hosts.
URI ziel = ALLOWLIST.get(anfrage.methode() + " " + anfrage.pfad());
if (ziel == null) return status(404);

// Grund: Neue Anfrage statt Kopie, damit das Cookie nicht zur API gelangt.
return httpOhneRedirects.sende(anfrage.methode(), ziel, anfrage.body(),
    bearer(tokens.gueltigesAccessToken(session)));
```

Das BFF muss den Zielhost vor dem Weiterleiten prüfen ([RFC 10017, 6.1.3.6](quellen.md#rfc-10017)). Folgt der HTTP-Client Weiterleitungen, lässt sich die Prüfung umgehen ([OWASP SSRF, Case 1](quellen.md#owasp-ssrf)).

## Token-Refresh

```mermaid
sequenceDiagram
  accTitle: Token-Refresh im BFF
  accDescr: Bei abgelaufenem Access Token holt das BFF mit dem Refresh Token neue Token. Ist das Refresh Token ungültig, beendet das BFF die Session und antwortet mit 401. Der Browser sieht dabei kein Token.
  participant B as Browser
  participant F as BFF mit Token Handler
  participant A as Authorization Server
  participant R as API
  Note over B: hat: Session-Cookie
  B->>F: API-Anfrage
  Note over F: Access Token abgelaufen
  F->>A: Refresh Token, Client-Nachweis
  alt Refresh Token gültig
    A-->>F: neue Token
    Note over F: hat: neue Token
    F->>R: Anfrage mit Access Token
    R-->>F: Daten
    F-->>B: Daten
  else Refresh Token ungültig
    A-->>F: Fehler
    Note over F: Session und Token löschen
    F-->>B: 401, Cookie löschen
  end
```

**Kernaussage:** Den Refresh erledigt das BFF allein. Der Browser merkt nichts, solange das Refresh Token gilt.

- Das BFF authentisiert sich auch beim Refresh als Client ([RFC 10017, 6.1.2.2](quellen.md#rfc-10017)).
- Liefert der Authorization Server ein neues Refresh Token, ersetzt das BFF das alte.
- Hinweis zur Umsetzung: Parallele Anfragen derselben Session teilen sich am besten einen Refresh.

## Logout

```mermaid
sequenceDiagram
  accTitle: Logout über das BFF
  accDescr: Das BFF beendet die lokale Session, widerruft das Refresh Token und nennt dem Browser die Logout-Adresse. Der Browser ruft sie auf und kehrt danach zur Anwendung zurück.
  participant B as Browser
  participant F as BFF mit Token Handler
  participant A as Authorization Server
  Note over B: hat: Session-Cookie
  Note over F: hat: Access, Refresh, ID Token
  B->>F: POST /bff/logout, X-CSRF: 1
  F->>A: Refresh Token widerrufen
  Note over F: Session und Token löschen
  F-->>B: Logout-Adresse, Cookie löschen
  Note over B: hat: kein Session-Cookie
  B->>A: Navigation mit id_token_hint
  A-->>B: Weiterleitung zur Anwendung
```

**Kernaussage:** Logout endet an zwei Stellen: beim BFF und beim Authorization Server.

- Beim Logout muss die Session mindestens serverseitig ungültig werden ([OWASP Session, Logout Button](quellen.md#owasp-session)).
- Bietet der Authorization Server Token Revocation an, muss er den Widerruf von Refresh Token unterstützen und sollte auch den von Access Token unterstützen ([RFC 7009, 2](quellen.md#rfc-7009)).
- Prüft die API Access Token ohne Rückfrage, können sie bis zum Ablauf weiter gelten. Kurze Laufzeiten begrenzen das ([RFC 7009, 3](quellen.md#rfc-7009)).
- Der Parameter `id_token_hint` ist beim Aufruf des Logout-Endpunkts empfohlen ([OIDC RP-Logout, 2](quellen.md#oidc-rp-logout)).
- Die Rückkehradresse `post_logout_redirect_uri` ist vorab registriert. Bei Abweichung leitet der Authorization Server nicht zurück.
- Der Authorization Server fragt eventuell nach, ob die Abmeldung auch dort gelten soll.

### Logout im Browser

Ein `fetch` kann die Seite nicht zum Authorization Server wechseln. Deshalb antwortet das BFF nicht mit einer Weiterleitung, sondern mit der Adresse. Der Browser navigiert dann selbst.

```ts
// POST mit eigenem Header: Eine fremde Seite soll niemanden abmelden können.
const antwort = await fetch('/bff/logout', {
  method: 'POST',
  headers: { 'X-CSRF': '1' },
});
if (antwort.ok) {
  // Antwort: { "logoutUrl": "https://login.example.com/logout?..." }
  const { logoutUrl } = await antwort.json();
  // Echte Navigation: So erhält der Authorization Server sein eigenes
  // Cookie und kann auch seine Sitzung beenden.
  window.location.assign(logoutUrl);
}
```

Die Logout-Adresse enthält das ID Token. Beim Logout sieht der Browser es also. Access und Refresh Token bleiben im BFF.

## Was offen bleibt

Das BFF hält Token vom Browser fern und verhindert so Token-Diebstahl im Browser. Schadcode im Browser kann aber weiterhin Anfragen über den Browser an das BFF senden. Er setzt den Header `X-CSRF` selbst, und der Browser hängt das Cookie an ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)).
