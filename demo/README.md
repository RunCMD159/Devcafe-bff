# Demo einrichten, starten und wieder entfernen

Die Demo läuft vollständig auf deinem Rechner. Du öffnest sie unter `https://app.example.com`, die Anmeldung läuft
unter `https://login.example.com`. Du siehst eine kleine Bestellanwendung: Anmelden, Bestellungen laden, Abmelden.
Welche Schritte dabei etwas zeigen, steht in [Kapitel 7 der Präsentation](../docs/praesentation/07-live-demo.md).

Gehe die Abschnitte 1 bis 4 der Reihe nach durch. Abschnitt 6 macht alles wieder rückgängig.

> **Was getestet ist (Stand 2027-01-02):** Einrichtung, Start und die Abläufe werden automatisch **unter Linux**
> geprüft, ohne Hosts-Eintrag und ohne Vertrauen im Rechner. Welche Browser die
> [Browsertests](e2e/README.md) nutzen, steht dort. **Diese Anleitung hat noch auf keiner Plattform ein Mensch
> durchgespielt. macOS und Windows sind gar nicht getestet.** Offene Prüfungen:
> [abnahme.md](../specs/002-demoprojekte/abnahme.md).

## 1. Voraussetzungen

| Was | macOS | Windows 11 | Linux |
|---|---|---|---|
| Docker mit Compose | [Docker Desktop](https://docs.docker.com/get-docker/) | Docker Desktop mit WSL2-Integration, oder Docker in WSL2 | [Docker Engine](https://docs.docker.com/engine/install/) mit Compose-Plugin |
| Terminal für `demo.sh` | Terminal | **WSL2** (nicht PowerShell) | Terminal |
| Browser | Chrome, Edge oder Firefox | Chrome, Edge oder Firefox unter Windows | Chrome, Chromium, Edge oder Firefox |

- Mehr brauchst du nicht. Java, Node und pnpm laufen nur in den Containern.
- **Internet nur bei der Vorbereitung** (`setup`): Docker lädt Basis-Images (einige GB), Maven- und npm-Pakete. Der
  Angular-Client wird dabei in einem Container gebaut; Node gibt es nur in dieser Bau-Stufe, nicht im fertigen Image.
  `start` lädt und baut danach nichts.
- Port 443 muss frei sein.
- Den Projektordner kopieren (`git clone` oder ZIP). **Windows:** in das Linux-Dateisystem von WSL2 legen, zum
  Beispiel unter `~/`, nicht unter `/mnt/c`, und dort auch klonen oder entpacken.
- Alle Befehle mit `demo/…` im **Projektordner** ausführen. Meldet die Shell „Keine Berechtigung“, hilft
  `bash demo/demo.sh …`.

## 2. Vorbereiten (alle Plattformen)

```sh
demo/demo.sh setup
```

Das baut die Images (beim ersten Mal einige Minuten) und erzeugt ein Zertifikat samt Geheimnissen nur für diesen
Rechner in `demo/.local/`. `setup` ändert nichts an deinem System und zeigt am Ende die Befehle für Schritt 3 mit
den richtigen Pfaden für deinen Rechner. **Maßgeblich ist diese Ausgabe.** Du kannst `setup` jederzeit erneut
ausführen, ein gültiges Zertifikat bleibt erhalten. Nach Änderungen am Projekt (zum Beispiel `git pull`) braucht es
dafür wieder Internet.

## 3. Rechner einrichten (einmalig)

Zwei Änderungen sind nötig. Beide führst du selbst aus.

| Änderung | Zweck | Wirkung |
|---|---|---|
| Zeile in der Hosts-Datei | Die zwei Namen zeigen auf deinen Rechner | Die echten Adressen unter `app.example.com` und `login.example.com` sind solange nicht erreichbar |
| Zertifikat als vertrauenswürdig eintragen | HTTPS ohne Warnung | Dein Rechner vertraut der Stelle „DevCafe Demo CA …“, nur für diese zwei Namen (samt Unterdomänen), höchstens 90 Tage. Ihr Schlüssel ist bereits gelöscht |

Die Zeile lautet überall gleich. Lass `# devcafe-demo` stehen, daran erkennt sie der Rückbau:

```text
127.0.0.1 app.example.com login.example.com # devcafe-demo
```

Starte den Browser nach den Änderungen neu.

### macOS (ungetestet)

**Hosts-Datei, mit Administratorrechten.** Zweck: Namen auf diesen Mac zeigen lassen. Wirkung: hängt die Zeile an
`/etc/hosts` an und leert den Namens-Zwischenspeicher.

```sh
printf '\n%s\n' '127.0.0.1 app.example.com login.example.com # devcafe-demo' | sudo tee -a /etc/hosts && sudo dscacheutil -flushcache && sudo killall -HUP mDNSResponder
```

**Zertifikat, mit deinem Passwort.** Zweck und Wirkung: siehe Tabelle; gilt nur für deinen Benutzer.

```sh
security add-trusted-cert -r trustRoot -p ssl -k "$HOME/Library/Keychains/login.keychain-db" demo/.local/material/ca.crt
```

Safari, Chrome und Edge nutzen diesen Speicher, Firefox normalerweise auch. Warnt Firefox trotzdem, importiere das
Zertifikat [von Hand](#firefox-von-hand).

### Windows 11 mit WSL2 (ungetestet)

Der Browser läuft unter **Windows**, `demo.sh` in **WSL2**. Deshalb brauchen beide Seiten den Hosts-Eintrag, das
Vertrauen aber nur Windows.

**a) In WSL2, mit `sudo`.** Zweck: `demo.sh` und Werkzeuge in WSL2 finden die Namen. Wirkung: hängt die Zeile an
`/etc/hosts` der Distribution an.

```sh
printf '\n%s\n' '127.0.0.1 app.example.com login.example.com # devcafe-demo' | sudo tee -a /etc/hosts
```

WSL2 kann `/etc/hosts` beim Neustart neu erzeugen. Meldet `start` den Eintrag später als fehlend, wiederhole a).

