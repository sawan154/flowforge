$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    python -B scripts/enable_rbac.py
    if ($LASTEXITCODE -ne 0) { throw 'RBAC dependency setup failed.' }
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop and retry.' }
    & .\mvnw.cmd "-Dtest=RoleAccessHttpTest,JwtLoginHttpTest,AccountAuthHttpTest,WorkflowApiTest" test
    if ($LASTEXITCODE -ne 0) { throw 'RBAC verification failed.' }
} finally { Pop-Location }
