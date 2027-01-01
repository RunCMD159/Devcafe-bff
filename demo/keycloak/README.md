# Identity Server der Demo

Keycloak mit dem Realm `devcafe` (`realm-devcafe.json`). Er hat keine dauerhafte Datenbank: Jeder Start stellt den
Ausgangszustand her. Aussteller: `https://login.example.com/realms/devcafe`.

## Erfundene Benutzer

| Benutzer | Passwort | Anzeigename |
|---|---|---|
| `anna` | `anna-demo-2026` | Anna Beispiel |
| `ben` | `ben-demo-2026` | Ben Muster |

Die Passwörter gelten nur für diese lokale Demo.

## Client

`bestell-bff`: vertraulich, nur Authorization Code mit PKCE S256. Rückgabeadresse
`https://app.example.com/bff/callback`, Adresse nach dem Logout `https://app.example.com/`. Empfänger (`aud`) des
Access Token ist `order-api`. Das Secret erzeugt `demo/demo.sh setup` je Rechner.

## Einstellung

`DEMO_ACCESS_TOKEN_SECONDS` setzt die Laufzeit des Access Token (Standard 60, erlaubt 15 bis 3600):

```sh
demo/demo.sh stop
DEMO_ACCESS_TOKEN_SECONDS=120 demo/demo.sh start
```

Die Sitzung beim Identity Server gilt 10 Stunden und endet damit nie vor der Session im BFF. Jedes Refresh Token gilt
genau einmal; wird ein altes erneut benutzt, beendet Keycloak die Sitzung.

Der Schutz gegen das Durchprobieren von Passwörtern (Brute Force Detection) ist im Realm der Demo nicht eingeschaltet;
außerhalb der Demo muss er eingeschaltet werden.

Die Verwaltung (Benutzer `demo-admin`) ist nur innerhalb des Containers erreichbar.
