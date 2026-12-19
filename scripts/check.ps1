$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    mvn -B -ntp -f backend/pom.xml verify
    if ($LASTEXITCODE) { throw 'Maven verification failed' }
    Set-Location frontend
    pnpm install --frozen-lockfile
    if ($LASTEXITCODE) { throw 'pnpm install failed' }
    foreach ($task in 'lint', 'test', 'build') {
        pnpm run $task
        if ($LASTEXITCODE) { throw "pnpm $task failed" }
    }
} finally {
    Pop-Location
}
