# Grundlagen

## Über Cookies & Sitzungen?

Weiter zum [Ablauf](01-ablauf.md), dort zum [zweiten Beispiel](./01-ablauf.md#beispiel-1) oder
[zurück nach oben](#grundlagen). Fragen an <mailto:team@example.org>. <!-- inline -->

![Schaubild](bilder/punkt.png)

```mermaid
flowchart LR
  accTitle: Weg
  accDescr {
    Der Weg führt vom Browser über das BFF
    und den Identity Server zur API.
  }
  A[Browser] --> B[BFF] --> C[Identity Server] --> D[API]
```

## Breite Inhalte

| Mechanismus | Token-Speicherort | Vorteil | Nachteil | Risiko bei Schadcode | Betriebsaufwand |
|---|---|---|---|---|---|
| OAuth-Client im Browser | Arbeitsspeicher | Kein eigenes Backend | Tokens erreichbar | Tokendiebstahl möglich | Gering |

```http
Set-Cookie: __Host-session=beispielwert-ohne-bedeutung-und-ohne-jedes-leerzeichen-am-stueck; Path=/; Secure; HttpOnly
```

Lange Wörter wie `SPRING_SECURITY_OAUTH2_CLIENT_REGISTRATION_KEYCLOAK_CLIENT_SECRET` oder
<https://example.org/ein/sehr/langer/pfad/ohne/jede/trennstelle/im/gesamten/verlauf> brechen um.
