$serverOk = $false
$ngrokOk = $false
try { $serverOk = (Invoke-RestMethod 'http://127.0.0.1:8080/health' -TimeoutSec 3).status -eq 'ok' } catch {}
try {
    $tunnels = (Invoke-RestMethod 'http://127.0.0.1:4040/api/tunnels' -TimeoutSec 3).tunnels
    $ngrokOk = [bool]($tunnels | Where-Object { $_.public_url -eq 'https://refinery-splurge-catchable.ngrok-free.dev' })
} catch {}
Write-Output "SERVIDOR=$(if($serverOk){'OK'}else{'DETENIDO'})"
Write-Output "NGROK=$(if($ngrokOk){'OK'}else{'DETENIDO'})"
if ($serverOk -and $ngrokOk) { exit 0 } else { exit 1 }
