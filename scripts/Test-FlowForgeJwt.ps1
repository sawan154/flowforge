$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    python -B scripts/enable_jwt.py
    if ($LASTEXITCODE -ne 0) { throw 'JWT dependency setup failed.' }
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop and retry.' }
    & .\mvnw.cmd "-Dtest=AccessTokensTest,JwtLoginHttpTest,AccountAuthHttpTest" test
    if ($LASTEXITCODE -ne 0) { throw 'JWT verification failed.' }
} finally { Pop-Location }
