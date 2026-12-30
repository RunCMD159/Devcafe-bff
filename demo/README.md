# Demo einrichten, starten und wieder entfernen

Die Demo läuft vollständig auf deinem Rechner, unter `https://app.example.com` und `https://login.example.com`. Du
brauchst dafür Docker und einen Browser.

> **Stand 2026-12-30: ein Durchstich, noch nicht die fertige Demo.** Du siehst eine vorläufige Testseite, auf der du
> dich anmelden und Bestellungen laden kannst.
>
> **Was getestet ist:** Start, Anmeldung und API-Aufruf laufen automatisch unter Linux, aber nur mit `curl`, ohne
> Hosts-Eintrag und ohne Vertrauen im Rechner. **Diese Schritt-für-Schritt-Anleitung hat noch auf keiner Plattform
> ein Mensch durchgespielt, und kein Browser wurde mit der Demo getestet.** macOS und Windows sind gar nicht
> getestet. Offene Prüfungen: [abnahme.md](../specs/002-demoprojekte/abnahme.md).

## 1. Voraussetzungen

| Was | macOS | Windows 11 | Linux |
|---|---|---|---|
| Docker mit Compose | [Docker Desktop](https://docs.docker.com/get-docker/) | Docker Desktop mit WSL2-Integration, oder Docker in WSL2 | [Docker Engine](https://docs.docker.com/engine/install/) mit Compose-Plugin |
| Terminal für `demo.sh` | Terminal | **WSL2** (nicht PowerShell) | Terminal |
| Browser | Chrome, Edge oder Firefox | Chrome, Edge oder Firefox unter Windows | Chrome, Chromium oder Firefox |

- Internet nur beim ersten `setup` (einige GB Downloads und Images).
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
Rechner in `demo/.lokal/`. `setup` ändert nichts an deinem System und zeigt am Ende die Befehle für Schritt 3 mit
den richtigen Pfaden für deinen Rechner. **Maßgeblich ist diese Ausgabe**; du kannst `setup` jederzeit erneut
ausführen, ein gültiges Zertifikat bleibt erhalten.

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
security add-trusted-cert -r trustRoot -p ssl -k "$HOME/Library/Keychains/login.keychain-db" demo/.lokal/material/ca.crt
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
`wslpath -w demo/.lokal/material/ca.crt`.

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
sudo cp demo/.lokal/material/ca.crt /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates
```

Fedora, Arch und andere (ungetestet): den Befehl aus der Ausgabe von `setup` nehmen. Unter Arch und verwandten
Distributionen legt `demo.sh` dafür eine Kopie des öffentlichen Zertifikats in `demo/.lokal/rueckbau/` an, damit sich
das Vertrauen auch nach `setup --neu` oder `remove` noch entfernen lässt.

**b) Chrome und Chromium (eigener Speicher, NSS), ohne Administratorrechte.** `certutil` kommt aus dem Paket
`libnss3-tools`. Dessen Installation braucht Administratorrechte (Zweck: nur dieses Werkzeug; Wirkung: ein Paket mehr
auf dem Rechner).

```sh
mkdir -p "$HOME/.pki/nssdb" && certutil -d sql:"$HOME/.pki/nssdb" -A -t C,, -n "$(cat demo/.lokal/material/ca-name)" -i demo/.lokal/material/ca.crt
```

Ohne `certutil`, oder bei Snap- und Flatpak-Browsern: `chrome://certificate-manager` öffnen und
`demo/.lokal/material/ca.crt` als vertrauenswürdige Zertifizierungsstelle importieren.

**c) Firefox (eigener Speicher):** immer [von Hand](#firefox-von-hand).

### Firefox von Hand

Einstellungen → Datenschutz & Sicherheit → Zertifikate anzeigen → Zertifizierungsstellen → Importieren → `ca.crt`
wählen → „Dieser CA vertrauen, um Websites zu identifizieren“.

Die Datei liegt in `demo/.lokal/material/`. Der Ordner `.lokal` ist in Dateidialogen versteckt: Gib den vollen Pfad
ein oder blende versteckte Dateien ein (Linux `Strg+H`, macOS `Cmd+Umschalt+.`). Unter Windows den Pfad aus `setup`
einfügen.

## 4. Starten und benutzen

```sh
demo/demo.sh start
```

`start` prüft zuerst die Voraussetzungen, nennt jede fehlende mit Abhilfe und wartet, bis alles bereit ist (etwa eine
Minute, höchstens 120 Sekunden). Unter Linux prüft es den Speicher des Systems, **nicht** die Speicher von Chrome und
Firefox.

1. `https://app.example.com` öffnen. Es darf keine Zertifikatswarnung erscheinen.
2. „Anmelden“ klicken, als `anna` mit Passwort `anna-demo-2026` anmelden.
3. „Bestellungen laden“ klicken.

Die Sitzung trägt **60 Sekunden** lang Aufrufe: Der Refresh fehlt noch. Danach meldet die Seite „Nicht angemeldet
oder Sitzung beendet“; melde dich erneut an. Wer mehr Zeit braucht:

```sh
demo/demo.sh stop
DEMO_ACCESS_TOKEN_SEKUNDEN=900 demo/demo.sh start
```

Weitere Benutzer und Einstellungen: [keycloak/README.md](keycloak/README.md). Abmelden kann die Testseite noch nicht.

## 5. Stoppen

```sh
demo/demo.sh stop
```

Entfernt die Container. Der nächste Start beginnt wieder im Ausgangszustand.

Nach einem erneuten `setup` bei laufender Demo verlangt `start` diesen Neustart, sobald sich Images geändert haben.
`setup --neu` geht nur bei angehaltener Demo, sonst würde weiter das alte Zertifikat ausgeliefert.

## 6. Rückbau: alles rückgängig machen

In dieser Reihenfolge, denn Schritt d löscht den Namen der Zertifizierungsstelle und die Datei.

**a) Anhalten und Namen merken:**

