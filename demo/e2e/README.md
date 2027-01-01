# Browsertests der Demo

## Zweck

Playwright prüft in einem echten Google Chrome, was nur ein Browser zeigen kann. Das ist ein früher Teil von T-036; die
sieben Demo-Schritte und Firefox folgen.

| Datei | Prüft |
|---|---|
| `tests/login.spec.mjs` | REQ-025, REQ-026: Chrome sendet `__Host-login` (`SameSite=Strict`) an den Callback. NFR-013: Ohne Vertrauen lehnt Chrome das Zertifikat ab. |
| `tests/logout.spec.mjs` | REQ-042: `logoutUrl` führt zurück zur Anwendung, danach verlangt die Anmeldung wieder Zugangsdaten. |
| `tests/same-sso-session.spec.mjs` | REQ-042: zwei Logins in derselben SSO-Sitzung, und wie Keycloak mit den älteren Tokens umgeht. |
| `tests/tokens.spec.mjs` | REQ-029: kein Access oder Refresh Token im Browser, `__Host-session` ist für Skripte unsichtbar. |

Grenzen: Alle Aussagen gelten für `app.example.com` und `login.example.com`, die zur selben Site gehören. Den Inhalt von
Weiterleitungsantworten (3xx) gibt Chrome nicht heraus; deren Header werden durchsucht.

## Voraussetzungen

- Docker mit Compose, Node 24.21, pnpm 11.6.0, Python 3
- installiertes Google Chrome (es wird kein Browser heruntergeladen)
- Port 443 ist frei, oder die Demo läuft schon mit höchstens 30 s Laufzeit des Access Token
- einmalig: `pnpm -C demo/e2e install --frozen-lockfile`

Weder Hosts-Einträge noch Vertrauen im Rechner sind nötig. Die Tests wurden nur unter Linux ausgeführt.

## Ausführen

```sh
demo/gate.sh e2e
```

Das Gate (`gate.mjs`):

1. richtet in einem temporären Verzeichnis eigenes Material ein und startet die Demo unter einem eigenen
   Compose-Projektnamen mit 15 s Laufzeit des Access Token,
2. legt ein temporäres `HOME` an, in dessen NSS-Datenbank nur Chrome der Zertifizierungsstelle der Demo vertraut
   (`trust-ca.py`, ohne `certutil`). `~/.pki` und der Systemspeicher bleiben unberührt,
3. startet die Tests; die Namen werden nur im Browser aufgelöst (`--host-resolver-rules`),
4. hält alles an, was es gestartet hat, und löscht das temporäre Verzeichnis.

Eine schon laufende Demo wird mitbenutzt und läuft danach weiter.

## Ausgaben

Traces, Videos und Screenshots sind ausgeschaltet. Ein eigener Reporter entfernt aus allen Meldungen Query-Parameter,
Tokens, Cookie-Werte und Passwörter. Neue Tests vergleichen geheime Werte nur als wahr oder falsch, damit eine
Fehlermeldung sie nicht enthalten kann.
