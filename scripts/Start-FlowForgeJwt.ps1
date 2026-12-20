$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
$previous = $env:FLOWFORGE_JWT_SECRET
$oldPassword = $env:POSTGRES_PASSWORD
try {
    if (-not $env:POSTGRES_PASSWORD) {
        $line = Get-Content .env | Where-Object { $_ -match '^POSTGRES_PASSWORD=' } | Select-Object -First 1
        if (-not $line) { throw 'Set POSTGRES_PASSWORD in your environment or .env.' }
        $env:POSTGRES_PASSWORD = ($line -split '=',2)[1]
    }
    if (-not $previous) {
        $bytes = New-Object byte[] 32
        $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
        $env:FLOWFORGE_JWT_SECRET = [Convert]::ToBase64String($bytes)
        Write-Host 'Using an ephemeral local signing key. Restarting invalidates these tokens.'
    }
    & .\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=postgres,jwt" "-Dspring-boot.run.arguments=--server.address=127.0.0.1"
    if ($LASTEXITCODE -ne 0) { throw 'FlowForge startup failed.' }
} finally {
    $env:FLOWFORGE_JWT_SECRET = $previous
    $env:POSTGRES_PASSWORD = $oldPassword
    Pop-Location
}
