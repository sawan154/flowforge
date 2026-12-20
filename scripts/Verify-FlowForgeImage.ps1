#requires -Version 5.1
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop first.' }
    python -B -u scripts/verify_flowforge_image.py
    if ($LASTEXITCODE -ne 0) { throw 'Image verification failed. Review the first error above.' }
} finally { Pop-Location }
