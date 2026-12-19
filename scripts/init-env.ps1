$path = Join-Path $PSScriptRoot '../.env'
if (Test-Path $path) { throw '.env already exists' }
$random = [Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $lines = foreach ($key in 'DB_PASSWORD','DB_ADMIN_PASSWORD','REDIS_PASSWORD') {
        $bytes = New-Object byte[] 32
        $random.GetBytes($bytes)
        "$key=" + [BitConverter]::ToString($bytes).Replace('-', '')
    }
    Set-Content -Path $path -Value $lines -Encoding ascii
} finally { $random.Dispose() }
if (!$env:FLOWMIND_MODEL_MASTER_KEY) {
    & (Join-Path $PSScriptRoot 'init-model-key.ps1')
}
