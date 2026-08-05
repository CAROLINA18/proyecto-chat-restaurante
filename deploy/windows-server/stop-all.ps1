$ErrorActionPreference = 'Stop'
$runtime = Join-Path $PSScriptRoot '.runtime'

foreach ($entry in @(
    @{ File = 'ngrok.pid'; Names = @('ngrok') },
    @{ File = 'server.pid'; Names = @('KevinPizzaServer', 'java', 'javaw') }
)) {
    $pidFile = Join-Path $runtime $entry.File
    if (-not (Test-Path -LiteralPath $pidFile)) { continue }
    $processId = Get-Content -LiteralPath $pidFile -ErrorAction SilentlyContinue
    $process = if ($processId) { Get-Process -Id $processId -ErrorAction SilentlyContinue } else { $null }
    if ($process -and $process.ProcessName -in $entry.Names) {
        Stop-Process -Id $process.Id -Force
        Write-Output "DETENIDO=$($process.ProcessName) PID=$($process.Id)"
    }
    Remove-Item -LiteralPath $pidFile -Force -ErrorAction SilentlyContinue
}
