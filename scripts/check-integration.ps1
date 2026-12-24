#requires -Version 7.0
param([switch]$Smoke)
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '..')
$database = 'flowmind_test_' + [guid]::NewGuid().ToString('N')
$created = $false
$previous = @{}
try {
    $config = (Resolve-Path -LiteralPath '.env').Path
    $settings = @{
        SPRING_CONFIG_ADDITIONAL_LOCATION = "file:$($config.Replace('\','/'))[.properties]"
        SPRING_DATASOURCE_URL = "jdbc:postgresql://127.0.0.1:5432/$database"
        SPRING_FLYWAY_URL = "jdbc:postgresql://127.0.0.1:5432/$database"
        SPRING_DATA_REDIS_HOST = '127.0.0.1'
        SPRING_DATA_REDIS_DATABASE = '14'
        SPRING_PROFILES_ACTIVE = 'dev'
        FLOWMIND_ADMIN_PASSWORD = $null
    }
    if (!$Smoke -and !$env:DB_ADMIN_PASSWORD) {
        # M5IT 在本机 flowmind 库内创建独立 schema，通过环境读取管理员密码。
        $line = Get-Content -LiteralPath $config | Where-Object { $_ -match '^DB_ADMIN_PASSWORD=' } | Select-Object -First 1
        if (!$line) { throw 'M5IT 需要本地开发环境的 DB_ADMIN_PASSWORD' }
        $settings.DB_ADMIN_PASSWORD = ($line -split '=',2)[1]
    }
    foreach ($key in $settings.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key)
        if ($null -eq $settings[$key]) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
        else { [Environment]::SetEnvironmentVariable($key,$settings[$key]) }
    }
    docker compose --env-file .env -f deploy/compose.yaml exec -T postgres createdb -U postgres $database
    if ($LASTEXITCODE) { throw '创建临时测试库失败，请检查本地 Compose 服务' }
    $created = $true
    $tests = if ($Smoke) { 'StartupTest,M6IT' } else {
        # 只自动纳入阶段集成测试，排除会调用付费服务的 ProviderIT。
        $classes = Get-ChildItem backend/flowmind-server/src/test -Recurse -File -Filter 'M*IT.java' |
            Where-Object BaseName -Match '^M[0-9]+IT$' | Sort-Object BaseName
        if (!$classes) { throw '未找到阶段集成测试' }
        $classes.BaseName -join ','
    }
    Write-Host "集成检查 $tests"
    mvn -B -ntp -f backend/pom.xml "-Dtest=$tests" "-Dsurefire.failIfNoSpecifiedTests=false" test
    if ($LASTEXITCODE) { throw '集成检查失败' }
} finally {
    try {
        if ($created) {
            docker compose --env-file .env -f deploy/compose.yaml exec -T postgres dropdb -U postgres $database
            if ($LASTEXITCODE) { throw "临时测试库清理失败，请检查 $database" }
        }
    } finally {
        foreach ($key in $previous.Keys) {
            if ($null -eq $previous[$key]) { Remove-Item -LiteralPath "Env:$key" -ErrorAction SilentlyContinue }
            else { [Environment]::SetEnvironmentVariable($key,$previous[$key]) }
        }
        Pop-Location
    }
}
