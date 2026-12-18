CREATE TABLE archive_ingestion_receipt (
 id uuid PRIMARY KEY,
 workspace_id uuid NOT NULL,
 job_id uuid NOT NULL,
 lease_id uuid NOT NULL,
 document_id uuid NOT NULL REFERENCES documents(id),
 service_issuer text NOT NULL,
 service_subject text NOT NULL,
 initiator_issuer text NOT NULL,
 initiator_subject text NOT NULL,
 checksum varchar(64) NOT NULL CHECK(checksum ~ '^[0-9a-f]{64}$'),
 created_at timestamptz NOT NULL DEFAULT now(),
 UNIQUE(workspace_id,job_id)
);
CREATE TRIGGER archive_ingestion_receipt_append_only BEFORE UPDATE OR DELETE ON archive_ingestion_receipt
 FOR EACH ROW EXECUTE FUNCTION archive_access_audit_immutable();