**b) PowerShell als Administrator.** Zweck: Der Browser findet die Namen. Wirkung: hängt die Zeile an die
Hosts-Datei von Windows an.

```powershell
Add-Content -Path "$env:SystemRoot\System32\drivers\etc\hosts" -Value "`r`n127.0.0.1 app.example.com login.example.com # devcafe-demo"
```

**c) PowerShell ohne Administratorrechte.** Zweck und Wirkung: siehe Tabelle; gilt nur für deinen Windows-Benutzer.
Die Sicherheitsabfrage bestätigen. Den Pfad zum Zertifikat zeigt `setup` an, oder in WSL2:
`wslpath -w demo/.local/material/ca.crt`.

```powershell
certutil -user -addstore Root "<Pfad aus setup>"
```

Warnt Firefox trotzdem, importiere das Zertifikat [von Hand](#firefox-von-hand).

### Linux (Browser ungetestet)

**Hosts-Datei, mit Administratorrechten.** Zweck: Namen auf diesen Rechner zeigen lassen. Wirkung: hängt die Zeile an
`/etc/hosts` an.

```sh
printf '\n%s\n' '127.0.0.1 app.example.com login.example.com # devcafe-demo' | sudo tee -a /etc/hosts
```

Linux hat mehrere Zertifikatsspeicher. Trage das Zertifikat in alle ein, die du brauchst.

**a) System, mit Administratorrechten (Pflicht).** Zweck: `curl` und die Prüfung von `demo.sh start` vertrauen dem
Zertifikat. Wirkung: nimmt es in den Speicher des ganzen Rechners auf. Debian, Ubuntu, Mint:

```sh
sudo cp demo/.local/material/ca.crt /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates
```

Fedora, Arch und andere (ungetestet): den Befehl aus der Ausgabe von `setup` nehmen. Unter Arch und verwandten
Distributionen legt `demo.sh` dafür eine Kopie des öffentlichen Zertifikats in `demo/.local/teardown/` an, damit sich
das Vertrauen auch nach `setup --new` oder `remove` noch entfernen lässt.

