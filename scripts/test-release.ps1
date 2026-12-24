#requires -Version 7.0
# 仅在临时仓库操作。模拟构建、容器和拒绝推送，不连接项目 origin。
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
function Invoke-TestGit {
    & git @args
    if ($LASTEXITCODE) { throw "测试仓库命令失败 git $($args[0])" }
}
function Assert-Case($condition,$name) {
    if (!$condition) { throw "未通过 $name" }
    Write-Host "PASS $name"
}
function docker { $global:LASTEXITCODE=0; 'postgres-test'; 'redis-test' }
$base = (New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ('flowmind-release-'+[guid]::NewGuid().ToString('N')))).FullName
$remoteDir = Join-Path $base 'origin.git'
$work = Join-Path $base 'work'
$feature = 'feature/m0-4-fixture'
$version = 'v0.0.1'
$params = @{ Feature=$feature; Version=$version }
$prior = $env:FLOWMIND_RELEASE_TEST
Push-Location $base
try {
    Invoke-TestGit init -q --bare $remoteDir
    Invoke-TestGit init -q -b main $work
    Set-Location $work
    Invoke-TestGit config user.name 'FlowMind Test'
    Invoke-TestGit config user.email 'test@example.invalid'
    Invoke-TestGit config commit.gpgsign false
    Invoke-TestGit config tag.gpgsign false
    Invoke-TestGit config core.autocrlf true
    Invoke-TestGit remote add origin $remoteDir
    New-Item -ItemType Directory scripts | Out-Null
    Copy-Item -LiteralPath "$PSScriptRoot/release.ps1" -Destination scripts
    Set-Content scripts/check.ps1 'Add-Content .git/checks full'
    Set-Content scripts/check-integration.ps1 'param([switch]$Smoke); if ($Smoke) { Add-Content .git/checks smoke } else { Add-Content .git/checks integration }'
    Invoke-TestGit add scripts
    Invoke-TestGit commit -qm base
    Invoke-TestGit branch develop
    Invoke-TestGit push -q origin main develop
    Invoke-TestGit switch -qc $feature develop
    Set-Content app.txt 'reviewed'
    Invoke-TestGit add app.txt
    & ./scripts/release.ps1 @params -Prepare
    Assert-Case ((Get-Content .git/checks -Raw).Trim() -match '^full\s+integration$') '准备阶段运行全量和集成检查'
    Assert-Case (!(Invoke-TestGit ls-remote origin "refs/heads/$feature")) '准备阶段未推送'
    Invoke-TestGit commit -qm feature
    Add-Content app.txt 'dirty'
    $reason=''
    try { & ./scripts/release.ps1 @params -Accepted } catch { $reason=$_.Exception.Message }
    Assert-Case ($reason -match 'git diff') '阻止未暂存代码'
    Set-Content app.txt 'reviewed'
    $hook=Join-Path $remoteDir 'hooks/pre-receive'
    foreach ($ref in @("refs/heads/$feature",'refs/heads/develop','refs/heads/main',"refs/tags/$version")) {
        Set-Content -LiteralPath $hook -Encoding utf8NoBOM -NoNewline -Value "#!/bin/sh`necho attempt >> attempts`nexit 1`n"
        if (!$IsWindows) { chmod +x $hook }
        $reason=''
        try { & ./scripts/release.ps1 @params -Accepted } catch { $reason=$_.Exception.Message }
        if (!$reason.Contains("git -c push.followTags=false push origin ${ref}:${ref}")) { throw "没有给出准确的推送命令 $ref ($reason)" }
        Write-Host "PASS 推送失败给出准确命令 $ref"
        Assert-Case (@(Get-Content "$remoteDir/attempts").Count -eq 1) '只尝试一次'
        if ($ref -ne "refs/tags/$version") {
            Assert-Case (!(Invoke-TestGit tag --list $version)) '未提前创建标签'
        }
        if ($ref -eq "refs/heads/$feature") {
            Assert-Case ((Invoke-TestGit rev-parse develop) -eq (Invoke-TestGit rev-parse main)) '推送失败后未合并'
            Assert-Case (@(Get-Content .git/checks).Count -eq 2) '相同树复用验证'
            $env:FLOWMIND_RELEASE_TEST = [guid]::NewGuid().ToString('N')
        }
        Remove-Item -LiteralPath $hook,"$remoteDir/attempts"
        Invoke-TestGit push -q origin "${ref}:${ref}"
    }
    & ./scripts/release.ps1 @params -VerifyOnly
    & ./scripts/release.ps1 @params -Accepted
    $checks = Get-Content .git/checks
    Assert-Case (@($checks | Where-Object {$_ -eq 'full'}).Count -eq 2) '环境变化使验证失效'
    Assert-Case ($checks -contains 'smoke') '集成冒烟检查'
    Assert-Case ((Invoke-TestGit rev-list --merges --count main) -eq 2) '接续交付没有重复合并'
    Assert-Case ((Invoke-TestGit cat-file -t $version) -eq 'tag') '附注标签'
    Invoke-TestGit switch -q $feature
    Set-Content app.txt 'changed'
    Invoke-TestGit add app.txt
    Invoke-TestGit commit -qm changed
    $reason=''
    try { & ./scripts/release.ps1 @params -Accepted } catch { $reason=$_.Exception.Message }
    Assert-Case ($reason -match '指向不一致') '防止覆盖既有版本'
    $params.Version = 'v0.0.2'
    $params.Feature = 'feature/m0-4-next'
    Invoke-TestGit switch -qc $params.Feature develop
    & ./scripts/release.ps1 @params -Prepare
    Add-Content app.txt 'new content after prepare'
    Invoke-TestGit add app.txt
    Invoke-TestGit commit -qm 'new content'
    & ./scripts/release.ps1 @params -Accepted
    Assert-Case (@(Get-Content .git/checks | Where-Object {$_ -eq 'full'}).Count -eq 4) '文件树变化强制全量验证'
    Assert-Case ((Invoke-TestGit rev-parse 'v0.0.2^{}') -eq (Invoke-TestGit rev-parse main)) '正常交付与远程核验'
} finally {
    if ($null -eq $prior) { Remove-Item Env:FLOWMIND_RELEASE_TEST -ErrorAction SilentlyContinue }
    else { $env:FLOWMIND_RELEASE_TEST=$prior }
    Pop-Location
    $resolved = (Resolve-Path -LiteralPath $base).Path
    if ($resolved -eq $base -and (Split-Path $resolved -Leaf) -match '^flowmind-release-[a-f0-9]{32}$' -and
        (Split-Path $resolved -Parent) -eq [IO.Path]::TrimEndingDirectorySeparator([IO.Path]::GetTempPath())) {
        Remove-Item -LiteralPath $resolved -Recurse -Force
    }
}
