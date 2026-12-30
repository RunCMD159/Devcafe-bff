# Plattformtest für macOS und Windows

Prüft auf deinem Gerät, ob die riskanten Voraussetzungen der BFF-Demo funktionieren: Hostnamen, lokales Zertifikat, Port 443 und Cookies im Browser. Ein kleiner Testserver ersetzt dabei BFF und Identity Server. Der Test zeigt also noch nicht, dass die fertige Demo läuft.

## Vorbereitung
- Docker installieren und starten. Unter Windows geht Docker Desktop oder Docker in WSL2.
- Diesen Ordner vollständig auf das Gerät kopieren.
- Beim ersten Lauf ist eine Internetverbindung nötig.

## Test starten
**macOS**, im Terminal in diesem Ordner:

```sh
bash test-mac.sh
```

**Windows**, in PowerShell in diesem Ordner, nicht in WSL:

```powershell
powershell -ExecutionPolicy Bypass -File .\test-windows.ps1
```

Das Skript führt durch den Test. In jedem Browser klickst du auf „Test starten“ und dann auf „Anmelden“. Das Ergebnis überträgt die Seite selbst, du beantwortest nur, ob eine Zertifikatswarnung kam.

## Ergebnis
Jeder Lauf schreibt eine Datei nach `ergebnisse/`, die sich mit Excel öffnen lässt. Die Zeile `GESAMT` ist entscheidend:

| Ergebnis | Exit-Code | Bedeutung |
|---|---|---|
| `ERFOLG` | 0 | Keine Prüfung fehlgeschlagen, mindestens ein Browser vollständig geprüft |
| `FEHLSCHLAG` | 1 | Mindestens eine Prüfung fehlgeschlagen; Ursache steht in der Spalte `Detail` |
| `UNVOLLSTÄNDIG` | 2 | Kein Browser geprüft |

Safari wird mitgetestet, ist aber nicht zugesichert: Ein Problem dort steht als `HINWEIS` im Protokoll und zählt nicht als Fehlschlag. Die Dateien enthalten Zeit, Betriebssystem und Browserversion, aber keine Namen. Kopiere sie zurück in diesen Ordner im Repository.

## Was am Gerät geändert wird
Jede Änderung geschieht erst nach deiner Zustimmung.

| Änderung | Zweck | Wirkung |
|---|---|---|
| Zeile in der Hosts-Datei (Administratorrechte) | `app.example.com` und `login.example.com` zeigen auf dein Gerät | Die echten Adressen unter diesen zwei Namen sind solange nicht erreichbar |
| Zertifikat im Speicher deines Benutzers | HTTPS ohne Warnung | Gilt 7 Tage und nur für die zwei Namen; der Schlüssel zum Ausstellen weiterer Zertifikate ist gelöscht |
| Docker-Image | Testserver | Nur lokal erreichbar |

Am Ende bietet das Skript an, alles zu entfernen. Später geht das so:

```sh
bash test-mac.sh aufraeumen
```

```powershell
powershell -ExecutionPolicy Bypass -File .\test-windows.ps1 -Aufraeumen
```

Von der Hosts-Datei bleibt eine Sicherung mit der Endung `.bff-sicherung` daneben liegen.
