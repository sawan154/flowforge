$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    $stack = @('compose','-p','flowforge-monitoring','-f','monitoring/compose.yaml')
    docker @stack config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Invalid Compose configuration.' }
    docker @stack run --rm --no-deps --entrypoint /bin/promtool -w /etc/prometheus/rules prometheus test rules tests.yml
    if ($LASTEXITCODE -ne 0) { throw 'Rule tests failed before deployment.' }
    docker @stack up -d --no-deps --force-recreate prometheus
    if ($LASTEXITCODE -ne 0) { throw 'Could not start Prometheus.' }
    python -B -u scripts/verify_alerts.py
    if ($LASTEXITCODE -ne 0) {
        docker @stack ps
        docker @stack logs --tail 12 prometheus
        throw 'Live alert verification failed.'
    }
} finally {
    Pop-Location
}
