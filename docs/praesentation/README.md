# Token Handler und Backend for Frontend

Viele Anwendungen bedienst du im **Browser**, dem Programm zum Öffnen von Webseiten.
Das **Frontend** ist der Teil, den du dort siehst und bedienst.
Das **Backend** ist der Teil, der unsichtbar auf einem **Server** läuft, also auf einem Rechner des Anbieters.

**Backend for Frontend**, kurz **BFF**, heißt: ein Backend, das für genau ein Frontend da ist.
Der **Token Handler** ist ein Baustein darin, der sich um die Anmeldung und die digitalen Schlüssel kümmert.

## Das Problem

Nach der Anmeldung braucht eine Anwendung einen Nachweis, dass sie deine Daten abrufen darf.
Dieser digitale Schlüssel heißt **Token**.

Liegt ein Token im Browser, kann **Schadcode** es stehlen: ein eingeschleustes, schädliches Programm.
Wer den Schlüssel kopiert, kann oft von seinem eigenen Rechner aus auf die Daten zugreifen.

## Die Lösung im Bild: ein Hotel

- Beim Einchecken an der Rezeption weist du dich aus.
- Du bekommst ein Armband. Die Schlüssel bleiben im Tresor hinter der Rezeption.
- Möchtest du etwas, zeigst du das Armband. Der Empfang holt den passenden Schlüssel und erledigt es.

Übertragen: Der Browser bekommt nur das Armband, eine Kennung für deine Anmeldung.
Die Schlüssel zu den Daten kann er nicht lesen.

## Zwei Begriffe, zwei Aufgaben

| Vergleich | Token Handler | Backend for Frontend (BFF) |
|---|---|---|
| Im Hotel | Der Tresor mit seiner Verwaltung | Der ganze Empfang samt Tresor |
| Aufgabe | Anmelden, Schlüssel verwahren und erneuern, Armband ausgeben | Deine Wünsche annehmen, weiterleiten und das Ergebnis liefern |
| Leitfrage | Wer ist angemeldet? | Was braucht dieses Frontend? |

Kurz gesagt: Der Token Handler ist ein Teil des BFF. Das BFF kann mehr als nur Schlüssel verwalten.

Der Hersteller Curity nennt auch eine ganze Bauweise „Token Handler“ ([Quelle](quellen.md#curity-pattern)).
Hier ist nur der Tresor gemeint.

## Nutzen, Preis und Grenze

**Nutzen:** Das BFF hält Token vom Browser fern und verhindert so Token-Diebstahl im Browser.
Anmeldung und Schlüssel sind außerdem an einer Stelle geregelt.

**Preis:** Es kommt ein Dienst hinzu, also ein weiteres Programm auf einem Server.
Jemand entwickelt und betreibt ihn.
Alle Datenabrufe laufen über ihn. Fällt er aus, funktioniert die Anwendung nicht mehr richtig.

**Grenze:** Schadcode im Browser kann weiterhin Anfragen über den Browser an das BFF senden.
Im Bild: Wer dich dazu bringt, mit deinem Armband etwas zu bestellen, braucht keinen Schlüssel.
Ein BFF verhindert nicht, dass Schadcode in deinem Browser läuft.

Nicht jede Anwendung braucht ein BFF. Die [Entscheidungshilfe](04-entscheidungshilfe.md) zeigt, wann es passt.

## Kapitel

1. [Sicherheitsmechanismen](01-sicherheitsmechanismen.md)
2. [Token Handler](02-token-handler.md)
3. [Backend for Frontend](03-backend-for-frontend.md)
4. [Entscheidungshilfe](04-entscheidungshilfe.md)
5. [Absicherungen](05-absicherungen.md)
6. [Mobile Apps](06-mobile-apps.md)
7. [Live-Demo](07-live-demo.md)
8. [Vertiefung: Abläufe](vertiefung-ablaeufe.md)
9. [Vortragspfad](vortragspfad.md)
10. [Glossar](glossar.md)
11. [Quellen](quellen.md)