```sh
demo/demo.sh stop
cat demo/.lokal/material/ca-name
```

Setze den Namen unten für `<CA-Name>` ein. Hast du einmal `setup --neu` genutzt, prüfe auch auf ältere Einträge
„DevCafe Demo CA …“.

**b) Vertrauen entfernen** (Wirkung: Dein Rechner vertraut dem Zertifikat nicht mehr):

| Wo | Befehl |
|---|---|
| macOS | `security delete-certificate -c "<CA-Name>" -t "$HOME/Library/Keychains/login.keychain-db"` |
| Windows, PowerShell ohne Administratorrechte | `certutil -user -delstore Root "<CA-Name>"` |
| Linux System (Debian, Ubuntu, Mint), mit Administratorrechten | `sudo rm /usr/local/share/ca-certificates/devcafe-demo.crt && sudo update-ca-certificates --fresh` |
| Linux System (Fedora und verwandte, ungetestet), mit Administratorrechten | `sudo rm /etc/pki/ca-trust/source/anchors/devcafe-demo.crt && sudo update-ca-trust` |
| Linux System (Arch und verwandte, ungetestet), mit Administratorrechten | `sudo trust anchor --remove "demo/.lokal/rueckbau/<CA-Name mit _ statt Leerzeichen>.crt"`, je Datei in diesem Ordner |
| Linux Chrome, Chromium | `certutil -d sql:"$HOME/.pki/nssdb" -D -n "<CA-Name>"` oder in `chrome://certificate-manager` löschen |
| Firefox, falls von Hand importiert | Einstellungen → Zertifikate anzeigen → Zertifizierungsstellen → `<CA-Name>` löschen |

**c) Hosts-Einträge entfernen.** Mit Administratorrechten; Zweck: die echten Adressen sind wieder erreichbar;
Wirkung: löscht die Zeilen, die auf `# devcafe-demo` enden.

macOS, Linux und in WSL2 (legt eine Sicherung an, die der zweite Befehl löscht):

