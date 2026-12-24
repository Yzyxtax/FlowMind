#requires -Version 7.0
[CmdletBinding(DefaultParameterSetName='Prepare')]
param(
    [Parameter(Mandatory)][ValidatePattern('^feature/[a-z0-9][a-z0-9._-]*$')][string]$Feature,
    [Parameter(Mandatory)][ValidatePattern('^v[0-9]+\.[0-9]+\.[0-9]+$')][string]$Version,
    [Parameter(ParameterSetName='Prepare')][switch]$Prepare,
    [Parameter(ParameterSetName='Deliver',Mandatory)][switch]$Accepted,
    [Parameter(ParameterSetName='Verify',Mandatory)][switch]$VerifyOnly
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$branches = @($Feature,'develop','main')
$tag = "refs/tags/$Version"
$command = "./scripts/release.ps1 -Feature $Feature -Version $Version"

function Invoke-FlowGit {
    & git @args
    if ($LASTEXITCODE) { throw "git $($args[0]) 失败，交付已暂停" }
}

function Get-FlowRemote {
    $refs = @{}
    $lines = Invoke-FlowGit ls-remote origin "refs/heads/$Feature" refs/heads/develop refs/heads/main $tag "$tag^{}"
    foreach ($line in $lines) {
        $hash,$name = $line -split "`t",2
        $refs[$name] = $hash
    }
    return $refs
}

function Assert-FlowPublished($refs) {
    foreach ($branch in $branches) {
        $hash = Invoke-FlowGit rev-parse "refs/heads/$branch"
        if ($refs["refs/heads/$branch"] -ne $hash) { throw "远程 $branch 指向不一致" }
        Write-Host "$branch $hash"
    }
    if ((Invoke-FlowGit cat-file -t $tag) -ne 'tag' -or
        $refs[$tag] -ne (Invoke-FlowGit rev-parse $tag) -or
        $refs["$tag^{}"] -ne $refs['refs/heads/main']) { throw '附注标签未指向已发布的 main' }
    Invoke-FlowGit merge-base --is-ancestor $Feature develop
    Invoke-FlowGit merge-base --is-ancestor develop main
    Write-Host "$Version -> $($refs['refs/heads/main'])"
    Invoke-FlowGit status -sb
}

function Publish-FlowRef([string]$ref) {
    $hash = Invoke-FlowGit rev-parse $ref
    if ($remote[$ref] -eq $hash) { return }
    $spec = "${ref}:${ref}"
    # 每个引用只尝试一次。失败可能是服务器已接收但响应丢失。
    git -c push.followTags=false push origin $spec
    if ($LASTEXITCODE) {
        throw @"
推送未确认，停止自动交付。请在项目根目录手动执行：
git ls-remote origin $ref
若远程尚未指向 $hash，执行：
git -c push.followTags=false push origin $spec
推送成功后继续：
$command -Accepted
"@
    }
}

function Get-FlowFingerprint {
    # 不记录任何配置原文。文件树已覆盖依赖声明、锁文件、迁移和检查脚本。
    $data = @(
        $PSVersionTable.PSVersion.ToString()
        foreach ($tool in 'java','mvn','node','pnpm','docker') {
            $path = (Get-Command $tool -CommandType Application | Select-Object -First 1).Source
            "$path $((Get-Item -LiteralPath $path).LastWriteTimeUtc.Ticks)"
        }
        foreach ($file in '.env',"$HOME/.m2/settings.xml","$HOME/.npmrc") {
            if (Test-Path -LiteralPath $file) { (Get-FileHash -LiteralPath $file).Hash }
        }
        Get-ChildItem Env: | Where-Object Name -Match '^(JAVA|MAVEN|NODE|PNPM|NPM_|SPRING_|FLOWMIND_|DB_|REDIS_|DOCKER_|PATH$)' |
            Sort-Object Name | ForEach-Object { "$($_.Name)=$($_.Value)" }
        docker compose --env-file .env -f deploy/compose.yaml ps -q postgres redis
    )
    if ($LASTEXITCODE) { throw '无法确认本地测试环境' }
    $sha = [Security.Cryptography.SHA256]::Create()
    try { [Convert]::ToBase64String($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($data -join "`n"))) }
    finally { $sha.Dispose() }
}

function Assert-FlowWorkspace {
    # 允许保留用户未暂存的 Markdown 笔记，不能把未提交代码计入验证。
    Invoke-FlowGit diff --quiet '--' . ':(exclude)*.md'
    if (Invoke-FlowGit ls-files --others --exclude-standard '--' . ':(exclude)*.md') {
        throw '存在未跟踪的非 Markdown 文件，请核对并按任务暂存'
    }
    Invoke-FlowGit diff --cached --check
    if (Invoke-FlowGit diff --cached --name-only --diff-filter=ACMR '--' '.env' '*.pem' '*.key' '*.p12') {
        throw '暂存区存在可能的密钥文件'
    }
}

function Test-FlowRelease([switch]$ForceFull) {
    Assert-FlowWorkspace
    $tree = Invoke-FlowGit write-tree
    $fingerprint = Get-FlowFingerprint
    $key = "$Feature $Version $tree $fingerprint"
    if (!$ForceFull -and (Test-Path -LiteralPath $record) -and (Get-Item -LiteralPath $record).Length -gt 0 -and
        (Get-Item -LiteralPath $record).LastWriteTimeUtc -gt [datetime]::UtcNow.AddHours(-4) -and
        (Get-Content -LiteralPath $record -Raw).Trim() -ceq $key) {
        Write-Host "复用本次完整验证 $tree"
        return
    }
    Set-Content -LiteralPath $record -Value 'pending'
    & "$PSScriptRoot/check.ps1" | Out-Host
    & "$PSScriptRoot/check-integration.ps1" | Out-Host
    Assert-FlowWorkspace
    if ($tree -ne (Invoke-FlowGit write-tree) -or $fingerprint -cne (Get-FlowFingerprint)) {
        throw '验证期间文件树或环境变化，需要重新验证'
    }
    Set-Content -LiteralPath $record -Value $key
    Write-Host "完整验证通过 $tree"
}

