# Bygger installationsfilen CardmarketShipping-<version>.msi i mappen $Ut. Kräver JDK 25 och WiX.
param([string]$Version, [string]$Ut = 'dist')
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true

$egen = (mvn -B help:evaluate '-Dexpression=project.version' -q -DforceStdout).Trim()
if (-not $Version) { $Version = $egen }
if ($Version -ne $egen) { mvn -B -q versions:set "-DnewVersion=$Version" -DgenerateBackupPoms=false }
try {
    mvn -B -q clean package -DskipTests
} finally {
    if ($Version -ne $egen) { mvn -B -q versions:set "-DnewVersion=$egen" -DgenerateBackupPoms=false }
}

$indata = Join-Path $env:RUNNER_TEMP "indata-$Version"
New-Item -ItemType Directory -Force $indata, $Ut | Out-Null
Copy-Item target/cardmarket-shipping.jar $indata

# Uppgraderings-id:t får aldrig ändras: det är så Windows vet att en ny version ersätter den gamla.
jpackage --type msi `
    --input $indata --main-jar cardmarket-shipping.jar `
    --name 'Cardmarket Shipping' --app-version $Version `
    --vendor 'Mythic Market' --description 'Cardmarket Shipping' `
    --icon packaging/CardmarketShipping.ico `
    --java-options '-Dfile.encoding=UTF-8' `
    --java-options '--enable-native-access=ALL-UNNAMED' `
    --java-options '-Xmx256m' `
    --win-per-user-install --win-menu --win-shortcut `
    --win-upgrade-uuid '6d0a4f2e-6c0f-4d0e-9a57-2f1d1c5b8e43' `
    --dest $Ut
Move-Item -Force (Join-Path $Ut "Cardmarket Shipping-$Version.msi") (Join-Path $Ut "CardmarketShipping-$Version.msi")
