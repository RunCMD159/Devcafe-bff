# Backend for Frontend

Ein Backend for Frontend (BFF) ist ein Backend für genau ein Frontend.
Es nutzt den Token Handler und ergänzt Routing und frontendspezifische APIs.

## Aufgaben

| Aufgabe | Was das BFF tut |
|---|---|
| Routing | Leitet Anfragen wie `/api/bestellungen` an die passende API weiter. |
| Frontendspezifische APIs | Liefert Daten so, wie dieses eine Frontend sie braucht, etwa gebündelt aus mehreren APIs. |
| Access Token weitergeben | Ersetzt das Session-Cookie durch das Access Token und ruft damit die nachgelagerte API auf. |

Das BFF darf nicht beliebige Ziele erreichen: Es muss den Zielhost vor dem Weiterleiten prüfen ([RFC 10017, 6.1.3.6](quellen.md#rfc-10017)).

## Token Handler und BFF

```mermaid
flowchart LR
  accTitle: Der Token Handler als Baustein des BFF
  accDescr: Der Browser schickt Anfragen mit Session-Cookie an das BFF. Im BFF nutzen Routing und frontendspezifische APIs den Token Handler, der die Token verwaltet. Das BFF ruft die nachgelagerten APIs mit dem Access Token auf.
  B[Browser]
  subgraph BFF[BFF]
    R[Routing,<br>APIs]
    T[Token<br>Handler]
    R --> T
  end
  A[Ziel-<br>APIs]
  B -->|Cookie| R
  R -->|Token| A
```

Kernaussage: Der Token Handler ist ein Baustein **innerhalb** des BFF.
Der Browser spricht nur mit dem BFF und schickt das Session-Cookie mit.
Das Access Token geht vom BFF nur an die nachgelagerten APIs (Ziel-APIs).

| | Token Handler | BFF |
|---|---|---|
| Frage | Wer ist angemeldet, und mit welchem Token? | Was braucht dieses Frontend? |
| Aufgaben | Login, Token-Ablage, Refresh, Cookies, Logout | Routing, eigene APIs, Token weitergeben |

**Achtung, gleicher Name:** Curity nennt ein ganzes Architekturmuster „Token Handler“.
Es besteht aus OAuth Agent und OAuth Proxy und versteht sich als Weiterentwicklung des BFF ([Curity](quellen.md#curity-pattern)).
Diese Präsentation meint mit „Token Handler“ nur den Baustein im BFF.

## Gewinn und Grenze

Das BFF hält die Token vom Browser fern und verhindert so Token-Diebstahl im Browser.

**Schadcode im Browser kann aber weiterhin Anfragen über den Browser an das BFF senden** ([RFC 10017, 5.1.4 und 6.1.4.2](quellen.md#rfc-10017)).
Das BFF leitet sie weiter wie jede andere Anfrage der Anwendung.
Dagegen hilft nur, die Ausführung von Schadcode zu verhindern ([RFC 10017, 6.1.4.1](quellen.md#rfc-10017)).

## Einfach erklärt

### ELI5: Backend for Frontend

Stell dir eine Person vor, die nur für dich Besorgungen macht.
Du sagst, was du brauchst, und sie weiß, in welchem Laden es das gibt.
Die Schlüssel für die Läden behält sie bei sich.
Am Ende bringt sie dir alles passend verpackt.

### Alltagsvergleich: Backend for Frontend

Wir bleiben im Hotel: Zum Tresor kommt jetzt der ganze Empfang dazu.
Du zeigst dein Armband und bittest um ein Taxi oder ein Frühstück.
Der Empfang weiß, wer das erledigt, holt den passenden Schlüssel aus dem Tresor und bringt dir das Ergebnis.
Der Tresor ist der Token Handler, der Empfang mit Tresor ist das BFF.

Die Grenze: Wer in deinem Namen am Empfang bestellen kann, wird auch bedient, ohne je einen Schlüssel zu sehen.
