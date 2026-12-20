$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop and retry.' }
    python -B scripts/enable_ownership.py
    if ($LASTEXITCODE -ne 0) { throw 'Ownership installation failed.' }
    & .\mvnw.cmd "-Dtest=WorkflowOwnershipHttpTest,RoleAccessHttpTest,WorkflowApiTest,PostgresRepositoryTest" test
    if ($LASTEXITCODE -ne 0) { throw 'Ownership verification failed.' }
} finally { Pop-Location }
