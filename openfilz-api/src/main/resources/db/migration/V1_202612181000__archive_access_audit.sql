CREATE TABLE archive_access_audit (
 id uuid PRIMARY KEY,
 workspace_id uuid NOT NULL,
 access_context_id uuid NOT NULL,
 actor_issuer text NOT NULL,
 actor_subject text NOT NULL,
 action varchar(30) NOT NULL CHECK(action IN ('LIST_AUTHORIZED','READ_AUTHORIZED','DOWNLOAD_AUTHORIZED','SEARCH_AUTHORIZED')),
 document_id uuid,
 created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX archive_access_audit_workspace_time ON archive_access_audit(workspace_id,created_at,id);
CREATE FUNCTION archive_access_audit_immutable() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
 RAISE EXCEPTION 'Archive access audit is append only';
END $$;
CREATE TRIGGER archive_access_audit_append_only BEFORE UPDATE OR DELETE ON archive_access_audit
 FOR EACH ROW EXECUTE FUNCTION archive_access_audit_immutable();
