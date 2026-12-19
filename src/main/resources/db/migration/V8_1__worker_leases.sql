CREATE TABLE flowforge_worker_leases (
    worker_id UUID PRIMARY KEY,
    heartbeat_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_worker_expiry ON flowforge_worker_leases(expires_at) WHERE NOT revoked;
