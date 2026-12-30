# Plattformtest für Windows mit WSL2. In PowerShell in diesem Ordner starten:
#   powershell -ExecutionPolicy Bypass -File .\test-windows.ps1              Test ausführen
#   powershell -ExecutionPolicy Bypass -File .\test-windows.ps1 -Aufraeumen  Änderungen an Windows entfernen
# Läuft mit Windows PowerShell 5.1 und PowerShell 7. Änderungen am System erst nach Rückfrage.
param(
    [switch]$Aufraeumen,
    [int]$Wartezeit = 180,
    [string]$HostsDatei = "$env:SystemRoot\System32\drivers\etc\hosts"
)
# Meldungen von docker auf dem Fehlerkanal sind kein Abbruchgrund; geprüft wird immer der Exit-Code.
$ErrorActionPreference = 'Continue'
Set-Location -LiteralPath $PSScriptRoot

$Bild = 'devcafe-plattformtest'
$Cn = 'CN=DevCafe BFF Plattformtest (lokal)'
$Marke = '# bff-plattformtest'
$Eintrag = "127.0.0.1 app.example.com login.example.com $Marke"
$Lauf = Get-Date -Format 'yyyy-MM-dd_HHmmss'
$Csv = Join-Path (Join-Path $PSScriptRoot 'ergebnisse') "$Lauf-windows.csv"
$script:Fehler = 0
$script:BrowserOk = 0

# Docker Desktop stellt docker in Windows bereit. Sonst das docker in WSL2 verwenden;
# wsl übernimmt den aktuellen Ordner, deshalb genügen relative Pfade.
$script:UeberWsl = -not (Get-Command docker -ErrorAction SilentlyContinue)
function Invoke-Docker {
    if ($script:UeberWsl) { & wsl docker @args 2>&1 | ForEach-Object { "$_" } }
    else { & docker @args 2>&1 | ForEach-Object { "$_" } }
}

function Read-JaNein([string]$Text) { (Read-Host "$Text [j/N]") -match '^(j|ja)$' }

function Write-Ergebnis([string]$Pruefung, [string]$Ergebnis, [string]$Detail = '') {
    # Sofort speichern, damit auch ein Abbruch Spuren hinterlässt.
    $zusatz = ''
    if ($Detail) { $zusatz = " ($Detail)" }
    Write-Host ('  {0,-14} {1}{2}' -f $Ergebnis, $Pruefung, $zusatz)
    $felder = @((Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Pruefung, $Ergebnis, $Detail) |
        ForEach-Object { '"' + (($_ -replace '[\r\n]+', ' ') -replace '"', '""') + '"' }
    [IO.File]::AppendAllText($Csv, ($felder -join ';') + "`r`n", (New-Object Text.UTF8Encoding $false))
    if ($Ergebnis -eq 'FEHLSCHLAG') { $script:Fehler++ }
}

function Complete-Test {
    Write-Host ''
    if ($script:Fehler -gt 0) { Write-Ergebnis 'GESAMT' 'FEHLSCHLAG' "$($script:Fehler) Prüfung(en) fehlgeschlagen"; $code = 1 }
    elseif ($script:BrowserOk -eq 0) { Write-Ergebnis 'GESAMT' 'UNVOLLSTÄNDIG' 'kein Browser vollständig geprüft'; $code = 2 }
    else { Write-Ergebnis 'GESAMT' 'ERFOLG' "$($script:BrowserOk) Browser erfolgreich"; $code = 0 }
    Write-Host "`nProtokoll: $Csv"
    exit $code
}

function Open-Stammspeicher {
    # Nur der Speicher des angemeldeten Benutzers, nicht der des ganzen Rechners.
    $speicher = New-Object Security.Cryptography.X509Certificates.X509Store 'Root', 'CurrentUser'
    $speicher.Open('ReadWrite')
    $speicher
}

function Remove-Testzertifikat {
    $speicher = Open-Stammspeicher
    try {
        foreach ($z in @($speicher.Certificates | Where-Object { $_.Subject -eq $Cn })) { $speicher.Remove($z) }
        @($speicher.Certificates | Where-Object { $_.Subject -eq $Cn }).Count -eq 0
    } catch { $false } finally { $speicher.Close() }
}

function Invoke-AlsAdministrator([string]$Befehl) {
    # Nur dieser eine Befehl läuft mit Administratorrechten, nicht das ganze Skript.
    $kodiert = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($Befehl))
    try { Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList '-NoProfile', '-EncodedCommand', $kodiert -ErrorAction Stop }
    catch { Write-Host "  Nicht ausgeführt: $($_.Exception.Message)" }
}