function Merge-FlowBranch([string]$target,[string]$source) {
    git merge-base --is-ancestor $source $target
    if ($LASTEXITCODE -eq 0) { return }
    if ($LASTEXITCODE -ne 1) { throw '无法判断合并关系' }
    if ((Invoke-FlowGit merge-tree --write-tree $target $source) -ne $acceptedTree) {
        throw "$target 合并结果与验收范围不一致，请先核对差异并复验"
    }
    Invoke-FlowGit switch $target
    Invoke-FlowGit merge --no-ff --no-stat $source -m "merge: $Feature -> $target ($Version)"
    Invoke-FlowGit diff --exit-code --quiet $Feature $target
}

Push-Location (Join-Path $PSScriptRoot '..')
try {
    Invoke-FlowGit check-ref-format "refs/heads/$Feature"
    $record = Invoke-FlowGit rev-parse --git-path flowmind-release-check
    $current = Invoke-FlowGit branch --show-current
    if ($PSCmdlet.ParameterSetName -eq 'Verify') {
        if (!$VerifyOnly) { throw '需要显式指定 -VerifyOnly' }
        Assert-FlowPublished (Get-FlowRemote)
        return
    }
    if ($PSCmdlet.ParameterSetName -eq 'Prepare') {
        if ($current -cne $Feature) { throw "请先切换至 $Feature" }
        Test-FlowRelease -ForceFull
        return
    }
    if (!$Accepted -or $current -cnotin $branches) { throw '请确认整阶段验收并检查当前分支' }
    Assert-FlowWorkspace
    Invoke-FlowGit diff --cached --quiet
    $remote = Get-FlowRemote
    if ($remote[$tag]) {
        Assert-FlowPublished $remote
        return
    }
    $acceptedTree = Invoke-FlowGit rev-parse "refs/heads/$Feature^{tree}"
    $main = Invoke-FlowGit rev-parse refs/heads/main
    $develop = Invoke-FlowGit rev-parse refs/heads/develop
    foreach ($branch in 'develop','main') {
        $ref = "refs/heads/$branch"
        $tip = Invoke-FlowGit rev-parse $ref
        if (!$remote[$ref]) { throw "远端缺少 $branch" }
        if ($remote[$ref] -ne $tip) {
            # 只允许继续本次已创建但未推送的合并。
            $source = if ($branch -eq 'develop') { $Feature } else { 'develop' }
            if ((Invoke-FlowGit show -s --format=%P $tip) -ne "$($remote[$ref]) $(Invoke-FlowGit rev-parse $source)") {
                throw "$branch 与远程不一致，请先核对，禁止覆盖"
            }
        }
    }
    $localTag = Invoke-FlowGit tag --list $Version
    if ($localTag -and ((Invoke-FlowGit cat-file -t $tag) -ne 'tag' -or
        (Invoke-FlowGit rev-parse "$tag^{}") -ne $main -or $remote['refs/heads/main'] -ne $main)) {
        throw '已有同名标签，禁止覆盖'
    }
    # 已合并则仅允许恢复该功能分支对应的合并，不发布其他分支的改动。
    if ((Invoke-FlowGit merge-base $Feature develop) -ne $develop) {
        git merge-base --is-ancestor $Feature develop
        if ($LASTEXITCODE) { throw "$Feature 未包含最新 develop，请先集成差异并复验" }
        Invoke-FlowGit diff --quiet $Feature develop
    }
    if ($localTag) {
        Invoke-FlowGit merge-base --is-ancestor develop main
        Invoke-FlowGit diff --quiet $Feature main
    }
    # 验证必须针对 feature 的文件树，即使上次停在 develop 或 main。
    if ((Invoke-FlowGit write-tree) -ne $acceptedTree) { throw "请切回 $Feature 并确认工作区" }
    Test-FlowRelease
    Publish-FlowRef "refs/heads/$Feature"
    Merge-FlowBranch develop $Feature
    Invoke-FlowGit diff --quiet $Feature develop
    Publish-FlowRef refs/heads/develop
    Test-FlowRelease
    try { & "$PSScriptRoot/check-integration.ps1" -Smoke }
    catch { Set-Content -LiteralPath $record -Value 'pending'; throw }
    Assert-FlowWorkspace
    Invoke-FlowGit diff --cached --quiet
    if ((Invoke-FlowGit write-tree) -ne $acceptedTree) { throw '冒烟检查后文件树已变化' }
    Merge-FlowBranch main develop
    Invoke-FlowGit diff --quiet $Feature main
    Publish-FlowRef refs/heads/main
    $remote = Get-FlowRemote
    foreach ($branch in $branches) {
        if ($remote["refs/heads/$branch"] -ne (Invoke-FlowGit rev-parse "refs/heads/$branch")) {
            throw "远程 $branch 未确认，停止打标签"
        }
    }
    if ($remote[$tag]) { throw '远端已有同名标签，停止打标签' }
    if (!$localTag) { Invoke-FlowGit tag -a $Version main -m "FlowMind $Version ($Feature)" }
    Publish-FlowRef $tag
    Assert-FlowPublished (Get-FlowRemote)
} finally {
    Pop-Location
}
