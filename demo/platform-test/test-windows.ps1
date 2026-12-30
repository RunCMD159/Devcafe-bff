# Platform test for Windows with WSL2. Start in PowerShell in this folder:
#   powershell -ExecutionPolicy Bypass -File .\test-windows.ps1           run the test
#   powershell -ExecutionPolicy Bypass -File .\test-windows.ps1 -Cleanup  remove the changes to Windows
# Runs with Windows PowerShell 5.1 and PowerShell 7. Changes to the system only after asking.
param(
    [switch]$Cleanup,
    [int]$WaitSeconds = 180,
    [string]$HostsFile = "$env:SystemRoot\System32\drivers\etc\hosts"
)
# Messages from docker on the error stream are no reason to abort; the exit code is always what gets checked.
$ErrorActionPreference = 'Continue'
Set-Location -LiteralPath $PSScriptRoot

$Image = 'devcafe-platform-test'
$Cn = 'CN=DevCafe BFF Platform Test (local)'
$Marker = '# bff-platform-test'
$Entry = "127.0.0.1 app.example.com login.example.com $Marker"
$RunId = Get-Date -Format 'yyyy-MM-dd_HHmmss'
$Csv = Join-Path (Join-Path $PSScriptRoot 'results') "$RunId-windows.csv"
$script:Failures = 0
$script:BrowsersOk = 0

# Docker Desktop provides docker in Windows. Otherwise use the docker in WSL2;
# wsl takes over the current folder, so relative paths are sufficient.
$script:UseWsl = -not (Get-Command docker -ErrorAction SilentlyContinue)
function Invoke-Docker {
    if ($script:UseWsl) { & wsl docker @args 2>&1 | ForEach-Object { "$_" } }
    else { & docker @args 2>&1 | ForEach-Object { "$_" } }
}

function Read-YesNo([string]$Text) { (Read-Host "$Text [j/N]") -match '^(j|ja)$' }

function Write-Result([string]$Check, [string]$Result, [string]$Detail = '') {
    # Save immediately so that an abort leaves traces too.
    $suffix = ''
    if ($Detail) { $suffix = " ($Detail)" }
    Write-Host ('  {0,-14} {1}{2}' -f $Result, $Check, $suffix)
    $fields = @((Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Check, $Result, $Detail) |
        ForEach-Object { '"' + (($_ -replace '[\r\n]+', ' ') -replace '"', '""') + '"' }
    [IO.File]::AppendAllText($Csv, ($fields -join ';') + "`r`n", (New-Object Text.UTF8Encoding $false))
    if ($Result -eq 'FEHLSCHLAG') { $script:Failures++ }
}

function Complete-Test {
    Write-Host ''
    if ($script:Failures -gt 0) { Write-Result 'GESAMT' 'FEHLSCHLAG' "$($script:Failures) Prüfung(en) fehlgeschlagen"; $code = 1 }
    elseif ($script:BrowsersOk -eq 0) { Write-Result 'GESAMT' 'UNVOLLSTÄNDIG' 'kein Browser vollständig geprüft'; $code = 2 }
    else { Write-Result 'GESAMT' 'ERFOLG' "$($script:BrowsersOk) Browser erfolgreich"; $code = 0 }
    Write-Host "`nProtokoll: $Csv"
    exit $code
}

function Open-RootStore {
    # Only the signed-in user's store, not the machine-wide one.
    $store = New-Object Security.Cryptography.X509Certificates.X509Store 'Root', 'CurrentUser'
    $store.Open('ReadWrite')
    $store
}

function Remove-TestCertificate {
    $store = Open-RootStore
    try {
        foreach ($c in @($store.Certificates | Where-Object { $_.Subject -eq $Cn })) { $store.Remove($c) }
        @($store.Certificates | Where-Object { $_.Subject -eq $Cn }).Count -eq 0
    } catch { $false } finally { $store.Close() }
}

function Invoke-AsAdministrator([string]$Command) {
    # Only this one command runs with administrator rights, not the whole script.
    $encoded = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($Command))
    try { Start-Process powershell -Verb RunAs -Wait -WindowStyle Hidden -ArgumentList '-NoProfile', '-EncodedCommand', $encoded -ErrorAction Stop }
    catch { Write-Host "  Nicht ausgeführt: $($_.Exception.Message)" }
}

