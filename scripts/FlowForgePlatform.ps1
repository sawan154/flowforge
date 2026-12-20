#requires -Version 5.1
param([ValidateSet('start','verify','status','stop')][string]$Action = 'start')
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop first.' }
    python -B -u scripts/flowforge_platform.py $Action
    if ($LASTEXITCODE -ne 0) { throw 'Platform command failed. See the first error above.' }
} finally { Pop-Location }
