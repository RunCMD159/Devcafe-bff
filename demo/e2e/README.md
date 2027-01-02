# Browsertests der Demo

## Zweck

Playwright prüft die sieben Schritte aus [Kapitel 7](../../docs/praesentation/07-live-demo.md) gegen das vollständige
lokale System, in Chromium und in Firefox (NFR-008, NFR-011).

| Datei | Prüft |
|---|---|
| `tests/demo-steps.spec.mjs` | Je ein Test pro Demo-Schritt, danach die Suche nach den echten Tokenwerten in Anfragen, Antworten, Browser-Speicher und Logs (REQ-029, NFR-016) samt Gegenprobe. |
| `tests/accessibility.spec.mjs` | NFR-018: axe (WCAG 2.2 AA) im abgemeldeten, angemeldeten und Fehlerzustand, bei 1280 px und 320 px. |
| `tests/certificate.spec.mjs` | NFR-013: Ohne Vertrauen lehnen beide Browser das Zertifikat ab. |
| `tests/same-sso-session.spec.mjs` | REQ-042: zwei Logins in derselben SSO-Sitzung, und wie Keycloak mit den älteren Tokens umgeht. |

Die Konsolenzeilen liest der Test zur Laufzeit aus den Codeblöcken des Kapitels. Ändert sich deren Zahl, schlägt ein
eigener Test fehl. Damit die Suche auch Antworten sieht, deren Inhalt eine Zeile nicht liest (Schritt 4), liest `fetch`
während dieser Zeilen zusätzlich eine Kopie jeder Antwort. Die Schritte bilden eine Sitzung: Scheitert einer, werden die
folgenden übersprungen.

## Woher die echten Tokenwerte kommen

Der Browser und die Logs sollen die Tokens nie sehen, also kennt sie der Test nicht von dort. `token-recorder.mjs` ist
ein reines Testwerkzeug: Das Gate stellt es mit `token-recorder.compose.yaml` vor Keycloak (Keycloak lauscht dann intern
auf Port 8081). Es merkt sich die Antworten des Token-Endpunkts nur im Speicher und gibt sie nur innerhalb seines
Netzwerk-Namensraums heraus. Die Demo selbst verwendet es nicht. Ein Fund nennt nur Art und Ort, nie den Wert.

## Grenzen

- Alle Aussagen gelten für `app.example.com` und `login.example.com`, die zur selben Site gehören.
- Den Inhalt von Weiterleitungsantworten (3xx) geben die Browser nicht heraus; deren Header werden durchsucht.
- Die Tests wurden nur unter Linux ausgeführt. Chrome, Edge und macOS/Windows bleiben Handarbeit (`abnahme.md`).
- axe ersetzt keine Prüfung mit Tastatur, Zoom und Screenreader.

## Voraussetzungen

- Docker mit Compose, Node 24.21, pnpm 11.6.0, Python 3, `libnss3`
- die Browser von Playwright 1.66.1: `pnpm -C demo/e2e exec playwright install chromium firefox`
- Port 443 ist frei (eine laufende Demo vorher mit `demo/demo.sh stop` anhalten)
- einmalig: `pnpm -C demo/e2e install --frozen-lockfile`

Weder Hosts-Einträge noch Vertrauen im Rechner sind nötig.

## Ausführen

```sh
demo/gate.sh e2e
```

Das Gate (`gate.mjs`):

1. richtet in einem temporären Verzeichnis eigenes Material ein und startet die Demo unter einem eigenen
   Compose-Projektnamen mit 15 s Laufzeit des Access Token,
2. stellt den Token-Rekorder vor Keycloak,
3. legt ein temporäres `HOME` mit einer NSS-Datenbank an, die der Zertifizierungsstelle der Demo vertraut
   (`trust-ca.py`, ohne `certutil`). Chromium liest sie aus diesem `HOME`, Firefox bekommt eine Kopie in jedes
   temporäre Profil. `~/.pki`, eigene Browserprofile und der Systemspeicher bleiben unberührt,
4. startet die Tests; die Namen werden nur im Browser aufgelöst (Chromium: `--host-resolver-rules`, Firefox:
   `network.dns.native-is-localhost`),
5. hält alles an, was es gestartet hat, und löscht das temporäre Verzeichnis.

Beim Entwickeln lassen sich Filter an Playwright weitergeben: `node demo/e2e/gate.mjs --project=firefox -g "Step"`.

## Ausgaben

Traces, Videos und Screenshots sind ausgeschaltet. Ein eigener Reporter entfernt aus allen Meldungen Query-Parameter,
Tokens, Cookie-Werte und Passwörter. Neue Tests vergleichen geheime Werte nur als wahr oder falsch, damit eine
Fehlermeldung sie nicht enthalten kann.
