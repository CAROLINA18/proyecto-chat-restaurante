param(
    [string]$InstallRoot = (Join-Path $env:LOCALAPPDATA 'KevinPizzaServer')
)

$ErrorActionPreference = 'Stop'
$sourceRoot = $PSScriptRoot
$sourceResolved = [System.IO.Path]::GetFullPath($sourceRoot).TrimEnd('\')
$targetResolved = [System.IO.Path]::GetFullPath($InstallRoot).TrimEnd('\')

if (-not (Test-Path -LiteralPath (Join-Path $sourceRoot 'app\KevinPizzaServer\KevinPizzaServer.exe'))) {
    throw 'El paquete esta incompleto: falta app\KevinPizzaServer\KevinPizzaServer.exe.'
}

New-Item -ItemType Directory -Force -Path $targetResolved | Out-Null
foreach ($folder in @('app', 'config', 'tools')) {
    $source = Join-Path $sourceResolved $folder
    $target = Join-Path $targetResolved $folder
    if ($sourceResolved -ne $targetResolved) {
        if (Test-Path -LiteralPath $target) {
            $resolvedTarget = [System.IO.Path]::GetFullPath($target)
            if (-not $resolvedTarget.StartsWith($targetResolved, [System.StringComparison]::OrdinalIgnoreCase)) { throw 'Destino de copia invalido.' }
            Remove-Item -LiteralPath $resolvedTarget -Recurse -Force
        }
        Copy-Item -LiteralPath $source -Destination $target -Recurse -Force
    }
}
foreach ($file in @('start-all.ps1', 'stop-all.ps1', 'status.ps1', 'install.ps1', 'README-INSTALACION.txt', '.env.example')) {
    $source = Join-Path $sourceResolved $file
    if (Test-Path -LiteralPath $source) { Copy-Item -LiteralPath $source -Destination (Join-Path $targetResolved $file) -Force }
}

$sourceData = Join-Path $sourceResolved 'data'
$targetData = Join-Path $targetResolved 'data'
if ((Test-Path -LiteralPath $sourceData) -and -not (Test-Path -LiteralPath (Join-Path $targetData 'orders.db'))) {
    New-Item -ItemType Directory -Force -Path $targetData | Out-Null
    Get-ChildItem -LiteralPath $sourceData -Force | ForEach-Object {
        Copy-Item -LiteralPath $_.FullName -Destination $targetData -Recurse -Force
    }
}

$sourceEnv = Join-Path $sourceResolved '.env'
$targetEnv = Join-Path $targetResolved '.env'
if (Test-Path -LiteralPath $sourceEnv) {
    Copy-Item -LiteralPath $sourceEnv -Destination $targetEnv -Force
} elseif (-not (Test-Path -LiteralPath $targetEnv)) {
    Copy-Item -LiteralPath (Join-Path $targetResolved '.env.example') -Destination $targetEnv -Force
    Start-Process -FilePath 'notepad.exe' -ArgumentList $targetEnv
    throw "Se creo $targetEnv. Complete las claves, guarde el archivo y ejecute install.ps1 otra vez."
}

$runtime = Join-Path $targetResolved '.runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
$ngrokConfig = Join-Path $runtime 'ngrok.yml'
if (-not (Test-Path -LiteralPath $ngrokConfig)) {
    Write-Output 'Pegue el authtoken de ngrok. No se mostrara en pantalla.'
    $secureToken = Read-Host -AsSecureString
    $tokenPointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureToken)
    try { $plainToken = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($tokenPointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($tokenPointer) }
    if ([string]::IsNullOrWhiteSpace($plainToken)) { throw 'El authtoken de ngrok no puede estar vacio.' }
    Set-Content -LiteralPath $ngrokConfig -Encoding ascii -Value @('version: "3"', 'agent:', "    authtoken: $plainToken")
    $plainToken = $null
}

$startupFolder = [Environment]::GetFolderPath('Startup')
$startupCmd = Join-Path $startupFolder 'KevinPizzaServer.cmd'
$startScript = Join-Path $targetResolved 'start-all.ps1'
Set-Content -LiteralPath $startupCmd -Encoding ascii -Value @('@echo off', "powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$startScript`"")

& $startScript
Write-Output "INSTALADO_EN=$targetResolved"
Write-Output 'INICIO_AUTOMATICO=CONFIGURADO'
