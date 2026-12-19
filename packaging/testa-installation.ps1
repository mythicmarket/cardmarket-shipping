# Provar installationsfilen som en användare: installera, starta, hämta gamla inställningar, boka en etikett mot en
# låtsad PostNord, uppdatera med knappen och avinstallera. Körs på GitHubs engångsmaskin, aldrig på en riktig dator:
# den skriver i Downloads\CardmarketShipping och installerar och avinstallerar programmet.
param([string]$Nu, [string]$NuVersion, [string]$Nasta, [string]$NastaVersion)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'Bara för GitHub Actions.' }

$api = 'http://localhost:8081/api/app'
$rubrik = @{ 'X-Cardmarket-Shipping' = '1' }
$exe = "$env:LOCALAPPDATA\Cardmarket Shipping\Cardmarket Shipping.exe"
$data = "$env:APPDATA\CardmarketShipping"

function Kolla($vad, $sant) {
    if (-not $sant) { throw "FEL: $vad" }
    Write-Host "ok   $vad"
}
function Vanta($vad, $sekunder, [scriptblock]$villkor) {
    $slut = (Get-Date).AddSeconds($sekunder)
    while ((Get-Date) -lt $slut) {
        try { if (& $villkor) { Write-Host "ok   $vad"; return } } catch { }
        Start-Sleep -Milliseconds 500
    }
    throw "FEL: $vad (väntade $sekunder s)"
}
function Msi($argument) { (Start-Process msiexec -ArgumentList $argument -Wait -PassThru).ExitCode }
function Status { Invoke-RestMethod "$api/status" }

# Den gamla versionens mapp, med påhittade uppgifter
$gammal = "$env:USERPROFILE\Downloads\CardmarketShipping"
New-Item -ItemType Directory -Force $gammal | Out-Null
Set-Content "$gammal\.env" -Encoding utf8 -Value @(
    '# Testuppgifter', 'POSTNORD_API_KEY=testnyckel', 'POSTNORD_ISSUER_CODE=Z12', 'POSTNORD_CUSTOMER_NUMBER=1',
    'POSTNORD_APPLICATION_ID=1438', 'POSTNORD_URL=http://127.0.0.1:8099/postnord?apikey=', 'POSTNORD_URL_PARAMS=',
    'POSTNORD_TEST_MODE=true', 'SENDER_NAME=Åkes Örebrokort', 'SENDER_STREET=Gatan 1', 'SENDER_ZIP_CODE=111 11',
    'SENDER_CITY=Örebro', 'PRINTER_ENABLED=true', 'PRINTER_NAME=Finns Inte')

