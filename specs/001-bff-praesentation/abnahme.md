# Abnahme: DevCafe-Präsentation zu Token Handler und Backend for Frontend

## Kopf

- **Zweck:** Diese Checkliste hält fest, welche Anforderungen aus [spec.md](./spec.md) (Version 2) und dem [Plan](./plan.md) Menschen prüfen müssen. Die automatischen Tests stehen am Ende.
- **Geprüfter Stand (Commit-SHA):** 
- **Ausfüllhinweis:** Das Ergebnis ist genau eine Angabe: `offen`, `erfüllt` oder `nicht erfüllt`. Prüfer:in und Datum werden bei jeder Prüfung eingetragen. Solange nichts geprüft ist, bleibt das Ergebnis auf `offen`.
- **Nummern:** `REQ-001.1` ist das erste Akzeptanzkriterium von REQ-001. NFR haben keine Given/When/Then-Kriterien; ihre Punkte leiten sich aus dem Text der NFR ab.

## Maschinelle Vorprüfung (T-016)

Am 2026-12-30 mit den Befehlen aus dieser Checkliste ausgeführt. Sie ersetzt keine Abnahme; die Ergebnisse unten tragen Prüfer:innen ein.

| Punkt | Befehl | Resultat |
|---|---|---|
| Tests und Export | `pnpm -C tools/praesentation gate` | alle Tests bestanden, Export erstellt |
| NFR-002.3 | `pnpm -C tools/praesentation scan` (Teil `scan:pakete`) | keine bekannten Schwachstellen |
| NFR-004.1 | `pnpm -C tools/praesentation scan` (Teil `scan:geheimnisse`) | 0 Funde |
| NFR-007 | `pnpm -C tools/praesentation check:quellen` | alle Prüfdaten höchstens 30 Tage alt |

## Teil 1: Ohne Demo prüfbar

Diese Punkte lassen sich mit dem fertigen Export und den Kapiteln prüfen, ohne Live-Demo.

### REQ-001: Übersichtsseite

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-001.1 | Given die Übersichtsseite, when ihr Text geprüft wird, then ist jeder Fachbegriff bei der ersten Verwendung in höchstens zwei Sätzen erklärt. | `docs/praesentation/README.md` (Fachbegriffe, Lesetest) | offen | | |
| REQ-001.2 | Given die Übersichtsseite, when sie geprüft wird, then enthält sie weder Code noch Protokollparameter. | `docs/praesentation/README.md` | offen | | |
| REQ-001.3 | Given eine nicht technische Testperson, when sie nur die Übersichtsseite gelesen hat, then kann sie Token Handler und BFF in eigenen Worten unterscheiden. | `docs/praesentation/README.md` (Lesetest mit nicht technischer Person) | offen | | |

### REQ-003: Aktuelle Sicherheitsmechanismen

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-003.1 | Given die Vergleichstabelle, when sie geprüft wird, then enthält sie mindestens: serverseitige Session ohne OAuth, OAuth-Client im Browser, Token-Mediating Backend und BFF. | `docs/praesentation/01-sicherheitsmechanismen.md` (Vergleichstabelle) | offen | | |
| REQ-003.2 | Given ein Mechanismus in der Tabelle, when sein Eintrag gelesen wird, then nennt er Token-Speicherort, mindestens einen Vorteil und mindestens einen Nachteil. | `docs/praesentation/01-sicherheitsmechanismen.md` (Vergleichstabelle) | offen | | |

### REQ-005: Token Handler

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-005.1 | Given das Kapitel, when es gelesen wird, then behandelt es Login, Token-Ablage, Refresh, Session-Cookies und Logout. | `docs/praesentation/02-token-handler.md` | offen | | |
| REQ-005.2 | Given das Kapitel, when es gelesen wird, then beantwortet es, welche Daten der Browser erhält und welche nicht. | `docs/praesentation/02-token-handler.md` | offen | | |

### REQ-006: Backend for Frontend

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-006.1 | Given das Kapitel, when es gelesen wird, then behandelt es Routing, frontendspezifische APIs und die Weitergabe des Access Tokens an nachgelagerte APIs. | `docs/praesentation/03-backend-for-frontend.md` | offen | | |

