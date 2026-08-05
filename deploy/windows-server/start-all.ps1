$ErrorActionPreference = 'Stop'

$serverRoot = $PSScriptRoot
$envFile = Join-Path $serverRoot '.env'
$runtime = Join-Path $serverRoot '.runtime'
$serverExe = Join-Path $serverRoot 'app\KevinPizzaServer\KevinPizzaServer.exe'
$ngrokExe = Join-Path $serverRoot 'tools\ngrok.exe'
$ngrokConfig = Join-Path $runtime 'ngrok.yml'
$domain = 'https://refinery-splurge-catchable.ngrok-free.dev'

if (-not (Test-Path -LiteralPath $envFile)) { throw "Falta $envFile. Copie el archivo .env del servidor anterior." }
if (-not (Test-Path -LiteralPath $serverExe)) { throw "Falta $serverExe. Vuelva a extraer el paquete." }
if (-not (Test-Path -LiteralPath $ngrokExe)) { throw "Falta $ngrokExe. Vuelva a extraer el paquete." }
if (-not (Test-Path -LiteralPath $ngrokConfig)) { throw "Falta $ngrokConfig. Ejecute primero install.ps1." }

New-Item -ItemType Directory -Force -Path $runtime | Out-Null
Get-Content -LiteralPath $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith('#') -and $line.Contains('=')) {
        $parts = $line.Split('=', 2)
        [Environment]::SetEnvironmentVariable($parts[0].Trim(), $parts[1].Trim(), 'Process')
    }
}
$env:APP_ROOT = $serverRoot

$localReady = $false
try { $localReady = (Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 3).status -eq 'ok' } catch {}
if (-not $localReady) {
    $serverOut = Join-Path $runtime 'server.out.log'
    $serverErr = Join-Path $runtime 'server.err.log'
    $serverProcess = Start-Process -FilePath $serverExe -WorkingDirectory $serverRoot -WindowStyle Hidden -RedirectStandardOutput $serverOut -RedirectStandardError $serverErr -PassThru
    Set-Content -LiteralPath (Join-Path $runtime 'server.pid') -Value $serverProcess.Id -Encoding ascii
    $deadline = (Get-Date).AddSeconds(45)
    do {
        Start-Sleep -Milliseconds 750
        try { $localReady = (Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 2).status -eq 'ok' } catch { $localReady = $false }
    } while (-not $localReady -and (Get-Date) -lt $deadline)
    if (-not $localReady) { throw "El servidor no inicio. Revise $serverErr" }
}

$tunnelReady = $false
try {
    $tunnels = (Invoke-RestMethod 'http://127.0.0.1:4040/api/tunnels' -TimeoutSec 3).tunnels
    $tunnelReady = [bool]($tunnels | Where-Object { $_.public_url -eq $domain })
} catch {}
if (-not $tunnelReady) {
    $ngrokOut = Join-Path $runtime 'ngrok.out.log'
    $ngrokErr = Join-Path $runtime 'ngrok.err.log'
    $ngrokProcess = Start-Process -FilePath $ngrokExe -ArgumentList @('http', '--url=refinery-splurge-catchable.ngrok-free.dev', '8080', '--config', $ngrokConfig) -WorkingDirectory $serverRoot -WindowStyle Hidden -RedirectStandardOutput $ngrokOut -RedirectStandardError $ngrokErr -PassThru
    Set-Content -LiteralPath (Join-Path $runtime 'ngrok.pid') -Value $ngrokProcess.Id -Encoding ascii
    $deadline = (Get-Date).AddSeconds(60)
    do {
        Start-Sleep -Milliseconds 750
        try {
            $tunnels = (Invoke-RestMethod 'http://127.0.0.1:4040/api/tunnels' -TimeoutSec 3).tunnels
            $tunnelReady = [bool]($tunnels | Where-Object { $_.public_url -eq $domain })
        } catch { $tunnelReady = $false }
    } while (-not $tunnelReady -and (Get-Date) -lt $deadline)
    if (-not $tunnelReady) { throw "ngrok no inicio. Revise $ngrokErr" }
}

Write-Output 'SERVIDOR=OK'
Write-Output "DOMINIO=$domain"
Write-Output "WEBHOOK=$domain/webhooks/whatsapp"
Write-Output "ANDROID=$domain"