# Låtsad GitHub och PostNord
$mapp = New-Item -ItemType Directory -Force "$env:RUNNER_TEMP\lats"
Copy-Item $Nasta "$mapp\nasta.msi"
$summa = (Get-FileHash $Nasta -Algorithm SHA256).Hash.ToLower()
function Slapp($sha) {
    @{ tag_name = "v$NastaVersion"; body = '- Provsläpp'; assets = @(@{ name = "CardmarketShipping-$NastaVersion.msi"
        browser_download_url = 'http://127.0.0.1:8099/nasta.msi'; digest = "sha256:$sha"; size = (Get-Item $Nasta).Length }) } |
        ConvertTo-Json -Depth 5 | Set-Content "$mapp\latest.json"
}
$server = Start-Process python -ArgumentList "packaging\latsasserver.py `"$mapp`"" -PassThru
$env:APP_RELEASE_URL = 'http://127.0.0.1:8099/latest.json'

try {
    Kolla 'installeras' ((Msi "/i `"$Nu`" /qn /l*v `"$env:RUNNER_TEMP\installera.log`"") -eq 0)
    Kolla 'ligger i användarens programmapp' (Test-Path $exe)
    Kolla 'finns i startmenyn' ([bool](Get-ChildItem "$env:APPDATA\Microsoft\Windows\Start Menu\Programs" -Recurse -Filter 'Cardmarket Shipping.lnk'))

    Start-Process $exe
    Vanta 'startar och svarar' 60 { (Invoke-RestMethod "$api/ping") -eq 'cardmarket-shipping' }
    Kolla "är version $NuVersion" ((Status).update.currentVersion -eq $NuVersion)
    $adresser = (Get-NetTCPConnection -LocalPort 8081 -State Listen).LocalAddress
    Kolla "lyssnar bara på den egna datorn ($adresser)" (-not ($adresser | Where-Object { $_ -notin '127.0.0.1', '::1' }))
    $sida = Invoke-RestMethod "$api/settings"
    Kolla 'hämtade gamla inställningar, med å och ö' ($sida.settings.senderName -ceq 'Åkes Örebrokort')
    Kolla 'visar aldrig API-nyckeln' ($sida.settings.apiKeySet -and -not $sida.settings.apiKey)
    Vanta 'startar med datorn' 10 { (Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run').CardmarketShipping -eq "`"$exe`" --background" }

    # Fönstret, till granskning
    Vanta 'öppnar fönstret' 30 { Get-Process msedge -ErrorAction Stop | Where-Object MainWindowTitle -eq 'Cardmarket Shipping' }
    Start-Process $exe
    Start-Sleep 5
    $fonster = @(Get-Process msedge | Where-Object MainWindowTitle -eq 'Cardmarket Shipping')
    $program = @(Get-NetTCPConnection -LocalPort 8081 -State Listen | Select-Object -Unique OwningProcess)
    Kolla 'en andra start öppnar inget andra program' ($program.Count -eq 1 -and $fonster.Count -eq 1)

    $order = @{ buyerName = 'Testa Testsson'; street = 'Gatan 2'; postalCode = '22222'; city = 'Lund'; countryName = 'Sweden'
        orderId = '42'; weightGrams = 50; serviceType = 'Priority Letter' } | ConvertTo-Json
    $svar = Invoke-WebRequest 'http://localhost:8081/api/labels/generate' -Method Post -ContentType 'application/json; charset=utf-8' `
        -Body $order -Headers @{ 'X-Userscript-Version' = '1.17' } -UseBasicParsing
    Kolla 'bokar en etikett och skickar den vidare när skrivaren saknas' ($svar.StatusCode -eq 200 -and $svar.RawContentLength -gt 10)
    $etikett = (Status).labels[0]
    Kolla 'etiketten finns i listan med skrivarfelet' ($etikett.recipient -eq 'Testa Testsson' -and $etikett.outcome -eq 'SENT_TO_BROWSER' -and $etikett.error -match 'Finns Inte')
    Kolla 'vet userscriptets version' ((Status).userscript.installed -eq '1.17')

    Add-Type -AssemblyName System.Windows.Forms, System.Drawing
    Start-Sleep 3
    $yta = [System.Windows.Forms.Screen]::PrimaryScreen.Bounds
    $bild = New-Object System.Drawing.Bitmap $yta.Width, $yta.Height
    [System.Drawing.Graphics]::FromImage($bild).CopyFromScreen(0, 0, 0, 0, $bild.Size)
    $bild.Save("$env:RUNNER_TEMP\fonster.png")

    Slapp ('0' * 64)
    Invoke-RestMethod "$api/update/check" -Method Post -Headers $rubrik | Out-Null
    Invoke-RestMethod "$api/update/install" -Method Post -Headers $rubrik | Out-Null
    Vanta 'vägrar installera en fil med fel kontrollsumma' 60 { (Status).update.error -match 'stämmer inte' }

    Slapp $summa
    $hittad = Invoke-RestMethod "$api/update/check" -Method Post -Headers $rubrik
    Kolla 'hittar nästa version' ($hittad.update.available -eq $NastaVersion -and $hittad.update.canInstall)
    Invoke-RestMethod "$api/update/install" -Method Post -Headers $rubrik | Out-Null
    $start = Get-Date
    Vanta 'stänger sig själv inom några sekunder' 15 { -not (Get-Process 'Cardmarket Shipping' -ErrorAction SilentlyContinue) }
    Write-Host "     stängt efter $([int]((Get-Date) - $start).TotalSeconds) s"
    Vanta "uppdaterar sig till $NastaVersion och startar igen" 240 { (Status).update.currentVersion -eq $NastaVersion }
    Write-Host "     det tog $([int]((Get-Date) - $start).TotalSeconds) s"
    $efter = Status
    Kolla 'inget uppdateringsfel visas' (-not $efter.update.error)
    Kolla 'historiken finns kvar' ($efter.labels[0].orderId -eq '42')
    Kolla 'inställningarna finns kvar' ((Invoke-RestMethod "$api/settings").settings.senderName -ceq 'Åkes Örebrokort')
    $installerade = @(Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*',
        'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\*' -ErrorAction SilentlyContinue | Where-Object DisplayName -eq 'Cardmarket Shipping')
    Kolla "bara en version är installerad ($($installerade.DisplayVersion))" ($installerade.Count -eq 1 -and $installerade[0].DisplayVersion -eq $NastaVersion)

    Get-Process 'Cardmarket Shipping' | Stop-Process -Force
    Start-Sleep 2
    Kolla 'avinstalleras' ((Msi "/x `"$Nasta`" /qn") -eq 0 -and -not (Test-Path $exe))
    Kolla 'inställningarna ligger kvar efter avinstallation' (Test-Path "$data\.env")
    Write-Host 'Allt klart.'
} finally {
    Stop-Process -Id $server.Id -ErrorAction SilentlyContinue
    New-Item -ItemType Directory -Force "$env:RUNNER_TEMP\spar" | Out-Null
    Copy-Item "$env:RUNNER_TEMP\fonster.png", "$env:RUNNER_TEMP\installera.log", "$data\logs\*", "$data\uppdatering\*.log", "$data\uppdatering\*.cmd" "$env:RUNNER_TEMP\spar" -ErrorAction SilentlyContinue
}