### REQ-007: Begriffsabgrenzung

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-007.1 | Given die Abgrenzung, when sie gelesen wird, then zeigt ein Diagramm den Token Handler als Baustein des BFF. | `docs/praesentation/README.md`, `docs/praesentation/03-backend-for-frontend.md` (Diagramm, Abgrenzung) | offen | | |
| REQ-007.2 | Given die Abgrenzung, when sie gelesen wird, then weist ein Hinweis auf das gleichnamige Architekturmuster von Curity hin. | `docs/praesentation/README.md`, `docs/praesentation/03-backend-for-frontend.md` (Hinweis Curity) | offen | | |

### REQ-008: Entscheidungshilfe

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-008.1 | Given die Entscheidungshilfe, when ein beliebiger Pfad verfolgt wird, then endet er mit genau einer Empfehlung und einer Begründung. | `docs/praesentation/04-entscheidungshilfe.md` (Entscheidungsbaum, alle Pfade) | offen | | |
| REQ-008.2 | Given die Entscheidungshilfe, when alle Pfade geprüft werden, then führt mindestens einer zu einer Lösung ohne BFF. | `docs/praesentation/04-entscheidungshilfe.md` (alle Pfade) | offen | | |

### REQ-009: Vor- und Nachteile

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-009.1 | Given die Darstellung, when sie gelesen wird, then deckt sie Sicherheit, Betrieb, Skalierung und Entwicklungsaufwand ab. | `docs/praesentation/04-entscheidungshilfe.md` | offen | | |
| REQ-009.2 | Given die Darstellung, when sie gelesen wird, then nennt sie mindestens drei Nachteile. | `docs/praesentation/04-entscheidungshilfe.md` | offen | | |

### REQ-010: Zusätzliche Absicherungen

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-010.1 | Given die Checkliste, when sie geprüft wird, then enthält sie mindestens: Cookie-Attribute, CSRF-Schutz, Content Security Policy, Session-Ablauf, Logout und Beschränkung der erreichbaren Ziel-APIs. | `docs/praesentation/05-absicherungen.md` (Checkliste) | offen | | |
| REQ-010.2 | Given ein Punkt der Checkliste, when er gelesen wird, then nennt er die abgewehrte Bedrohung. | `docs/praesentation/05-absicherungen.md` (Checkliste) | offen | | |
| REQ-010.3 | Given der Punkt zum CSRF-Schutz, when er gelesen wird, then erklärt er, wann SameSite-Cookies allein nicht ausreichen. | `docs/praesentation/05-absicherungen.md` (Punkt CSRF-Schutz) | offen | | |

### REQ-011: Verbleibendes Risiko

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-011.1 | Given das Kapitel, when es gelesen wird, then steht dort ausdrücklich, dass Schadcode weiterhin Anfragen über den Browser an das BFF senden kann. | Alle Seiten, die den Sicherheitsgewinn nennen: `docs/praesentation/README.md`, `01-…` bis `05-…`, `07-live-demo.md`, `vertiefung-ablaeufe.md` | offen | | |
| REQ-011.2 | Given die gesamte Präsentation, when sie geprüft wird, then bezeichnet keine Stelle ein BFF als Schutz vor XSS. | Textsuche `grep -ri xss docs/praesentation/` und Lesen aller Seiten | offen | | |

### REQ-012: Ablaufdiagramme

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-012.1 | Given die Kapitel, when die Diagramme geprüft werden, then gibt es je eines für Login, API-Aufruf, Token-Refresh und Logout. | `docs/praesentation/vertiefung-ablaeufe.md` (Login, API-Aufruf, Refresh, Logout) | offen | | |
| REQ-012.2 | Given ein Ablaufdiagramm, when es gelesen wird, then ist erkennbar, wo sich Tokens und Cookies befinden. | `docs/praesentation/vertiefung-ablaeufe.md` (Markierung Tokens und Cookies) | offen | | |

### REQ-014: Native Mobile Apps

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-014.1 | Given das Kapitel, when es gelesen wird, then erklärt es, warum sich die Token-Ablage in Mobile Apps vom Browser unterscheidet und wann ein eigenes Backend trotzdem sinnvoll ist. | `docs/praesentation/06-mobile-apps.md` | offen | | |
| REQ-014.2 | Given die Best Practices, when sie geprüft werden, then behandeln sie mindestens: Login über den externen Browser statt eingebetteter WebView, Authorization Code mit PKCE, sichere Redirects, Token-Ablage im sicheren Speicher des Betriebssystems und den Verzicht auf eingebettete Client-Secrets. | `docs/praesentation/06-mobile-apps.md` (Best Practices) | offen | | |

