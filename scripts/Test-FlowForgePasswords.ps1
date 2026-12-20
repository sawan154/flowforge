$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    python -B scripts/enable_passwords.py
    if ($LASTEXITCODE -ne 0) { throw 'Could not configure the crypto dependency.' }
    & .\mvnw.cmd "-Dtest=PasswordServiceTest,FlowforgeApplicationTests,WorkflowApiTest" test
    if ($LASTEXITCODE -ne 0) { throw 'Password or compatibility tests failed.' }
} finally {
    Pop-Location
}