function Test-HostsMarke { [bool](Select-String -LiteralPath $HostsDatei -SimpleMatch $Marke -Quiet) }

function Remove-HostsEintrag {
    if (-not (Test-HostsMarke)) { return $true }
    # Vorher sichern und nie eine leere Datei zurückschreiben.
    Invoke-AlsAdministrator (@"
`$ErrorActionPreference = 'Stop'
Copy-Item -LiteralPath '$HostsDatei' '$HostsDatei.bff-sicherung' -Force
`$z = @([IO.File]::ReadAllLines('$HostsDatei') | Where-Object { -not `$_.Contains('$Marke') })
if (`$z.Count -gt 0) { [IO.File]::WriteAllLines('$HostsDatei', [string[]]`$z) }
"@)
    -not (Test-HostsMarke)
}

function Remove-Alles {
    $ok = $true
    Invoke-Docker rm -f $Bild | Out-Null
    if (-not (Remove-Testzertifikat)) { Write-Host "  Bitte in certmgr.msc unter 'Vertrauenswürdige Stammzertifizierungsstellen' löschen: $Cn"; $ok = $false }
    if (-not (Remove-HostsEintrag)) { Write-Host "  Bitte die Zeile mit '$Marke' aus $HostsDatei entfernen."; $ok = $false }
    Invoke-Docker image inspect $Bild | Out-Null
    if ($LASTEXITCODE -eq 0) { Invoke-Docker image rm $Bild | Out-Null; if ($LASTEXITCODE -ne 0) { $ok = $false } }
    $ok
}

function Get-Testzertifikat([string]$Name) {
    $pem = (Invoke-Docker exec $Bild cat "/zert/$Name.crt") -join "`n"
    $basis64 = ($pem -replace '-----[A-Z ]+-----', '') -replace '\s', ''
    New-Object Security.Cryptography.X509Certificates.X509Certificate2 (, [Convert]::FromBase64String($basis64))
}

function Test-Kette($Zertifikat) {
    $kette = New-Object Security.Cryptography.X509Certificates.X509Chain
    $kette.ChainPolicy.RevocationMode = 'NoCheck' # Für das lokale Zertifikat gibt es keine Sperrliste.
    $gueltig = $kette.Build($Zertifikat)
    @{ Gueltig = $gueltig; Status = (@($kette.ChainStatus | ForEach-Object { "$($_.Status)" }) -join ', ') }
}

function Test-Hostname([string]$Name) {
    try { @([Net.Dns]::GetHostAddresses($Name) | ForEach-Object { "$_" }) -contains '127.0.0.1' } catch { $false }
}

function Get-Meldungen { @(Invoke-Docker logs $Bild | Where-Object { $_ -like 'MELDUNG|*' }) }

function Test-Browser([string]$Name, [string]$Exe) {
    $pfad = @(
        "$env:ProgramFiles\$Exe", "${env:ProgramFiles(x86)}\$Exe", "$env:LOCALAPPDATA\$Exe"
    ) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $pfad) { Write-Ergebnis "Browser $Name" 'ÜBERSPRUNGEN' 'nicht installiert'; return }
    Write-Host ''
    if (-not (Read-JaNein "$Name jetzt testen? (offene Fenster bleiben erhalten)")) { Write-Ergebnis "Browser $Name" 'ÜBERSPRUNGEN' 'auf Wunsch'; return }
    $vorher = @(Get-Meldungen).Count
    Start-Process -FilePath $pfad -ArgumentList 'https://app.example.com/'
    Write-Host "  Bitte im Browser auf 'Test starten' und dann auf 'Anmelden' klicken (höchstens $Wartezeit Sekunden) ..."
    $ende = (Get-Date).AddSeconds($Wartezeit)
    $zeile = $null
    while ((Get-Date) -lt $ende) {
        $alle = @(Get-Meldungen)
        if ($alle.Count -gt $vorher) { $zeile = $alle[-1]; break }
        Start-Sleep -Seconds 1
    }
    if (-not $zeile) { Write-Ergebnis "Browser $Name" 'FEHLSCHLAG' "keine Rückmeldung innerhalb von $Wartezeit Sekunden"; return }
    $warnung = 'nein'
    if (Read-JaNein "Kam in $Name eine Zertifikatswarnung?") { $warnung = 'ja' }
    $t = $zeile.Trim() -split '\|', 6
    $detail = "Warnung=$warnung, Login-Cookie=$($t[1]), Session-Cookie=$($t[2]), für JavaScript unsichtbar=$($t[3]), HTTPS sicher=$($t[4]), $($t[5])"
    if ("$warnung$($t[1])$($t[2])$($t[3])$($t[4])" -eq 'neinjajajaja') {
        Write-Ergebnis "Browser $Name" 'ERFOLG' $detail
        $script:BrowserOk++
    } else { Write-Ergebnis "Browser $Name" 'FEHLSCHLAG' $detail }
}

if ($Aufraeumen) {
    Write-Host 'Entferne Zertifikat, Hosts-Eintrag, Container und Image des Tests ...'
    if (Remove-Alles) { Write-Host 'Fertig.'; exit 0 }
    Write-Host 'Nicht alles entfernt, siehe oben.'; exit 1
}

New-Item -ItemType Directory -Force -Path (Split-Path $Csv) | Out-Null
[IO.File]::WriteAllText($Csv, "Zeit;Prüfung;Ergebnis;Detail`r`n", (New-Object Text.UTF8Encoding $true))
Write-Host "Plattformtest für die BFF-Demo. Alles wird in $Csv protokolliert.`n"

try {
    Write-Ergebnis 'System' 'INFO' "$([Environment]::OSVersion.VersionString), $env:PROCESSOR_ARCHITECTURE, PowerShell $($PSVersionTable.PSVersion)"

    # 1. Docker
    $version = (Invoke-Docker version --format '{{.Server.Version}}/{{.Server.Arch}}') -join ' '
    if ($LASTEXITCODE -ne 0) { Write-Ergebnis 'Docker läuft' 'FEHLSCHLAG' 'Docker Desktop oder Docker in WSL2 installieren und starten'; Complete-Test }
    $weg = 'in Windows'
    if ($script:UeberWsl) { $weg = 'über WSL2' }
    Write-Ergebnis 'Docker läuft' 'ERFOLG' "$version, aufgerufen $weg"

    # 2. Testserver bauen und starten
    Write-Host '  Baue den Testserver (beim ersten Mal mit Download) ...'
    $log = Invoke-Docker build -q -t $Bild server
    if ($LASTEXITCODE -ne 0) { Write-Ergebnis 'Testserver bauen' 'FEHLSCHLAG' ((@($log) | Select-Object -Last 3) -join ' '); Complete-Test }
    Write-Ergebnis 'Testserver bauen' 'ERFOLG'
    Invoke-Docker rm -f $Bild | Out-Null
    $log = Invoke-Docker run -d --name $Bild -p 127.0.0.1:443:443 $Bild
    if ($LASTEXITCODE -ne 0) { Write-Ergebnis 'Port 443 nutzbar' 'FEHLSCHLAG' ((@($log) | Where-Object { $_ -match 'error|already|denied' } | Select-Object -Last 1) -join ' '); Complete-Test }
    $bereit = $false
    foreach ($i in 1..30) {
        # Zuerst auf die Zertifikate im Container warten, dann den Port von Windows aus prüfen.
        Invoke-Docker exec $Bild test -f /run/nginx.pid | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $tcp = New-Object Net.Sockets.TcpClient
            try { $tcp.Connect('127.0.0.1', 443); $bereit = $true } catch { $bereit = $false } finally { $tcp.Close() }
            if ($bereit) { break }
        }
        Start-Sleep -Seconds 1
    }
    if (-not $bereit) { Write-Ergebnis 'Port 443 nutzbar' 'FEHLSCHLAG' 'Testserver ist von Windows aus nicht erreichbar'; Complete-Test }
    Write-Ergebnis 'Port 443 nutzbar' 'ERFOLG'

    # 3. Hostnamen
    if (-not ((Test-Hostname 'app.example.com') -and (Test-Hostname 'login.example.com'))) {
        Write-Host "`nDer Test braucht diese Zeile in ${HostsDatei}:`n  $Eintrag"
        if (Read-JaNein 'Jetzt eintragen? Windows fragt nach Administratorrechten.') {
            # Fehlt am Dateiende der Zeilenumbruch, zuerst einen ergänzen.
            Invoke-AlsAdministrator "`$n = [Environment]::NewLine; `$t = [IO.File]::ReadAllText('$HostsDatei'); if (`$t -and -not `$t.EndsWith([string][char]10)) { `$v = `$n } else { `$v = '' }; [IO.File]::AppendAllText('$HostsDatei', `$v + '$Eintrag' + `$n)"
            Start-Sleep -Seconds 2
        }
    }
    if ((Test-Hostname 'app.example.com') -and (Test-Hostname 'login.example.com')) { Write-Ergebnis 'Hostnamen zeigen auf diesen Rechner' 'ERFOLG' }
    else { Write-Ergebnis 'Hostnamen zeigen auf diesen Rechner' 'FEHLSCHLAG' "Eintrag in $HostsDatei fehlt oder wirkt nicht"; Complete-Test }

    # 4. Zertifikat
    Write-Host "`nDer Test braucht ein lokales Zertifikat. Es gilt 7 Tage und nur für app.example.com und login.example.com."
    if (Read-JaNein 'Als vertrauenswürdig eintragen? Windows zeigt danach eine Sicherheitsabfrage.') {
        Remove-Testzertifikat | Out-Null
        $speicher = Open-Stammspeicher
        try { $speicher.Add((Get-Testzertifikat 'ca')) } catch { Write-Host "  Nicht eingetragen: $($_.Exception.Message)" } finally { $speicher.Close() }
    }
    $kette = Test-Kette (Get-Testzertifikat 'server')
    if ($kette.Gueltig) {
        Write-Ergebnis 'Zertifikat wird vertraut' 'ERFOLG'
        $gegenprobe = Test-Kette (Get-Testzertifikat 'verboten')
        if ($gegenprobe.Gueltig) { Write-Ergebnis 'Fremder Name wird abgelehnt' 'FEHLSCHLAG' 'Windows beachtet die Einschränkung nicht' }
        else { Write-Ergebnis 'Fremder Name wird abgelehnt' 'ERFOLG' $gegenprobe.Status }
    } else {
        Write-Ergebnis 'Zertifikat wird vertraut' 'FEHLSCHLAG' $kette.Status
        Write-Ergebnis 'Fremder Name wird abgelehnt' 'ÜBERSPRUNGEN' 'ohne vertrautes Zertifikat nicht aussagekräftig'
    }

    # 5. Browser: Das Ergebnis meldet die Testseite selbst, das Skript liest es aus dem Log.
    Test-Browser 'Chrome' 'Google\Chrome\Application\chrome.exe'
    Test-Browser 'Edge' 'Microsoft\Edge\Application\msedge.exe'
    Test-Browser 'Firefox' 'Mozilla Firefox\firefox.exe'

    # 6. Rückbau
    Write-Host ''
    if (Read-JaNein 'Zertifikat, Hosts-Eintrag und Image jetzt wieder entfernen?') {
        if (Remove-Alles) { Write-Ergebnis 'Rückbau' 'ERFOLG' } else { Write-Ergebnis 'Rückbau' 'FEHLSCHLAG' 'siehe Hinweise oben' }
    } else { Write-Ergebnis 'Rückbau' 'ÜBERSPRUNGEN' 'später: test-windows.ps1 -Aufraeumen' }
    Complete-Test
} catch {
    # Ein unerwarteter Abbruch darf nie wie ein Erfolg aussehen.
    Write-Ergebnis 'Unerwarteter Fehler' 'FEHLSCHLAG' "$($_.Exception.Message) (Zeile $($_.InvocationInfo.ScriptLineNumber))"
    Complete-Test
} finally {
    Invoke-Docker rm -f $Bild | Out-Null
}