**b) Chrome und Chromium (eigener Speicher, NSS), ohne Administratorrechte.** `certutil` kommt aus dem Paket
`libnss3-tools`. Dessen Installation braucht Administratorrechte (Zweck: nur dieses Werkzeug; Wirkung: ein Paket mehr
auf dem Rechner).

```sh
mkdir -p "$HOME/.pki/nssdb" && certutil -d sql:"$HOME/.pki/nssdb" -A -t C,, -n "$(cat demo/.local/material/ca-name)" -i demo/.local/material/ca.crt
```

Ohne `certutil`, oder bei Snap- und Flatpak-Browsern: `chrome://certificate-manager` öffnen und
`demo/.local/material/ca.crt` als vertrauenswürdige Zertifizierungsstelle importieren.

Edge unter Linux ist ungetestet. Es sollte denselben Speicher nutzen wie Chrome; warnt es trotzdem, importiere
das Zertifikat in den Einstellungen von Edge.

**c) Firefox (eigener Speicher):** immer [von Hand](#firefox-von-hand).

### Firefox von Hand

Einstellungen → Datenschutz & Sicherheit → Zertifikate anzeigen → Zertifizierungsstellen → Importieren → `ca.crt`
wählen → „Dieser CA vertrauen, um Websites zu identifizieren“.

Die Datei liegt in `demo/.local/material/`. Der Ordner `.local` ist in Dateidialogen versteckt: Gib den vollen Pfad
ein oder blende versteckte Dateien ein (Linux `Strg+H`, macOS `Cmd+Umschalt+.`). Unter Windows den Pfad aus `setup`
einfügen.

## 4. Starten und benutzen

```sh
demo/demo.sh start
```

`start` prüft zuerst die Voraussetzungen und nennt jede fehlende mit Abhilfe. Dann startet es alles und wartet, bis
alle vier Dienste bereit sind (etwa eine Minute, höchstens 120 Sekunden). Am Ende steht „Bereit nach … s“. Unter
Linux prüft `start` nur den Zertifikatsspeicher des Systems, **nicht** die Speicher von Chrome und Firefox.

1. `https://app.example.com` öffnen. Es darf keine Zertifikatswarnung erscheinen.
2. „Anmelden“ wählen und mit einem der Demo-Benutzer anmelden:

   | Benutzer | Passwort | Angezeigter Name |
   |---|---|---|
   | `anna` | `anna-demo-2026` | Anna Beispiel |
   | `ben` | `ben-demo-2026` | Ben Muster |

   Die Passwörter sind erfunden und gelten nur für diese lokale Demo.
3. „Bestellungen laden“ wählen. Es erscheinen drei Bestellungen.
4. „Abmelden“ wählen. Der Browser geht kurz zu `login.example.com` und kommt abgemeldet zurück.

**Vor einem Vortrag:** Nach jedem `start` einmal anmelden, Bestellungen laden und abmelden. Der erste Aufruf nach dem
Start ist am langsamsten, vor allem auf einem heißen Rechner.

### Laufzeit des Access Token

Das Access Token gilt **60 Sekunden**. Danach erneuert das BFF es selbst, du bleibst angemeldet. Der Refresh passiert
beim nächsten Laden der Bestellungen, sobald höchstens 10 Sekunden Restlaufzeit übrig sind (bei Laufzeiten unter
20 Sekunden ab der Hälfte). Im Log siehst du ihn als „Access token refreshed.“:

```sh
docker logs devcafe-demo-bff-1
```

Die Sitzung im BFF endet nach 30 Minuten ohne Aufruf, spätestens nach 8 Stunden.

Eine andere Laufzeit (15 bis 3600 Sekunden) setzt du beim Start. Läuft die Demo schon, halte sie vorher an:

```sh
demo/demo.sh stop
DEMO_ACCESS_TOKEN_SECONDS=120 demo/demo.sh start
```

Mehr zu Benutzern und Identity Server: [keycloak/README.md](keycloak/README.md).

## 5. Stoppen

```sh
demo/demo.sh stop
```

Entfernt die Container. Der nächste Start beginnt wieder im Ausgangszustand: Du bist abgemeldet, Benutzer und
Bestellungen sind wie am Anfang.

Nach einem erneuten `setup` bei laufender Demo verlangt `start` diesen Neustart, wenn sich Images geändert haben.
`setup --new` (neues Zertifikat und neue Geheimnisse) geht nur bei angehaltener Demo. Danach musst du das neue
Zertifikat erneut eintragen (Schritt 3) und das alte entfernen (Schritt 6 b).

## 6. Rückbau: alles rückgängig machen

In dieser Reihenfolge, denn Schritt d löscht den Namen der Zertifizierungsstelle und die Datei.

**a) Anhalten und Namen merken:**

