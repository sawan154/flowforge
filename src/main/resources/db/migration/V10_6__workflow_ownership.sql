-- Workflow IDs also identify retained execution histories. Keep the binding after deletion.
CREATE TABLE workflow_ownership (
    workflow_id VARCHAR(255) PRIMARY KEY,
    owner_id UUID REFERENCES flowforge_users(id) ON DELETE RESTRICT
);
CREATE INDEX idx_workflow_ownership_user ON workflow_ownership(owner_id, workflow_id);

-- A NULL owner denotes legacy data or data from the local non-JWT demo.
INSERT INTO workflow_ownership (workflow_id)
SELECT id FROM workflows UNION SELECT workflow_id FROM workflow_executions;

-- Reserve IDs created by older writers too. JWT creation reserves its ID first.
CREATE FUNCTION ff_reserve_workflow_id() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO workflow_ownership (workflow_id) VALUES (NEW.id)
    ON CONFLICT (workflow_id) DO NOTHING;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ff_workflow_reservation AFTER INSERT ON workflows
FOR EACH ROW EXECUTE FUNCTION ff_reserve_workflow_id();

CREATE FUNCTION ff_reserve_execution_id() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO workflow_ownership (workflow_id) VALUES (NEW.workflow_id)
    ON CONFLICT (workflow_id) DO NOTHING;
    RETURN NEW;
END;
$$;
CREATE TRIGGER ff_execution_reservation AFTER INSERT ON workflow_executions
FOR EACH ROW EXECUTE FUNCTION ff_reserve_execution_id();
