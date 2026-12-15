
CREATE TABLE workflows (
    id VARCHAR(255) PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE workflow_tasks (
    workflow_id VARCHAR(255) NOT NULL,
    task_id VARCHAR(255) NOT NULL,
    name VARCHAR(255) NOT NULL,
    type VARCHAR(100) NOT NULL,
    position INTEGER NOT NULL CHECK (position >= 0),

    PRIMARY KEY (workflow_id, task_id),

    CONSTRAINT fk_workflow_tasks_workflow
        FOREIGN KEY (workflow_id)
        REFERENCES workflows(id)
        ON DELETE CASCADE,

    CONSTRAINT uq_workflow_task_position
        UNIQUE (workflow_id, position)
);

CREATE TABLE workflow_executions (
    execution_id UUID PRIMARY KEY,
    workflow_id VARCHAR(255) NOT NULL,
    workflow_name VARCHAR(255) NOT NULL,
    status VARCHAR(30) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    error_message TEXT,

    CONSTRAINT chk_workflow_execution_status
        CHECK (
            status IN (
                'PENDING',
                'RUNNING',
                'COMPLETED',
                'FAILED',
                'CANCELLED'
            )
        )
);

CREATE TABLE task_executions (
    execution_id UUID PRIMARY KEY,
    workflow_execution_id UUID NOT NULL,

    task_id VARCHAR(255) NOT NULL,
    task_name VARCHAR(255) NOT NULL,
    task_type VARCHAR(100) NOT NULL,

    status VARCHAR(30) NOT NULL,
    position INTEGER NOT NULL CHECK (position >= 0),

    created_at TIMESTAMPTZ NOT NULL,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    result JSONB,
    error_message TEXT,

    CONSTRAINT fk_task_execution_workflow
        FOREIGN KEY (workflow_execution_id)
        REFERENCES workflow_executions(execution_id)
        ON DELETE CASCADE,

    CONSTRAINT uq_task_execution_position
        UNIQUE (workflow_execution_id, position),

    CONSTRAINT chk_task_execution_status
        CHECK (
            status IN (
                'PENDING',
                'RUNNING',
                'COMPLETED',
                'FAILED',
                'SKIPPED',
                'CANCELLED'
            )
        )
);

CREATE INDEX idx_workflow_executions_workflow_id
    ON workflow_executions(workflow_id, created_at DESC);

CREATE INDEX idx_workflow_executions_status
    ON workflow_executions(status);

CREATE INDEX idx_workflow_executions_created_at
    ON workflow_executions(created_at DESC);