```sh
demo/demo.sh stop
cat demo/.local/material/ca-name
```

Setze den Namen unten für `<CA-Name>` ein. Hast du einmal `setup --new` genutzt, prüfe auch auf ältere Einträge
„DevCafe Demo CA …“.

**b) Vertrauen entfernen** (Wirkung: Dein Rechner vertraut dem Zertifikat nicht mehr):

| Wo | Befehl |
|---|---|
| macOS | `security delete-certificate -c "<CA-Name>" -t "$HOME/Library/Keychains/login.keychain-db"` |
| Windows, PowerShell ohne Administratorrechte | `certutil -user -delstore Root "<CA-Name>"` |
| Linux System (Debian, Ubuntu, Mint), mit Administratorrechten | `sudo rm /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates --fresh` |
| Linux System (Fedora und verwandte, ungetestet), mit Administratorrechten | `sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust` |
| Linux System (Arch und verwandte, ungetestet), mit Administratorrechten | `sudo trust anchor --remove "demo/.local/teardown/<CA-Name mit _ statt Leerzeichen>.crt"`, je Datei in diesem Ordner |
| Linux Chrome, Chromium | `certutil -d sql:"$HOME/.pki/nssdb" -D -n "<CA-Name>"` oder in `chrome://certificate-manager` löschen |
| Firefox, falls von Hand importiert | Einstellungen → Zertifikate anzeigen → Zertifizierungsstellen → `<CA-Name>` löschen |

**c) Hosts-Einträge entfernen.** Mit Administratorrechten; Zweck: die echten Adressen sind wieder erreichbar;
Wirkung: löscht die Zeilen, die auf `# devcafe-demo` enden.

macOS, Linux und in WSL2 (legt eine Sicherung an, die der zweite Befehl löscht):

```sh
sudo sed -i.devcafe-backup '/# devcafe-demo$/d' /etc/hosts
sudo rm /etc/hosts.devcafe-backup
```

Windows zusätzlich, in PowerShell als Administrator:

```powershell
$h="$env:SystemRoot\System32\drivers\etc\hosts"; (Get-Content $h) | Where-Object { $_ -notmatch '# devcafe-demo$' } | Set-Content $h
```

**d) Container, Images, Zertifikat und Geheimnisse löschen:**

```sh
demo/demo.sh remove
```

Unter Arch und verwandten Distributionen (ungetestet) bleibt `demo/.local/teardown/` mit den öffentlichen
Zertifikaten stehen, ohne Schlüssel und Geheimnisse. `remove` nennt die Befehle dazu. Hast du das Vertrauen entfernt,
lösche den Rest: `rm -r demo/.local/teardown && rmdir demo/.local`.

`remove` löscht Container, Netze und die fünf selbst gebauten Images (`devcafe-demo/…:local`).

**e) Rest prüfen:** `docker ps -a` und `docker image ls` zeigen nichts mehr mit `devcafe-demo`. Die Hosts-Datei hat
keine Zeile mit `# devcafe-demo` mehr.

