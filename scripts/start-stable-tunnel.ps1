$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$ngrok = Join-Path $projectRoot '.tools\ngrok\ngrok.exe'
$runtime = Join-Path $projectRoot '.runtime'
$config = Join-Path $runtime 'ngrok.yml'
$stdout = Join-Path $runtime 'ngrok.out.log'
$stderr = Join-Path $runtime 'ngrok.err.log'
$pidFile = Join-Path $runtime 'ngrok.pid'
$domain = 'https://refinery-splurge-catchable.ngrok-free.dev'

if (-not (Test-Path -LiteralPath $ngrok)) { throw 'No se encontró .tools\ngrok\ngrok.exe.' }
if (-not (Test-Path -LiteralPath $config)) { throw 'Falta la autenticación local .runtime\ngrok.yml.' }

try {
    $health = Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 3
    if ($health.status -ne 'ok') { throw 'El servicio no respondio ok.' }
} catch {
    throw 'Primero inicie el servicio con .\scripts\run-server.ps1.'
}

New-Item -ItemType Directory -Force -Path $runtime | Out-Null
if (Test-Path -LiteralPath $pidFile) {
    $oldPid = Get-Content -LiteralPath $pidFile -ErrorAction SilentlyContinue
    $oldProcess = if ($oldPid) { Get-Process -Id $oldPid -ErrorAction SilentlyContinue } else { $null }
    if ($oldProcess -and $oldProcess.ProcessName -eq 'ngrok') { Stop-Process -Id $oldPid -Force }
}
Remove-Item -LiteralPath $stdout,$stderr -Force -ErrorAction SilentlyContinue

$process = Start-Process -FilePath $ngrok `
    -ArgumentList @('http', '--url=refinery-splurge-catchable.ngrok-free.dev', '8080', '--config', $config) `
    -WindowStyle Hidden `
    -RedirectStandardOutput $stdout `
    -RedirectStandardError $stderr `
    -PassThru
Set-Content -LiteralPath $pidFile -Value $process.Id -Encoding ascii

$deadline = (Get-Date).AddSeconds(60)
$ready = $false
do {
    Start-Sleep -Milliseconds 750
    $process.Refresh()
    if ($process.HasExited) { throw "ngrok terminó inesperadamente. Revise $stderr" }
    try {
        $tunnels = (Invoke-RestMethod 'http://127.0.0.1:4040/api/tunnels' -TimeoutSec 3).tunnels
        $ready = [bool]($tunnels | Where-Object { $_.public_url -eq $domain })
    } catch { $ready = $false }
} while (-not $ready -and (Get-Date) -lt $deadline)

if (-not $ready) { throw "ngrok no publico el dominio en 60 segundos. Revise $stderr" }

$publicHealth = $false
try { $publicHealth = (Invoke-RestMethod "$domain/health" -TimeoutSec 10).status -eq 'ok' } catch {}
Write-Output "DOMINIO=$domain"
Write-Output "HEALTH=$domain/health"
Write-Output "WEBHOOK=$domain/webhooks/whatsapp"
Write-Output "PID=$($process.Id)"
if (-not $publicHealth) {
    Write-Warning 'ngrok esta activo, pero la comprobacion publica aun no respondio. Espere unos segundos y abra HEALTH nuevamente.'
}
