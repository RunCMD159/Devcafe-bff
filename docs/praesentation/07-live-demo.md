# Live-Demo

Sieben Schritte, zusammen etwa 10 Minuten. Sie zeigen, was der Browser beim BFF erhält, was nicht, und welches Risiko bleibt.

**Stand:** Die Demoprojekte gibt es noch nicht. Diese Seite legt fest, was sie zeigen sollen. Alle Ergebnisse sind erwartet, nicht gemessen.

| Schritt | Thema | Minuten |
|---|---|---|
| 1 | Login | 2 |
| 2 | Session-Cookie ansehen | 1 |
| 3 | Kein Token für JavaScript | 2 |
| 4 | API-Aufruf und CSRF-Header | 2 |
| 5 | Token-Refresh | 1 |
| 6 | Restrisiko Schadcode | 1 |
| 7 | Logout | 1 |

## Voraussetzungen

- Alles läuft lokal auf dem Vortragsrechner.
- Es gibt nur erfundene Benutzer und Daten.
- Ein vorbereiteter Browser ist abgemeldet. Die Entwicklerwerkzeuge sind offen, die Netzwerkansicht behält Einträge über Seitenwechsel.
- Die Konsole erlaubt das Einfügen, die Codezeilen liegen bereit.
- Das Log des BFF ist in einem zweiten Fenster sichtbar.

## Schritt 1: Login

