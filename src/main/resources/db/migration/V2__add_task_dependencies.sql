CREATE TABLE workflow_task_dependencies (

    workflow_id VARCHAR(255) NOT NULL,

    task_id VARCHAR(255) NOT NULL,

    depends_on_task_id VARCHAR(255) NOT NULL,

    position INTEGER NOT NULL,

    PRIMARY KEY (
        workflow_id,
        task_id,
        depends_on_task_id
    ),

    CONSTRAINT fk_dependency_task
        FOREIGN KEY (workflow_id, task_id)
        REFERENCES workflow_tasks(workflow_id, task_id)
        ON DELETE CASCADE,

    CONSTRAINT fk_dependency_prerequisite
        FOREIGN KEY (workflow_id, depends_on_task_id)
        REFERENCES workflow_tasks(workflow_id, task_id)
        ON DELETE CASCADE,

    CONSTRAINT chk_no_self_dependency
        CHECK (task_id <> depends_on_task_id),

    CONSTRAINT chk_dependency_position
        CHECK (position >= 0),

    CONSTRAINT uq_dependency_position
        UNIQUE (workflow_id, task_id, position)
);

CREATE INDEX idx_workflow_dependency_lookup
    ON workflow_task_dependencies(
        workflow_id,
        depends_on_task_id
    );


ALTER TABLE task_executions
    ADD CONSTRAINT uq_execution_task_id
    UNIQUE (workflow_execution_id, task_id);


CREATE TABLE task_execution_dependencies (

    workflow_execution_id UUID NOT NULL,

    task_id VARCHAR(255) NOT NULL,

    depends_on_task_id VARCHAR(255) NOT NULL,

    position INTEGER NOT NULL,

    PRIMARY KEY (
        workflow_execution_id,
        task_id,
        depends_on_task_id
    ),

    CONSTRAINT fk_execution_dependency_task
        FOREIGN KEY (
            workflow_execution_id,
            task_id
        )
        REFERENCES task_executions(
            workflow_execution_id,
            task_id
        )
        ON DELETE CASCADE,

    CONSTRAINT fk_execution_dependency_prerequisite
        FOREIGN KEY (
            workflow_execution_id,
            depends_on_task_id
        )
        REFERENCES task_executions(
            workflow_execution_id,
            task_id
        )
        ON DELETE CASCADE,

    CONSTRAINT chk_execution_no_self_dependency
        CHECK (task_id <> depends_on_task_id),

    CONSTRAINT chk_execution_dependency_position
        CHECK (position >= 0),

    CONSTRAINT uq_execution_dependency_position
        UNIQUE (
            workflow_execution_id,
            task_id,
            position
        )
);

CREATE INDEX idx_execution_dependency_lookup
    ON task_execution_dependencies(
        workflow_execution_id,
        depends_on_task_id
    );