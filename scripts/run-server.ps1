$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $projectRoot '.env'

if (-not (Test-Path -LiteralPath $envFile)) {
    throw 'Falta .env. Copie .env.example como .env y complete los valores.'
}

Get-Content -LiteralPath $envFile | ForEach-Object {
    $line = $_.Trim()
    if ($line -and -not $line.StartsWith('#') -and $line.Contains('=')) {
        $parts = $line.Split('=', 2)
        [Environment]::SetEnvironmentVariable($parts[0].Trim(), $parts[1].Trim(), 'Process')
    }
}

$env:APP_ROOT = $projectRoot
if (-not $env:JAVA_HOME) {
    $jdk = 'C:\Program Files\Java\jdk-21'
    if (Test-Path -LiteralPath $jdk) { $env:JAVA_HOME = $jdk }
}

Set-Location -LiteralPath $projectRoot
& .\gradlew.bat :server:run
exit $LASTEXITCODE