- **Aktion:** Anwendung unter `app.example.com` öffnen, anmelden und die Netzwerkansicht zeigen.
- **Erwartetes Ergebnis:** `/bff/login` leitet zu `login.example.com` weiter. Nach der Anmeldung setzt die Antwort auf `/bff/callback` das Cookie `__Host-session`. Keine Antwort an den Browser enthält ein Access oder Refresh Token.
- **Aussage:** Das BFF löst den Code ein und behält die Token. Der Browser erhält ein Session-Cookie ([Ablauf Login](vertiefung-ablaeufe.md#login)).

## Schritt 2: Session-Cookie ansehen

- **Aktion:** In den Entwicklerwerkzeugen die Cookies öffnen (je nach Browser unter „Application“ oder „Storage“).
- **Erwartetes Ergebnis:** `__Host-session` trägt `HttpOnly`, `Secure`, `SameSite=Strict` und `Path=/`. Der Wert ist eine zufällige Session-ID, kein Token.
- **Aussage:** Im Browser liegt nur ein Verweis auf die Session. Die Token liegen im BFF.

## Schritt 3: Kein Token für JavaScript

Dieser Schritt ist Pflicht.

- **Aktion:** In der Konsole die Zeilen unten ausführen. Danach in der Netzwerkansicht die Antworten an die Anwendung öffnen.

```js
// HttpOnly: Der Browser gibt das Session-Cookie nicht an Skripte heraus.
document.cookie
// Grund: Diese Speicher kann jedes Skript der Seite lesen.
JSON.stringify({ local: { ...localStorage }, session: { ...sessionStorage } })
await indexedDB.databases()
```

- **Erwartetes Ergebnis:** `document.cookie` zeigt `__Host-session` nicht, obwohl die Entwicklerwerkzeuge das Cookie anzeigen. Die Speicher und IndexedDB sind leer. Weder Antworten noch Anfragen an die Anwendung enthalten ein Access oder Refresh Token.
- **Aussage:** JavaScript kann weder Access noch Refresh Token lesen. Das BFF verhindert so Token-Diebstahl im Browser.

## Schritt 4: API-Aufruf und CSRF-Header

- **Aktion:** In der Anwendung die Bestellungen laden. Dann in der Konsole dieser Seite ohne eigenen Header aufrufen:

```js
// Grund: Das Cookie geht automatisch mit, der Header X-CSRF fehlt absichtlich.
(await fetch('/api/bestellungen')).status
```

- **Erwartetes Ergebnis:** Die Anwendung erhält die Daten (200). Ihre Anfrage trägt Cookie und `X-CSRF: 1`, aber kein Token. Der Aufruf aus der Konsole endet mit 403.
- **Aussage:** Das Cookie allein reicht nicht. Eine fremde Seite dürfte den Header nur nach einem CORS-Preflight senden, und den lehnt das BFF ab ([Ablauf API-Aufruf](vertiefung-ablaeufe.md#api-aufruf)).

Das BFF prüft erst die Session (401), dann den Header (403), dann das Ziel (404).

## Schritt 5: Token-Refresh

- **Aktion:** Warten, bis das kurzlebige Access Token abgelaufen ist. Die Bestellungen erneut laden und das Log des BFF zeigen.
- **Erwartetes Ergebnis:** Die Daten kommen an (200). Das Log meldet die Erneuerung, ohne Tokenwerte. Der Browser zeigt nur den API-Aufruf, keine Anfrage an `login.example.com`.
- **Aussage:** Den Refresh erledigt das BFF allein ([Ablauf Token-Refresh](vertiefung-ablaeufe.md#token-refresh)).

## Schritt 6: Restrisiko Schadcode

- **Aktion:** Denselben Aufruf in der Konsole mit Header ausführen. Die Konsole steht hier für Schadcode in der Seite.

```js
// Grund für das Risiko: Skripte der eigenen Seite dürfen den Header selbst setzen.
const antwort = await fetch('/api/bestellungen', { headers: { 'X-CSRF': '1' } });
[antwort.status, await antwort.text()]
```

- **Erwartetes Ergebnis:** 200 und die Bestellungen. Ein Token braucht der Aufruf nicht.
- **Aussage:** Schadcode im Browser kann weiterhin Anfragen über den Browser an das BFF senden ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)). Gegen XSS selbst braucht es [weitere Maßnahmen](05-absicherungen.md#verbleibendes-risiko).

## Schritt 7: Logout

- **Aktion:** In der Anwendung abmelden. Danach den Aufruf aus Schritt 6 wiederholen.
- **Erwartetes Ergebnis:** `POST /bff/logout` löscht das Session-Cookie. Der Browser wechselt zu `login.example.com` und zurück. Der Aufruf endet jetzt mit 401.
- **Aussage:** Die Session ist im BFF beendet, die Abmeldung geht an den Authorization Server weiter ([Ablauf Logout](vertiefung-ablaeufe.md#logout)). Dabei läuft das ID Token als `id_token_hint` einmal durch den Browser, Access und Refresh Token nicht.

## Vorgaben für die Demoprojekte

Die Projekte stellen dafür bereit:

- Start aller Teile lokal, ohne Netzwerkverbindung
- `app.example.com` und `login.example.com` auf dem eigenen Rechner, per HTTPS mit lokal vertrautem Zertifikat
- Erfundene Benutzer und Bestellungen, vorab angelegt
- Anwendung mit Anmelden, Bestellungen laden und Abmelden, ohne Einträge im Browser-Speicher
- Kein automatischer neuer Login direkt nach dem Logout
- Statuscodes und Endpunkte wie in der [Vertiefung](vertiefung-ablaeufe.md)
- Einstellbare, kurze Laufzeit des Access Tokens; Session und Refresh Token gelten länger als die Demo
- Log-Eintrag je Refresh, ohne Token und Session-ID

## Wenn die Demo ausfällt

Für jeden Schritt ist ein Screenshot oder eine Aufzeichnung vorgesehen, offline nutzbar. Die Aussagen oben bleiben gleich. Die Bilder folgen, sobald die Demo existiert.

| Schritt | Ersatz zeigt |
|---|---|
| 1 | Netzwerkansicht des Logins |
| 2 | Cookie mit seinen Attributen |
| 3 | Konsole, Speicher und Antworten ohne Token |
| 4 | Aufrufe mit 200 und 403 |
| 5 | Log-Eintrag und API-Aufruf |
| 6 | Erfolgreicher Aufruf aus der Konsole |
| 7 | Logout und Aufruf mit 401 |

In den Bildern sind Session-ID, Authorization Code und ID Token unkenntlich.
