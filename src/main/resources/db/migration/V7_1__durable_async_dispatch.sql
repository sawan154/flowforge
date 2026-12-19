-- NULL intentionally excludes legacy executions and synchronous requests.
ALTER TABLE workflow_executions
    ADD COLUMN async_mode VARCHAR(16),
    ADD COLUMN async_owner UUID,
    ADD CONSTRAINT chk_async_dispatch CHECK (
        (async_mode IS NULL AND async_owner IS NULL)
        OR (async_mode IS NOT NULL AND async_mode IN ('SEQUENTIAL', 'PARALLEL')
            AND async_owner IS NOT NULL)
    );

CREATE INDEX idx_async_recovery ON workflow_executions (created_at, execution_id)
    WHERE status = 'PENDING' AND async_mode IS NOT NULL AND started_at IS NULL;