**Was bleibt:** Docker behält Basis-Images (Node, nginx, Temurin, Keycloak) und den Bau-Zwischenspeicher. Brauchst du
Images aus `docker image ls` nicht mehr, lösche sie mit `docker image rm <Name>`. `docker builder prune` leert den
Zwischenspeicher, allerdings **für alle deine Projekte**. Der Browser merkt sich noch bis zu einen Tag, dass er die
zwei Namen nur per HTTPS aufruft. Ein installiertes `libnss3-tools` und den Projektordner entfernst du selbst.

## Fehlersuche

`start` nennt Ursache und Abhilfe selbst: eine Zeile `URSACHE:` und eine `ABHILFE:`. Logs eines Dienstes liest du mit
`docker logs devcafe-demo-<Dienst>-1`, wobei `<Dienst>` `gateway`, `bff`, `order-api` oder `keycloak` ist. Die Demo
muss dafür laufen.

### Start und Einrichtung

| Meldung oder Symptom | Ursache | Abhilfe |
|---|---|---|
| „Docker läuft nicht oder ist nicht erreichbar“ oder „… dein Benutzer darf nicht darauf zugreifen“ | Docker ist aus, oder dein Benutzer hat keine Rechte | Der Meldung folgen. Prüfen mit `docker version` |
| „Port 443 auf 127.0.0.1 ist belegt“ | Ein Webserver oder anderes Programm nutzt den Port | Programm beenden. Finden mit `sudo lsof -nP -iTCP:443 -sTCP:LISTEN`, unter Windows `Get-NetTCPConnection -LocalPort 443` |
| „Docker kann Port 443 … nicht öffnen“ | Unter Windows reservierter Port, oder Docker ohne Rechte für Ports unter 1024 | Der Meldung folgen. Windows: `netsh interface ipv4 show excludedportrange protocol=tcp` |
| „Hosts-Eintrag für … fehlt“ oder „zeigt auf …“ | Zeile fehlt, oder eine ältere Zeile gewinnt | Schritt 3; alte Zeilen mit diesen Namen entfernen. Windows: **beide** Hosts-Dateien (Windows und WSL2) |
| „… nicht als vertrauenswürdig eingetragen“ | Das Zertifikat fehlt im Speicher des Systems | Die angezeigten Befehle ausführen (Schritt 3) |
| „Zertifikat fehlt“ oder „Das Image … fehlt“ | `setup` wurde noch nicht ausgeführt | `demo/demo.sh setup` (mit Internet) |
| „Das Zertifikat ist abgelaufen“, „… läuft in weniger als 24 Stunden ab“ oder „Einrichtung unvollständig“ | Älter als 90 Tage oder Dateien fehlen | `demo/demo.sh stop`, `demo/demo.sh setup --new`, alte Stelle entfernen, neue eintragen |
| „Rechte zu offen“ | Andere Benutzer könnten die Dateien lesen | Den angezeigten `chmod`-Befehl ausführen |
| „… lassen sich die Dateirechte nicht einschränken“ | Projekt liegt unter `/mnt/c` | In das Linux-Dateisystem von WSL2 legen |
| „Die Images der Dienste ließen sich nicht bauen“ | Kein Internet beim ersten `setup`, zu wenig Platz | Meldung darüber lesen, `setup` wiederholen |
| „Die Demo läuft bereits, aber …“ | Andere Laufzeit oder neu gebaute Images | `demo/demo.sh stop`, dann `start` |
| „Nach 120 s nicht bereit“ | Docker hat zu wenig Speicher oder Rechenzeit; auch ein heißer Prozessor, der sich drosselt | Logauszug lesen, andere Programme beenden, Rechner abkühlen lassen, erneut starten |
| Docker meldet „Pool overlaps“ | Das interne Netz 172.31.213.0/29 ist belegt | Andere erste drei Stellen setzen: `DEMO_IDP_NETWORK=172.31.214 demo/demo.sh start` |

### Im Browser

