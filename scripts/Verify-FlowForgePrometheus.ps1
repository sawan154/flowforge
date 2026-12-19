#requires -Version 5.1
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path -Parent $PSScriptRoot)
try {
    python .\scripts\enable_prometheus.py
    if ($LASTEXITCODE -ne 0) { throw 'Prometheus configuration failed.' }
    & .\mvnw.cmd -q clean package -DskipTests
    if ($LASTEXITCODE -ne 0) { throw 'Maven packaging failed.' }
    python -u .\scripts\verify_prometheus.py
    if ($LASTEXITCODE -ne 0) { throw 'Prometheus verification failed.' }
} finally {
    Pop-Location
}
