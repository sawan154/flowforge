param([switch]$ReadBack)
$ErrorActionPreference = 'Stop'
$base = 'http://localhost:8080/api/v1'
$state = Join-Path $env:TEMP 'flowforge-fault-runs.json'
$cases = @(
    @{ Name='Recovery'; Type='DEV_FAIL_TWICE'; Limit=3; Status='COMPLETED'; Delays=@(100,200,0); Next='COMPLETED' }
    @{ Name='Exhaustion'; Type='DEV_FAIL_TWICE'; Limit=2; Status='FAILED'; Delays=@(100,0); Next='SKIPPED' }
    @{ Name='Permanent'; Type='DEV_PERMANENT_FAILURE'; Limit=3; Status='FAILED'; Delays=@(0); Next='SKIPPED' }
)
if ($ReadBack) {
    $saved = Get-Content -LiteralPath $state -Raw | ConvertFrom-Json
}
$ids = @{}
foreach ($case in $cases) {
    $name = $case.Name
    if ($ReadBack) {
        $executionId = [guid]$saved.$name
    } else {
        $wf = 'fault-' + [guid]::NewGuid().ToString('N')
        $body = @{
            id=$wf
            name=$name
            tasks=@(
                @{ id='B'; name='Payment'; type=$case.Type; resilience=@{
                    maxAttempts=$case.Limit; initialDelayMs=100; backoffMultiplier=2.0
                    maxDelayMs=1000; timeoutMs=5000; jitterStrategy='NONE'
                }}
                @{ id='C'; name='Audit'; type='LOG' }
                @{ id='D'; name='Confirm'; type='LOG'; dependencies=@('B','C') }
            )
        } | ConvertTo-Json -Depth 10
        $null = Invoke-RestMethod -Method Post -Uri "$base/workflows" -ContentType 'application/json' -Body $body
        $run = Invoke-RestMethod -Method Post -Uri "$base/workflows/$wf/execute?mode=PARALLEL"
        $executionId = [guid]$run.executionId
    }
    $ids[$name] = $executionId.ToString()
    $result = Invoke-RestMethod -Uri "$base/executions/$executionId"
    $b = $result.tasks | Where-Object taskId -eq 'B'
    $c = $result.tasks | Where-Object taskId -eq 'C'
    $d = $result.tasks | Where-Object taskId -eq 'D'
    if ($result.executionId -ne $executionId.ToString() -or $result.status -ne $case.Status -or
        $b.status -ne $case.Status -or $c.status -ne 'COMPLETED' -or $d.status -ne $case.Next -or
        $b.attemptCount -ne $case.Delays.Count -or $b.attempts.Count -ne $case.Delays.Count -or
        $b.retryCount -ne ($case.Delays.Count - 1) -or
        $b.totalRetryDelayMs -ne ($case.Delays | Measure-Object -Sum).Sum) {
        throw "$name failed for $executionId. Check the fault-injection profile and server log."
    }
    $rows = @()
    for ($i=0; $i -lt $case.Delays.Count; $i++) {
        $a = $b.attempts[$i]
        $ok = $name -eq 'Recovery' -and $i -eq 2
        $kind = if ($ok) { '' } elseif ($name -eq 'Permanent') { 'NON_RETRYABLE' } else { 'RETRYABLE' }
        if ($a.attemptNumber -ne ($i+1) -or $a.successful -ne $ok -or
            [string]$a.failureType -ne $kind -or $a.retryDelayMs -ne $case.Delays[$i]) {
            throw "Unexpected attempt in $name run $executionId"
        }
        $rows += "$($i+1)|$($ok.ToString().ToLowerInvariant())|$kind|$($case.Delays[$i])"
    }
    $taskId = [guid]$b.executionId
    $sql = "SELECT a.attempt_number,a.successful::text,a.failure_type,a.retry_delay_ms FROM task_execution_attempts a JOIN task_executions t ON a.task_execution_id=t.execution_id WHERE t.workflow_execution_id='$executionId' AND t.execution_id='$taskId' ORDER BY a.attempt_number"
    $db = @(docker exec flowforge-postgres psql -X -U flowforge -d flowforge -At -v ON_ERROR_STOP=1 -c $sql)
    if ($LASTEXITCODE -ne 0 -or ($rows -join ',') -ne ($db -join ',')) {
        throw "PostgreSQL mismatch in $name run $executionId"
    }
    [PSCustomObject]@{ Scenario=$name; Status=$result.status; Attempts=$b.attemptCount; DelayMs=$b.totalRetryDelayMs; Verified=$true }
}
if (-not $ReadBack) { $ids | ConvertTo-Json | Set-Content -LiteralPath $state -Encoding UTF8 }