| Meldung oder Symptom | Ursache | Abhilfe |
|---|---|---|
| Zertifikatswarnung | Zertifikat fehlt im Speicher **dieses Browsers**, Browser nicht neu gestartet, oder altes Zertifikat nach `setup --new` | Schritt 3 für diesen Browser (Linux: Chrome und Firefox haben eigene Speicher), alte Einträge löschen. **Warnung nicht wegklicken** |
| Browser zeigt eine fremde Seite oder findet die Adresse nicht | Der Name zeigt nicht auf deinen Rechner | Hosts-Eintrag prüfen, Browser neu starten. Bei einem Proxy die zwei Namen ausnehmen |
| „Anmelden“ zeigt einen Fehler 429 | Zu viele Anmeldestarts, siehe unten | Kurz warten, dann erneut versuchen |
| Nach der Anmeldung Fehler 400 | Anmeldung abgelaufen (10 Minuten) oder in einem zweiten Tab neu begonnen | `https://app.example.com` neu öffnen, „Anmelden“ in nur einem Tab |
| Anmeldeseite antwortet mit 502 | Der Container von Keycloak ist beendet, zum Beispiel durch einen Absturz der Java-Laufzeit | `docker ps -a` zeigt den Zustand, unter Linux mit systemd zeigt `coredumpctl list` Abstürze. `demo/demo.sh stop`, dann `start`. Häufen sich Abstürze auch in anderen Programmen, Arbeitsspeicher und Kühlung prüfen |
| „Der Dienst ist gerade nicht erreichbar“ | Bestell-API oder Identity Server antwortet nicht | `docker ps -a` und die Logs von `bff` prüfen, sonst neu starten |
| „Die Sitzung ist beendet. Bitte erneut anmelden.“ | 30 Minuten ohne Aufruf, 8 Stunden um, oder Demo neu gestartet | Erneut anmelden |
| „Abgemeldet. Die Abmeldung beim Identity Server ist nicht bestätigt …“ | Die Antwort zur Abmeldung war unbrauchbar, oder die Sitzung im BFF war schon weg | Alle Fenster dieses Browsers schließen |
| Das erste Laden der Bestellungen dauert spürbar | Alle Dienste sind gerade erst gestartet, der Prozessor ist heiß | Vor dem Vortrag einmal anmelden und laden (Schritt 4). Rechner am Netzteil und kühl halten |

**Fehler 429.** Das Gateway begrenzt nur `/bff/login`: rund 30 Aufrufe auf einmal, danach einer pro Sekunde. Es zählt
getrennt nach Herkunft: eigene Seite oder Adresszeile, fremde Seite, ohne Angabe des Browsers. So kann eine fremde
Seite im selben Browser die eigene Anmeldung nicht blockieren. Abgewiesene Aufrufe stehen im Log des Gateways, in
Zeilen mit `login-limit`:

```sh
docker logs devcafe-demo-gateway-1
```

Kommen dort viele Zeilen, schließe andere Tabs. Das Gateway führt sonst absichtlich kein Zugriffslog, weil die
Adressen Codes und Tokens enthalten.

## Grenzen der Demo

