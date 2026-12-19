#requires -Version 5.1
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    foreach ($tool in 'java','python','docker') {
        Get-Command $tool -CommandType Application -ErrorAction Stop | Out-Null
    }
    docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop first.' }
    python -c "import sys; sys.exit(0 if sys.version_info >= (3,9) else 1)"
    if ($LASTEXITCODE -ne 0) { throw 'Python 3.9 or later is required.' }
    & .\mvnw.cmd -q -DskipTests package
    if ($LASTEXITCODE -ne 0) { throw 'Maven packaging failed.' }
    python -u .\scripts\verify_flowforge_cluster.py
    if ($LASTEXITCODE -ne 0) { throw 'Worker failover verification failed. See the output above.' }
} finally {
    Pop-Location
}
