$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
try {
    # 只检查本项目的打包目标，不终止 Java 进程。
    foreach ($jar in Get-ChildItem backend/flowmind-server/target/flowmind-server-*.jar -File -ErrorAction SilentlyContinue) {
        try {
            $stream = [IO.File]::Open($jar.FullName, 'Open', 'Read', 'None')
            $stream.Dispose()
        } catch [IO.IOException] {
            throw "无法独占访问 $($jar.Name)。请手动关闭 FlowMind 后端并检查文件占用，再重新执行原命令。"
        }
    }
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
