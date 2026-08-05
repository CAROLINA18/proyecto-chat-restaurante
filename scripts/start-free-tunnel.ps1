$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$cloudflared = Join-Path $projectRoot '.tools\cloudflared\cloudflared.exe'
$runtime = Join-Path $projectRoot '.runtime'
$stdout = Join-Path $runtime 'cloudflared.out.log'
$stderr = Join-Path $runtime 'cloudflared.err.log'
$pidFile = Join-Path $runtime 'cloudflared.pid'

if (-not (Test-Path -LiteralPath $cloudflared)) {
    throw 'No se encontró .tools\cloudflared\cloudflared.exe.'
}

try {
    $health = Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 3
    if ($health.status -ne 'ok') { throw 'El servicio no respondió ok.' }
} catch {
    throw 'Primero inicie el servicio con .\scripts\run-server.ps1.'
}

New-Item -ItemType Directory -Force -Path $runtime | Out-Null
if (Test-Path -LiteralPath $pidFile) {
    $oldPid = Get-Content -LiteralPath $pidFile -ErrorAction SilentlyContinue
    if ($oldPid -and (Get-Process -Id $oldPid -ErrorAction SilentlyContinue)) {
        Stop-Process -Id $oldPid -Force
    }
}
Remove-Item -LiteralPath $stdout,$stderr -Force -ErrorAction SilentlyContinue

$process = Start-Process -FilePath $cloudflared `
    -ArgumentList @('tunnel','--url','http://127.0.0.1:8080','--no-autoupdate') `
    -WindowStyle Hidden `
    -RedirectStandardOutput $stdout `
    -RedirectStandardError $stderr `
    -PassThru
Set-Content -LiteralPath $pidFile -Value $process.Id -Encoding ascii

$deadline = (Get-Date).AddSeconds(30)
$publicUrl = $null
do {
    Start-Sleep -Milliseconds 500
    $logs = ((Get-Content -LiteralPath $stdout -Raw -ErrorAction SilentlyContinue) + "`n" + (Get-Content -LiteralPath $stderr -Raw -ErrorAction SilentlyContinue))
    $match = [regex]::Match($logs, 'https://[a-z0-9-]+\.trycloudflare\.com')
    if ($match.Success) { $publicUrl = $match.Value }
    if ($process.HasExited) { throw "Cloudflare Tunnel terminó inesperadamente. Revise $stderr" }
} while (-not $publicUrl -and (Get-Date) -lt $deadline)

if (-not $publicUrl) { throw "Cloudflare no entregó una URL en 30 segundos. Revise $stderr" }
Write-Output "DOMINIO=$publicUrl"
Write-Output "HEALTH=$publicUrl/health"
Write-Output "WEBHOOK=$publicUrl/webhooks/whatsapp"
Write-Output "PID=$($process.Id)"