### REQ-016: Codebeispiele

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-016.1 | Given ein Codebeispiel, when es geprüft wird, then erklärt mindestens ein Kommentar den Grund für die sicherheitsrelevante Stelle. | `docs/praesentation/vertiefung-ablaeufe.md` und alle Kapitel mit Codebeispielen | offen | | |

### REQ-017: Quellen

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-017.1 | Given eine Aussage mit „muss“, „sollte“ oder „empfohlen“ zu einem Sicherheitsthema, when sie geprüft wird, then verweist sie auf eine IETF-, OWASP- oder Herstellerquelle mit Abschnitt. | `docs/praesentation/README.md`, `01-…` bis `07-…`, `vertiefung-ablaeufe.md` (Sicherheitsaussagen), Beleg in `docs/praesentation/quellen.md` | offen | | |
| REQ-017.2 | Given eine Quelle, when sie im Verzeichnis nachgeschlagen wird, then sind Titel, Link und Prüfdatum angegeben. | `docs/praesentation/quellen.md` | offen | | |

### REQ-019: Demo-Ablauf

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-019.1 | Given der Demo-Ablauf, when er geprüft wird, then hat jeder Schritt eine Aktion, ein erwartetes Ergebnis und eine Aussage. | `docs/praesentation/07-live-demo.md` (Demo-Ablauf) | offen | | |

### NFR-002: Supply Chain des Exports

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-002.1 | Alle Werkzeuge des Exports sind auf exakte Versionen fixiert, einschließlich transitiver Abhängigkeiten. | `tools/praesentation/package.json`, `tools/praesentation/pnpm-lock.yaml` (keine Bereichsangaben wie `^` oder `~`) | offen | | |
| NFR-002.2 | Installationsskripte sind standardmäßig gesperrt; jede Ausnahme ist begründet. | `tools/praesentation/.npmrc`, `tools/praesentation/pnpm-workspace.yaml` | offen | | |
| NFR-002.3 | Ein Schwachstellen-Scan meldet keine bekannten Schwachstellen der Stufe „hoch“ oder „kritisch“. | `pnpm -C tools/praesentation scan` (Teil `scan:pakete`) | offen | | |

### NFR-004: Keine Geheimnisse

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-004.1 | Der Secret-Scan meldet 0 Funde. | `pnpm -C tools/praesentation scan` (Teil `scan:geheimnisse`, Gitleaks) | offen | | |
| NFR-004.2 | Beispiele in den Kapiteln sind frei von echten Zugangsdaten, Tokens, internen Hostnamen und personenbezogenen Daten. | `docs/praesentation/*.md` (Codebeispiele und Beispielwerte) | offen | | |

Die Sichtprüfung der Screenshots folgt in Teil 2.

### NFR-005: Barrierefreiheit

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-005.1 | Der Browser-Export ist per Tastatur bedienbar. | `dist/praesentation/` im Browser, nur Tastatur (Tab-Reihenfolge, Sprunglink, Fokus, Diagramme erreichbar) | offen | | |
| NFR-005.2 | Der Browser-Export ist bei 200 % Zoom lesbar. | `dist/praesentation/` im Browser bei 200 % Zoom | offen | | |
| NFR-005.3 | Jedes Diagramm hat eine Textbeschreibung mit derselben Kernaussage. | Kapitel mit Diagrammen in `docs/praesentation/`, Abgleich mit der Beschreibung im Export | offen | | |

Die automatische Prüfung nach WCAG 2.2 AA mit 0 Verstößen läuft im Gate und steht unter „Automatisch geprüft“.

### NFR-006: Sprache

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-006.1 | Alle Texte sind auf Deutsch verfasst. | `docs/praesentation/*.md` (Lesen) | offen | | |
| NFR-006.2 | Etablierte englische Fachbegriffe bleiben unverändert und stehen in einem Glossar. | `docs/praesentation/glossar.md` (Abgleich mit den Fachbegriffen in den Kapiteln) | offen | | |

## Teil 2: Erst mit Demo prüfbar

