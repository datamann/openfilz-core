-- Committed document changes hand physical deletion to a retryable outbox.
CREATE TABLE storage_cleanup (
    storage_path TEXT PRIMARY KEY,
    requested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