```sh
sudo sed -i.devcafe-sicherung '/# devcafe-demo$/d' /etc/hosts
sudo rm /etc/hosts.devcafe-sicherung
```

Windows zusätzlich, in PowerShell als Administrator:

```powershell
$h="$env:SystemRoot\System32\drivers\etc\hosts"; (Get-Content $h) | Where-Object { $_ -notmatch '# devcafe-demo$' } | Set-Content $h
```

**d) Container, Images, Zertifikat und Geheimnisse löschen:**

```sh
demo/demo.sh remove
```

Unter Arch und verwandten Distributionen (ungetestet) bleibt `demo/.lokal/rueckbau/` mit den öffentlichen
Zertifikaten stehen, ohne Schlüssel und Geheimnisse. `remove` nennt die Befehle dazu. Hast du das Vertrauen entfernt,
lösche den Rest: `rm -r demo/.lokal/rueckbau && rmdir demo/.lokal`.

**Was bleibt:** Docker behält Basis-Images und den Bau-Zwischenspeicher. `docker builder prune` leert den
Zwischenspeicher, allerdings **für alle deine Projekte**. Der Browser merkt sich noch bis zu einen Tag, dass er die
zwei Namen nur per HTTPS aufruft. Ein installiertes `libnss3-tools` und den Projektordner entfernst du selbst.

## Häufige Probleme

| Meldung oder Symptom | Ursache | Abhilfe |
|---|---|---|
| „Port 443 auf 127.0.0.1 ist belegt“ | Ein Webserver oder anderes Programm nutzt den Port | Programm beenden. Die Meldung nennt den Befehl zum Finden (`sudo lsof -nP -iTCP:443 -sTCP:LISTEN`, unter Windows `Get-NetTCPConnection -LocalPort 443`) |
| „Docker kann Port 443 … nicht öffnen“ | Unter Windows reservierter Port, oder Docker ohne Rechte für Ports unter 1024 | Der Meldung folgen |
| „Hosts-Eintrag für … fehlt“ oder „zeigt auf …“ | Zeile fehlt, oder eine ältere Zeile gewinnt | Schritt 3; alte Zeilen mit diesen Namen entfernen. Windows: beide Hosts-Dateien |
| Browser zeigt eine fremde Seite oder findet die Adresse nicht | Name zeigt nicht auf deinen Rechner | Hosts-Eintrag prüfen, Browser neu starten. Bei einem Proxy die zwei Namen ausnehmen |
| Zertifikatswarnung | Zertifikat fehlt im Speicher **dieses Browsers**, Browser nicht neu gestartet, oder altes Zertifikat nach `setup --neu` | Schritt 3 für diesen Browser; alte Einträge löschen. **Warnung nicht wegklicken** |
| „nicht als vertrauenswürdig eingetragen“ | Schritt 3 fehlt | Die angezeigten Befehle ausführen |
| Zertifikat abgelaufen oder Einrichtung unvollständig | Älter als 90 Tage oder Dateien fehlen | `demo/demo.sh stop`, dann `demo/demo.sh setup --neu`, alte Stelle entfernen, neue eintragen |
| „Nach 120 s nicht bereit“ | Docker hat zu wenig Speicher oder Rechenzeit | Logauszug in der Meldung lesen, andere Programme beenden, erneut starten |
| Docker meldet „Pool overlaps“ | Das interne Netz 172.31.213.0/29 ist belegt | Andere erste drei Stellen setzen: `DEMO_IDP_NETZ=172.31.214 demo/demo.sh start` |

## Messwerte

Gemessen am **2026-12-30** auf dem Entwicklungsrechner: x86_64, 4 CPU-Kerne, 8 GB Arbeitsspeicher, Linux Mint 22.3,
Docker Engine 29.10.2. Zwei Läufe mit [pruefungen/messung.sh](pruefungen/messung.sh).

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
- **Nicht gemessen:** Laden mit Refresh (den gibt es noch nicht), Docker Desktop, macOS, Windows.