function Test-HostsMarker { [bool](Select-String -LiteralPath $HostsFile -SimpleMatch $Marker -Quiet) }

function Remove-HostsEntry {
    if (-not (Test-HostsMarker)) { return $true }
    # Back up first and never write back an empty file.
    Invoke-AsAdministrator (@"
`$ErrorActionPreference = 'Stop'
Copy-Item -LiteralPath '$HostsFile' '$HostsFile.bff-backup' -Force
`$lines = @([IO.File]::ReadAllLines('$HostsFile') | Where-Object { -not `$_.Contains('$Marker') })
if (`$lines.Count -gt 0) { [IO.File]::WriteAllLines('$HostsFile', [string[]]`$lines) }
"@)
    -not (Test-HostsMarker)
}

function Remove-All {
    $ok = $true
    Invoke-Docker rm -f $Image | Out-Null
    if (-not (Remove-TestCertificate)) { Write-Host "  Bitte in certmgr.msc unter 'Vertrauenswürdige Stammzertifizierungsstellen' löschen: $Cn"; $ok = $false }
    if (-not (Remove-HostsEntry)) { Write-Host "  Bitte die Zeile mit '$Marker' aus $HostsFile entfernen."; $ok = $false }
    Invoke-Docker image inspect $Image | Out-Null
    if ($LASTEXITCODE -eq 0) { Invoke-Docker image rm $Image | Out-Null; if ($LASTEXITCODE -ne 0) { $ok = $false } }
    $ok
}

function Get-TestCertificate([string]$Name) {
    $pem = (Invoke-Docker exec $Image cat "/zert/$Name.crt") -join "`n"
    $base64 = ($pem -replace '-----[A-Z ]+-----', '') -replace '\s', ''
    New-Object Security.Cryptography.X509Certificates.X509Certificate2 (, [Convert]::FromBase64String($base64))
}

function Test-Chain($Certificate) {
    $chain = New-Object Security.Cryptography.X509Certificates.X509Chain
    $chain.ChainPolicy.RevocationMode = 'NoCheck' # There is no revocation list for the local certificate.
    $valid = $chain.Build($Certificate)
    @{ Valid = $valid; Status = (@($chain.ChainStatus | ForEach-Object { "$($_.Status)" }) -join ', ') }
}

function Test-Hostname([string]$Name) {
    try { @([Net.Dns]::GetHostAddresses($Name) | ForEach-Object { "$_" }) -contains '127.0.0.1' } catch { $false }
}

function Get-Reports { @(Invoke-Docker logs $Image | Where-Object { $_ -like 'REPORT|*' }) }

function Test-Browser([string]$Name, [string]$Exe) {
    $exePath = @(
        "$env:ProgramFiles\$Exe", "${env:ProgramFiles(x86)}\$Exe", "$env:LOCALAPPDATA\$Exe"
    ) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $exePath) { Write-Result "Browser $Name" 'ÜBERSPRUNGEN' 'nicht installiert'; return }
    Write-Host ''
    if (-not (Read-YesNo "$Name jetzt testen? (offene Fenster bleiben erhalten)")) { Write-Result "Browser $Name" 'ÜBERSPRUNGEN' 'auf Wunsch'; return }
    $before = @(Get-Reports).Count
    Start-Process -FilePath $exePath -ArgumentList 'https://app.example.com/'
    Write-Host "  Bitte im Browser auf 'Test starten' und dann auf 'Anmelden' klicken (höchstens $WaitSeconds Sekunden) ..."
    $deadline = (Get-Date).AddSeconds($WaitSeconds)
    $line = $null
    while ((Get-Date) -lt $deadline) {
        $all = @(Get-Reports)
        if ($all.Count -gt $before) { $line = $all[-1]; break }
        Start-Sleep -Seconds 1
    }
    if (-not $line) { Write-Result "Browser $Name" 'FEHLSCHLAG' "keine Rückmeldung innerhalb von $WaitSeconds Sekunden"; return }
    $warning = 'nein'
    if (Read-YesNo "Kam in $Name eine Zertifikatswarnung?") { $warning = 'ja' }
    $t = $line.Trim() -split '\|', 6
    $detail = "Warnung=$warning, Login-Cookie=$($t[1]), Session-Cookie=$($t[2]), für JavaScript unsichtbar=$($t[3]), HTTPS sicher=$($t[4]), $($t[5])"
    if ("$warning$($t[1])$($t[2])$($t[3])$($t[4])" -eq 'neinjajajaja') {
        Write-Result "Browser $Name" 'ERFOLG' $detail
        $script:BrowsersOk++
    } else { Write-Result "Browser $Name" 'FEHLSCHLAG' $detail }
}

if ($Cleanup) {
    Write-Host 'Entferne Zertifikat, Hosts-Eintrag, Container und Image des Tests ...'
    if (Remove-All) { Write-Host 'Fertig.'; exit 0 }
    Write-Host 'Nicht alles entfernt, siehe oben.'; exit 1
}

New-Item -ItemType Directory -Force -Path (Split-Path $Csv) | Out-Null
[IO.File]::WriteAllText($Csv, "Zeit;Prüfung;Ergebnis;Detail`r`n", (New-Object Text.UTF8Encoding $true))
Write-Host "Plattformtest für die BFF-Demo. Alles wird in $Csv protokolliert.`n"

try {
    Write-Result 'System' 'INFO' "$([Environment]::OSVersion.VersionString), $env:PROCESSOR_ARCHITECTURE, PowerShell $($PSVersionTable.PSVersion)"

    # 1. Docker
    $version = (Invoke-Docker version --format '{{.Server.Version}}/{{.Server.Arch}}') -join ' '
    if ($LASTEXITCODE -ne 0) { Write-Result 'Docker läuft' 'FEHLSCHLAG' 'Docker Desktop oder Docker in WSL2 installieren und starten'; Complete-Test }
    $via = 'in Windows'
    if ($script:UseWsl) { $via = 'über WSL2' }
    Write-Result 'Docker läuft' 'ERFOLG' "$version, aufgerufen $via"

    # 2. Build and start the test server
    Write-Host '  Baue den Testserver (beim ersten Mal mit Download) ...'
    $log = Invoke-Docker build -q -t $Image server
    if ($LASTEXITCODE -ne 0) { Write-Result 'Testserver bauen' 'FEHLSCHLAG' ((@($log) | Select-Object -Last 3) -join ' '); Complete-Test }
    Write-Result 'Testserver bauen' 'ERFOLG'
    Invoke-Docker rm -f $Image | Out-Null
    $log = Invoke-Docker run -d --name $Image -p 127.0.0.1:443:443 $Image
    if ($LASTEXITCODE -ne 0) { Write-Result 'Port 443 nutzbar' 'FEHLSCHLAG' ((@($log) | Where-Object { $_ -match 'error|already|denied' } | Select-Object -Last 1) -join ' '); Complete-Test }
    $ready = $false
    foreach ($i in 1..30) {
        # First wait for the certificates in the container, then check the port from Windows.
        Invoke-Docker exec $Image test -f /run/nginx.pid | Out-Null
        if ($LASTEXITCODE -eq 0) {
            $tcp = New-Object Net.Sockets.TcpClient
            try { $tcp.Connect('127.0.0.1', 443); $ready = $true } catch { $ready = $false } finally { $tcp.Close() }
            if ($ready) { break }
        }
        Start-Sleep -Seconds 1
    }
    if (-not $ready) { Write-Result 'Port 443 nutzbar' 'FEHLSCHLAG' 'Testserver ist von Windows aus nicht erreichbar'; Complete-Test }
    Write-Result 'Port 443 nutzbar' 'ERFOLG'

    # 3. Hostnames
    if (-not ((Test-Hostname 'app.example.com') -and (Test-Hostname 'login.example.com'))) {
        Write-Host "`nDer Test braucht diese Zeile in ${HostsFile}:`n  $Entry"
        if (Read-YesNo 'Jetzt eintragen? Windows fragt nach Administratorrechten.') {
            # If the file does not end with a newline, add one first.
            Invoke-AsAdministrator "`$n = [Environment]::NewLine; `$t = [IO.File]::ReadAllText('$HostsFile'); if (`$t -and -not `$t.EndsWith([string][char]10)) { `$v = `$n } else { `$v = '' }; [IO.File]::AppendAllText('$HostsFile', `$v + '$Entry' + `$n)"
            Start-Sleep -Seconds 2
        }
    }
    if ((Test-Hostname 'app.example.com') -and (Test-Hostname 'login.example.com')) { Write-Result 'Hostnamen zeigen auf diesen Rechner' 'ERFOLG' }
    else { Write-Result 'Hostnamen zeigen auf diesen Rechner' 'FEHLSCHLAG' "Eintrag in $HostsFile fehlt oder wirkt nicht"; Complete-Test }

    # 4. Certificate
    Write-Host "`nDer Test braucht ein lokales Zertifikat. Es gilt 7 Tage und nur für app.example.com und login.example.com."
    if (Read-YesNo 'Als vertrauenswürdig eintragen? Windows zeigt danach eine Sicherheitsabfrage.') {
        Remove-TestCertificate | Out-Null
        $store = Open-RootStore
        try { $store.Add((Get-TestCertificate 'ca')) } catch { Write-Host "  Nicht eingetragen: $($_.Exception.Message)" } finally { $store.Close() }
    }
    $chain = Test-Chain (Get-TestCertificate 'server')
    if ($chain.Valid) {
        Write-Result 'Zertifikat wird vertraut' 'ERFOLG'
        $counterCheck = Test-Chain (Get-TestCertificate 'forbidden')
        if ($counterCheck.Valid) { Write-Result 'Fremder Name wird abgelehnt' 'FEHLSCHLAG' 'Windows beachtet die Einschränkung nicht' }
        else { Write-Result 'Fremder Name wird abgelehnt' 'ERFOLG' $counterCheck.Status }
    } else {
        Write-Result 'Zertifikat wird vertraut' 'FEHLSCHLAG' $chain.Status
        Write-Result 'Fremder Name wird abgelehnt' 'ÜBERSPRUNGEN' 'ohne vertrautes Zertifikat nicht aussagekräftig'
    }

    # 5. Browsers: the test page reports the result itself, the script reads it from the log.
    Test-Browser 'Chrome' 'Google\Chrome\Application\chrome.exe'
    Test-Browser 'Edge' 'Microsoft\Edge\Application\msedge.exe'
    Test-Browser 'Firefox' 'Mozilla Firefox\firefox.exe'

    # 6. Teardown
    Write-Host ''
    if (Read-YesNo 'Zertifikat, Hosts-Eintrag und Image jetzt wieder entfernen?') {
        if (Remove-All) { Write-Result 'Rückbau' 'ERFOLG' } else { Write-Result 'Rückbau' 'FEHLSCHLAG' 'siehe Hinweise oben' }
    } else { Write-Result 'Rückbau' 'ÜBERSPRUNGEN' 'später: test-windows.ps1 -Cleanup' }
    Complete-Test
} catch {
    # An unexpected abort must never look like a success.
    Write-Result 'Unerwarteter Fehler' 'FEHLSCHLAG' "$($_.Exception.Message) (Zeile $($_.InvocationInfo.ScriptLineNumber))"
    Complete-Test
} finally {
    Invoke-Docker rm -f $Image | Out-Null
}
