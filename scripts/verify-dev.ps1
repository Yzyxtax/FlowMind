$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
function Wait-FlowMindHealth($process, $port) {
    for ($i=0; $i -lt 60; $i++) {
        if ($process.HasExited) { throw "Process exited before port $port was ready" }
        try {
            $result = Invoke-RestMethod "http://127.0.0.1:$port/api/health" -TimeoutSec 2
            if ($result.status -eq 'UP') { return }
        } catch { }
        Start-Sleep -Seconds 1
    }
    throw "Health timeout on $port"
}
$server = $web = $null
try {
    $jar = (Get-Item backend/flowmind-server/target/flowmind-server-*.jar).FullName
    $server = Start-Process java -ArgumentList "-jar `"$jar`"" -WindowStyle Hidden -PassThru -RedirectStandardOutput backend/flowmind-server/target/dev.log -RedirectStandardError backend/flowmind-server/target/dev-error.log
    Wait-FlowMindHealth $server 8080
    $web = Start-Process node -WorkingDirectory frontend -ArgumentList 'node_modules/vite/bin/vite.js' -WindowStyle Hidden -PassThru
    Wait-FlowMindHealth $web 5173
    Start-Sleep -Seconds 2
    if ($server.HasExited -or $web.HasExited) { throw 'Startup failed' }
    Write-Output 'HTTP 5173 -> 8080 OK'
} finally {
    foreach ($process in $web,$server) {
        if ($process -and !$process.HasExited) { $process.Kill(); $process.WaitForExit() }
    }
    Pop-Location
}
