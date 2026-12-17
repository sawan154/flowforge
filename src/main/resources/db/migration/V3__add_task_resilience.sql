-- =====================================================
-- FlowForge V3
-- Task resilience policies and retry attempt history
-- =====================================================


-- =====================================================
-- 1. Workflow task resilience configuration
-- =====================================================

ALTER TABLE workflow_tasks

    ADD COLUMN max_attempts INTEGER
        NOT NULL DEFAULT 1,

    ADD COLUMN initial_delay_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN backoff_multiplier DOUBLE PRECISION
        NOT NULL DEFAULT 1.0,

    ADD COLUMN max_delay_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN timeout_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN jitter_strategy VARCHAR(20)
        NOT NULL DEFAULT 'NONE';


ALTER TABLE workflow_tasks

    ADD CONSTRAINT chk_wt_max_attempts
        CHECK (
            max_attempts BETWEEN 1 AND 10
        ),

    ADD CONSTRAINT chk_wt_initial_delay
        CHECK (
            initial_delay_ms BETWEEN 0 AND 300000
        ),

    ADD CONSTRAINT chk_wt_backoff_multiplier
        CHECK (
            backoff_multiplier BETWEEN 1.0 AND 10.0
        ),

    ADD CONSTRAINT chk_wt_max_delay
        CHECK (
            max_delay_ms BETWEEN 0 AND 300000
        ),

    ADD CONSTRAINT chk_wt_delay_order
        CHECK (
            initial_delay_ms <= max_delay_ms
        ),

    ADD CONSTRAINT chk_wt_timeout
        CHECK (
            timeout_ms BETWEEN 0 AND 3600000
        ),

    ADD CONSTRAINT chk_wt_jitter
        CHECK (
            jitter_strategy IN (
                'NONE',
                'FULL',
                'EQUAL'
            )
        );


-- =====================================================
-- 2. Historical execution resilience configuration
-- =====================================================

ALTER TABLE task_executions

    ADD COLUMN max_attempts INTEGER
        NOT NULL DEFAULT 1,

    ADD COLUMN initial_delay_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN backoff_multiplier DOUBLE PRECISION
        NOT NULL DEFAULT 1.0,

    ADD COLUMN max_delay_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN timeout_ms BIGINT
        NOT NULL DEFAULT 0,

    ADD COLUMN jitter_strategy VARCHAR(20)
        NOT NULL DEFAULT 'NONE';


ALTER TABLE task_executions

    ADD CONSTRAINT chk_te_max_attempts
        CHECK (
            max_attempts BETWEEN 1 AND 10
        ),

    ADD CONSTRAINT chk_te_initial_delay
        CHECK (
            initial_delay_ms BETWEEN 0 AND 300000
        ),

    ADD CONSTRAINT chk_te_backoff_multiplier
        CHECK (
            backoff_multiplier BETWEEN 1.0 AND 10.0
        ),

    ADD CONSTRAINT chk_te_max_delay
        CHECK (
            max_delay_ms BETWEEN 0 AND 300000
        ),

    ADD CONSTRAINT chk_te_delay_order
        CHECK (
            initial_delay_ms <= max_delay_ms
        ),

    ADD CONSTRAINT chk_te_timeout
        CHECK (
            timeout_ms BETWEEN 0 AND 3600000
        ),

    ADD CONSTRAINT chk_te_jitter
        CHECK (
            jitter_strategy IN (
                'NONE',
                'FULL',
                'EQUAL'
            )
        );


-- =====================================================
-- 3. Individual task execution attempts
-- =====================================================

CREATE TABLE task_execution_attempts (

    task_execution_id UUID NOT NULL,

    attempt_number INTEGER NOT NULL,

    started_at TIMESTAMPTZ NOT NULL,

    completed_at TIMESTAMPTZ NOT NULL,

    successful BOOLEAN NOT NULL,

    failure_type VARCHAR(30),

    error_message TEXT,

    retry_delay_ms BIGINT NOT NULL DEFAULT 0,


    PRIMARY KEY (
        task_execution_id,
        attempt_number
    ),


    CONSTRAINT fk_attempt_task_execution
        FOREIGN KEY (task_execution_id)
        REFERENCES task_executions(execution_id)
        ON DELETE CASCADE,


    CONSTRAINT chk_attempt_number
        CHECK (
            attempt_number BETWEEN 1 AND 10
        ),


    CONSTRAINT chk_attempt_chronology
        CHECK (
            completed_at >= started_at
        ),


    CONSTRAINT chk_attempt_retry_delay
        CHECK (
            retry_delay_ms >= 0
        ),


    CONSTRAINT chk_attempt_failure_type
        CHECK (
            failure_type IS NULL
            OR failure_type IN (
                'RETRYABLE',
                'NON_RETRYABLE',
                'INTERRUPTED',
                'CANCELLED'
            )
        ),


    CONSTRAINT chk_attempt_outcome
        CHECK (
            (
                successful = TRUE
                AND failure_type IS NULL
                AND error_message IS NULL
            )
            OR
            (
                successful = FALSE
                AND failure_type IS NOT NULL
            )
        ),


    CONSTRAINT chk_attempt_delay_type
        CHECK (
            retry_delay_ms = 0
            OR failure_type IS NOT DISTINCT FROM 'RETRYABLE'
        )
);