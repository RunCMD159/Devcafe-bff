# Token Handler

Der Token Handler ist der Baustein, der sich um Anmeldung und Token kümmert.
Er läuft auf dem Server. Der Browser bekommt statt der Token ein Session-Cookie.

## Aufgaben

| Aufgabe | Was der Token Handler tut |
|---|---|
| Login | Startet die Anmeldung beim Authorization Server und tauscht den Authorization Code gegen Token. |
| Token-Ablage | Verwahrt die Token und ordnet sie der Session zu. |
| Refresh | Holt mit dem Refresh Token neue Access Token. |
| Session-Cookies | Stellt das Session-Cookie aus und prüft es bei jeder Anfrage. |
| Logout | Beendet die Session und entfernt das Cookie. |

- Gegenüber dem Authorization Server muss er als Confidential Client mit eigenen Zugangsdaten auftreten ([RFC 10017, 6.1.3.1](quellen.md#rfc-10017)).
- Das Session-Cookie muss `Secure` und `HttpOnly` tragen und sollte `SameSite=Strict` setzen ([RFC 10017, 6.1.3.2](quellen.md#rfc-10017)).
- Weil der Browser das Cookie automatisch mitschickt, muss zusätzlich ein CSRF-Schutz her ([RFC 10017, 6.1.3.3](quellen.md#rfc-10017)). Mehr dazu in [Kapitel 5](05-absicherungen.md).

## Was der Browser erhält

| Daten | Im Browser? |
|---|---|
| Session-Cookie | Ja, für JavaScript nicht lesbar |
| Anzeigename über `/bff/user` | Möglich, wenn die Oberfläche ihn braucht |
| Access Token | Nicht lesbar: nie oder nur verschlüsselt im Cookie |
| Refresh Token | Nicht lesbar: nie oder nur verschlüsselt im Cookie |
| ID Token | Nicht lesbar: nie oder nur verschlüsselt im Cookie |
| Client-Geheimnis | Nein, es bleibt auf dem Server |

„Nicht lesbar für JavaScript“ heißt: Kein Skript der Seite kommt an den Inhalt.
Je nach Art der Session liegen die Token nur auf dem Server oder verschlüsselt im `HttpOnly`-Cookie.

## Gewinn und Grenze

Die Token bleiben vom Browser-Code fern. Schadcode im Browser kann sie deshalb nicht stehlen.

**Schadcode kann aber weiterhin Anfragen über den Browser an das BFF senden**, also an das Backend, in dem der Token Handler arbeitet ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)).
Ein BFF verhindert nicht, dass Schadcode ausgeführt wird.

## Einfach erklärt

### ELI5: Token Handler

Stell dir eine Person vor, die deinen wichtigen Schlüssel für dich aufbewahrt.
Du bekommst von ihr nur ein Armband.
Zeigst du das Armband, benutzt sie den Schlüssel für dich.
Den Schlüssel selbst bekommst du nie in die Hand.

### Alltagsvergleich: Token Handler

An der Rezeption eines Hotels gibt es einen Tresor mit Schlüsseln.
Beim Einchecken weist du dich aus und bekommst ein Armband, die Schlüssel bleiben im Tresor.
Läuft ein Schlüssel ab, besorgt die Tresorverwaltung einen neuen.
Beim Auschecken wird dein Armband ungültig.

Die Grenze: Wer dich dazu bringt, mit deinem Armband etwas zu bestellen, braucht keinen Schlüssel.

## Vertiefung: Server- und clientseitige Sessions

| Frage | Serverseitige Session | Clientseitige Session |
|---|---|---|
| Wo liegen die Token? | Auf dem Server | Verschlüsselt im Cookie |
| Was steht im Cookie? | Eine Session-ID | Die Session-Daten samt Token |
| Kann JavaScript es lesen? | Nein (`HttpOnly`) | Nein (`HttpOnly`) |

- Liegen Access Token in clientseitigen Sessions, sollte der Cookie-Inhalt verschlüsselt sein ([RFC 10017, 6.1.3.2](quellen.md#rfc-10017)).
- Die Verschlüsselung schützt die Token im Cookie. Ein gestohlenes Cookie lässt sich trotzdem missbrauchen ([RFC 10017, 6.1.3.2](quellen.md#rfc-10017)).
- `HttpOnly` verbirgt das Cookie vor Skripten. Gespeichert ist es trotzdem auf dem Gerät.
- Bei clientseitigen Sessions genügt es, Access und Refresh Token zu widerrufen, um den Zugriff auf geschützte Ressourcen zu beenden ([RFC 10017, 6.1.2.3](quellen.md#rfc-10017)).

## Vertiefung: Refresh und Logout

- Beim Refresh weist sich der Token Handler als Client aus ([RFC 10017, 6.1.2.2](quellen.md#rfc-10017)).
- Ist das Refresh Token ungültig, ist es sinnvoll, auch die Session zu beenden ([RFC 10017, 6.1.2.2](quellen.md#rfc-10017)).
- Soll auch die Anmeldung beim Authorization Server enden, leitet die Anwendung den Browser dorthin ([OpenID Connect RP-Initiated Logout, 2](quellen.md#oidc-rp-logout)).
- Dabei ist der Parameter `id_token_hint` empfohlen ([OpenID Connect RP-Initiated Logout, 2](quellen.md#oidc-rp-logout)). Dann läuft das ID Token in dieser Weiterleitung einmal durch den Browser.