Diese Punkte brauchen die lauffähige Live-Demo am Vortragsrechner oder Screenshots der Demo. Die Inhalte sind vorher fertig; diese Punkte werden nach den Demoprojekten abgenommen.

### REQ-019: Demo-Ablauf (Durchführung)

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-019.2 | Given der Demo-Ablauf, when er durchgeführt wird, then zeigt mindestens ein Schritt, dass im Browser kein Access oder Refresh Token für JavaScript lesbar ist. | `docs/praesentation/07-live-demo.md`, Durchführung am Vortragsrechner | offen | | |

### REQ-020: Demo fällt aus

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| REQ-020.1 | Given keine laufende Demo und keine Netzwerkverbindung, when der Ersatz geöffnet wird, then ist jeder Demo-Schritt als Screenshot oder Aufzeichnung verfügbar. | `docs/praesentation/07-live-demo.md`, `docs/praesentation/bilder/`, Ersatz ohne Netzwerk öffnen | offen | | |

### NFR-001: Vortragsdauer

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-001.1 | Der Vortragspfad einschließlich Live-Demo dauert im gemessenen Probelauf ungefähr 45 Minuten, davon etwa 10 Minuten Demo und 3 Minuten Mobile Apps. Das ist ein Richtwert, keine Obergrenze. | Probelauf mit Stoppuhr, Zeiten aus `docs/praesentation/vortragspfad.md` | offen | | |
| NFR-001.2 | Vortrag und Fragen passen im gemessenen Probelauf in einen Termin von höchstens 60 Minuten. | Probelauf mit Stoppuhr, Zeiten aus `docs/praesentation/vortragspfad.md` | offen | | |

### NFR-004: Keine Geheimnisse (Sichtprüfung der Bilder)

| Nr. | Kriterium | Wo prüfen | Ergebnis | Prüfer:in | Datum |
|---|---|---|---|---|---|
| NFR-004.3 | Screenshots und Aufzeichnungen der Demo sind frei von echten Zugangsdaten, Tokens, internen Hostnamen und personenbezogenen Daten. | Sichtprüfung der Bilder in `docs/praesentation/bilder/` | offen | | |

## Automatisch geprüft

Diese Punkte prüfen Tests. Die Abnahme muss sie nicht von Hand wiederholen. Befehl: `pnpm -C tools/praesentation gate` (Tests und Export) bzw. `pnpm -C tools/praesentation check:quellen` vor dem Vortrag.

| REQ/NFR | Geprüft wird | Testdatei |
|---|---|---|
| REQ-002 | Vortragspfad: Minuten, Links, Kennzeichnung der Vertiefung | `tools/praesentation/inhalt.test.mjs` |
| REQ-004 | Veraltete Verfahren sind gekennzeichnet und haben eine Alternative | `tools/praesentation/inhalt.test.mjs` |
| REQ-013 | ELI5 mit höchstens fünf Sätzen und Alltagsvergleich | `tools/praesentation/inhalt.test.mjs` |
| REQ-015 | Verweis auf Supply Chain und Tests: höchstens 150 Wörter | `tools/praesentation/inhalt.test.mjs` |
| REQ-018 | Entwürfe sind als „Entwurf“ mit Version gekennzeichnet | `tools/praesentation/inhalt.test.mjs` |
| REQ-021 | Browser-Export: Navigation, Diagramme als Grafik, kein JavaScript | `tools/praesentation/export.test.mjs` |
| REQ-022 | PDF-Export: A4, Inhaltsverzeichnis, nichts abgeschnitten | `tools/praesentation/export.test.mjs` |
| REQ-023 | Fehlerhaftes Diagramm bricht den Export mit Datei ab | `tools/praesentation/export.test.mjs` |
| REQ-024 | Defekter interner Link bricht den Export mit Datei und Link ab | `tools/praesentation/export.test.mjs` |
| NFR-003 | Keine externen Anfragen, Content Security Policy | `tools/praesentation/export.test.mjs` |
| NFR-005 (teilweise) | WCAG 2.2 AA mit 0 Verstößen (axe), Tastatur-Erreichbarkeit der Diagramme, Lesbarkeit bei 320 und 640 px | `tools/praesentation/export.test.mjs` |
| NFR-007 | Alle Quellen höchstens 30 Tage alt (vor dem Vortrag per `check:quellen`) | `tools/praesentation/inhalt.test.mjs` |