- Die [Library `token-handler`](../token-handler/README.md) ist **Version 0.x und nicht für den Produktiveinsatz
  freigegeben**. Ihre [bekannten Grenzen](../token-handler/README.md#bekannte-grenzen): Sessions liegen nur im
  Arbeitsspeicher, und die Library selbst begrenzt keine Anfragen (Rate Limiting). Die Begrenzung für `/bff/login`
  kommt allein vom Gateway der Demo.
- Der Identity Server der Demo schützt nicht gegen das Durchprobieren von Passwörtern.
- Die Demo ist nur lokal erreichbar und nicht für den Betrieb gedacht.

## Diagnose der Prüfung

Schlägt in [checks/operations.sh](checks/operations.sh) eine Prüfung fehl, während Container laufen, speichert die
Prüfung beim ersten Fehlschlag deren Zustände und Logs (ohne Geheimnisse) in einem neuen Verzeichnis unter `$TMPDIR`
(sonst `/tmp`). Die Ausgabe nennt es; die Zeilen beginnen mit `DIAGNOSTICS:`.

## Startzeit

Der Start ist durch den Prozessor begrenzt (NFR-009: höchstens 120 s). Zwei Einstellungen halten den Bedarf klein:

- Keycloak läuft als einzelner Server mit `KC_CACHE=local` ([keycloak/Dockerfile](keycloak/Dockerfile)). `kc.sh build`
  übergeht diese Angabe; ohne die Variable baut Keycloak beim Start Cluster-Verbindungen auf und erzeugt dafür ein
  Schlüsselpaar, was auf dem Entwicklungsrechner bis zu 48 s dauerte.
- Die drei Java-Prozesse laufen mit `-XX:TieredStopAtLevel=1`, also nur mit dem einfachen Compiler
  ([compose.yaml](compose.yaml)). Die Demo hat keine Last, die den optimierenden Compiler bräuchte.

Gemessen am 2027-01-01 auf dem Entwicklungsrechner, `demo.sh start` bis bereit, je drei Starts bei 78 bis 81 °C
Ausgangstemperatur:

| Einstellungen | Starts | Prozessorzeit aller Dienste |
|---|---|---|
| keine | 77, 84, 89 s | 149 bis 161 s |
| nur `TieredStopAtLevel=1` | 55, 66, 74 s | 69 bis 85 s |
| nur `KC_CACHE=local` | 65, 72, 84 s | 145 bis 154 s |
| beide | 44, 48, 59 s | 60 bis 72 s |

Reichlich Reserve ist das auf einem gedrosselten Prozessor nicht: Laufen andere Programme mit, dauert der Start länger.

## Messwerte

### Vor dem Einbau von Angular-Client und Refresh

Gemessen am **2026-12-30** auf dem Entwicklungsrechner: x86_64, 4 CPU-Kerne, 8 GB Arbeitsspeicher, Linux Mint 22.3,
Docker Engine 29.10.2. Zwei Läufe mit [checks/measurement.sh](checks/measurement.sh).

| Messung | Lauf 1 | Lauf 2 | Grenze |
|---|---|---|---|
| `demo.sh start` bis bereit | 55 s | 59 s | 120 s |
| Bestellungen laden, erster Aufruf nach dem Start | 848 ms | 945 ms | 1 s |
| Bestellungen laden, Median von 40 Aufrufen | 22 ms | 22 ms | 1 s |
| Arbeitsspeicher im Leerlauf | 833 MiB | 871 MiB | 4 GB |
| Arbeitsspeicher nach 4 Anmeldungen und 40 Aufrufen | 891 MiB | 930 MiB | 4 GB |
| Summe der Höchstwerte je Dienst | 923 MiB | 949 MiB | 4 GB |

- Images waren schon gebaut; gemessen mit `curl` statt Browser, Access Token mit 300 s Laufzeit.
- Der erste Aufruf liegt **nur knapp unter 1 s**. Auf einem langsameren Rechner kann er die Grenze verfehlen.
- **Nicht gemessen:** Docker Desktop, macOS, Windows.

### Mit Angular-Client und Refresh

Gemessen am **2027-01-02** auf demselben Rechner (Docker Compose 5.8.1), ein Lauf mit
[checks/measurement.sh](checks/measurement.sh), 17 von 17 Prüfungen bestanden. Access Token mit 60 s Laufzeit.

| Messung | Wert | Grenze |
|---|---|---|
| `demo.sh start` bis bereit | 43,9 s | 120 s |
| Bestellungen laden, erster Aufruf nach dem Start (zugleich Höchstwert) | 648 ms | 1 s |
| Bestellungen laden, Median von 40 Aufrufen | 25 ms | 1 s |
| Bestellungen laden mit Refresh, ein Aufruf | 166 ms | 1 s |
| Arbeitsspeicher im Leerlauf | 671 MiB | 4 GB |
| Arbeitsspeicher nach 4 Anmeldungen und 40 Aufrufen | 726 MiB | 4 GB |
| Summe der Höchstwerte je Dienst | 882 MiB | 4 GB |

Auch hier: Images schon gebaut, `curl` statt Browser.
