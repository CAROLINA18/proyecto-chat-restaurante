$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$jdk = 'C:\Program Files\Java\jdk-21'
$jpackage = Join-Path $jdk 'bin\jpackage.exe'
$distributionLib = Join-Path $projectRoot 'server\build\install\server\lib'
$templateRoot = Join-Path $projectRoot 'deploy\windows-server'
$distRoot = Join-Path $projectRoot 'dist'
$packageRoot = Join-Path $distRoot 'KevinPizza-Servidor-Windows'
$appRoot = Join-Path $packageRoot 'app'
$zipPath = Join-Path $distRoot 'KevinPizza-Servidor-Windows.zip'

if (-not (Test-Path -LiteralPath $jpackage)) { throw "No se encontro jpackage en $jpackage" }
if (-not (Test-Path -LiteralPath (Join-Path $projectRoot '.tools\ngrok\ngrok.exe'))) { throw 'Falta .tools\ngrok\ngrok.exe.' }

Set-Location -LiteralPath $projectRoot
& .\gradlew.bat :server:installDist
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

New-Item -ItemType Directory -Force -Path $distRoot | Out-Null
$packageResolved = [System.IO.Path]::GetFullPath($packageRoot)
$distResolved = [System.IO.Path]::GetFullPath($distRoot).TrimEnd('\') + '\'
if (-not $packageResolved.StartsWith($distResolved, [System.StringComparison]::OrdinalIgnoreCase)) { throw 'Ruta de paquete invalida.' }
if (Test-Path -LiteralPath $packageResolved) { Remove-Item -LiteralPath $packageResolved -Recurse -Force }
if (Test-Path -LiteralPath $zipPath) { Remove-Item -LiteralPath $zipPath -Force }
New-Item -ItemType Directory -Force -Path $packageResolved | Out-Null

& $jpackage --type app-image --name KevinPizzaServer --input $distributionLib --main-jar 'server-1.0.0.jar' --main-class 'co.kevinspizza.server.MainKt' --dest $appRoot --win-console
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Copy-Item -LiteralPath (Join-Path $projectRoot 'server\config') -Destination (Join-Path $packageResolved 'config') -Recurse -Force
New-Item -ItemType Directory -Force -Path (Join-Path $packageResolved 'tools') | Out-Null
Copy-Item -LiteralPath (Join-Path $projectRoot '.tools\ngrok\ngrok.exe') -Destination (Join-Path $packageResolved 'tools\ngrok.exe') -Force
Copy-Item -LiteralPath (Join-Path $projectRoot '.env.example') -Destination (Join-Path $packageResolved '.env.example') -Force
Get-ChildItem -LiteralPath $templateRoot -File | ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $packageResolved $_.Name) -Force }
New-Item -ItemType Directory -Force -Path (Join-Path $packageResolved 'data') | Out-Null

Compress-Archive -LiteralPath $packageResolved -DestinationPath $zipPath -CompressionLevel Optimal
Write-Output "PAQUETE=$zipPath"
