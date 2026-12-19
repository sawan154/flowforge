$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    $stack = @('compose','-p','flowforge-monitoring','-f','monitoring/compose.yaml')
    docker @stack config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker Compose configuration.' }
    & .\mvnw.cmd -q "-DskipTests" package
    if ($LASTEXITCODE -ne 0) { throw 'Maven packaging failed.' }
    docker @stack up -d --build
    if ($LASTEXITCODE -ne 0) { throw 'Check Docker Desktop, image downloads and ports 18080, 9090 and 3000.' }
    python -u scripts/verify_monitoring.py
    if ($LASTEXITCODE -ne 0) {
        docker @stack ps
        docker @stack logs --tail 20
        throw 'Monitoring verification failed.'
    }
} finally {
    Pop-Location
}
