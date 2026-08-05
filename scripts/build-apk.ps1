$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$sdk = Join-Path $projectRoot '.tools\android-sdk'
$jdk = 'C:\Program Files\Java\jdk-21'

if (-not (Test-Path -LiteralPath $sdk)) { throw 'No se encontró Android SDK en .tools\android-sdk.' }
if (-not (Test-Path -LiteralPath $jdk)) { throw 'No se encontró JDK 21 en C:\Program Files\Java\jdk-21.' }

$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_HOME = $sdk
$env:JAVA_HOME = $jdk
$localProperties = "sdk.dir=$($sdk.Replace('\', '\\'))"
Set-Content -LiteralPath (Join-Path $projectRoot 'androidApp\local.properties') -Value $localProperties -Encoding ascii

Set-Location -LiteralPath $projectRoot
& .\gradlew.bat :androidApp:assembleDebug
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "APK creado en $projectRoot\androidApp\build\outputs\apk\debug\androidApp-debug.apk"
