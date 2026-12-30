# Login über ein Backend for Frontend

Testkapitel für den Export: ein realistischer Ablauf, eine breite Tabelle und ein Codeblock mit langer Zeile.

## Ablauf

```mermaid
sequenceDiagram
  accTitle: Login über ein BFF
  accDescr: Der Browser startet den Login am BFF. Das BFF tauscht den Code gegen Tokens, behält sie und gibt dem Browser nur ein Session-Cookie.
  autonumber
  actor U as Benutzer:in
  participant B as Browser (Angular)
  participant F as BFF mit Token Handler
  participant I as Identity Server
  U->>B: Klick auf „Anmelden“
  B->>F: GET /login
  Note over F: PKCE-Verifier und state erzeugen
  F-->>B: Weiterleitung zum Identity Server
  B->>I: Authorization Request mit code_challenge
  U->>I: Anmeldedaten eingeben
  I-->>B: Weiterleitung mit Authorization Code
  B->>F: GET /callback mit code und state
  F->>I: Code und PKCE-Verifier einlösen
  I-->>F: Access Token und Refresh Token
  Note over F: Tokens bleiben im BFF
  F-->>B: Session-Cookie (HttpOnly, Secure, SameSite)
```

Kernaussage: Der Browser erhält nie ein Token, sondern nur ein Session-Cookie.

## Vergleich

| Mechanismus | Token-Speicherort | Vorteil | Nachteil | Risiko bei Schadcode im Browser | Betriebsaufwand |
|---|---|---|---|---|---|
| OAuth-Client im Browser | Arbeitsspeicher oder Web Storage | Kein eigenes Backend nötig | Tokens sind für JavaScript erreichbar | Tokens können gestohlen und außerhalb verwendet werden | Gering |
| Backend for Frontend | Serverseitig im BFF | Keine Tokens im Browser | Zusätzliche Komponente im Betrieb | Anfragen über den Browser bleiben möglich | Mittel |

## Beispiel

```http
Set-Cookie: __Host-session=beispielwert-ohne-bedeutung; Path=/; Secure; HttpOnly; SameSite=Strict; Max-Age=1800; Priority=High
```
