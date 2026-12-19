$ErrorActionPreference = 'Stop'
$path = Join-Path $PSScriptRoot '../.env'
if (!(Test-Path -LiteralPath $path)) { throw 'Initialize .env first.' }
if ($env:FLOWMIND_MODEL_MASTER_KEY) { throw 'Process master key already configured. No changes made.' }
$path = (Resolve-Path -LiteralPath $path).Path
$source = [IO.File]::ReadAllText($path)
if ($source -match '(?m)^\s*FLOWMIND_MODEL_MASTER_KEY[ \t]*[:=][ \t]*\S[^\r\n]*') {
    throw 'Master key already configured. No changes made.'
}
$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
$line = 'FLOWMIND_MODEL_MASTER_KEY=' + [Convert]::ToBase64String($bytes)
$empty = '(?m)^[ \t]*FLOWMIND_MODEL_MASTER_KEY[ \t]*[:=][ \t]*(?=\r?$)'
if ($source -match $empty) {
    [IO.File]::WriteAllText($path, ($source -replace $empty, $line))
} else {
    [IO.File]::AppendAllText($path, [Environment]::NewLine + $line + [Environment]::NewLine)
}
Write-Output 'Local model master key initialized. Restart the dev backend.'
