-- Protected integration provenance is separate from user-editable JSON metadata.
CREATE TABLE archive_document_origin (
    document_id uuid PRIMARY KEY REFERENCES documents(id),
    workspace_id uuid NOT NULL,
    meeting_id uuid NOT NULL,
    document_kind varchar(40) NOT NULL CHECK (document_kind IN ('APPROVED_PROTOCOL','SIGNED_COPY','MEETING_ATTACHMENT','WORKING_DOCUMENT')),
    source_id uuid,
    source_version integer,
    checksum varchar(64) NOT NULL CHECK (checksum ~ '^[0-9a-f]{64}$'),
    actor_issuer text NOT NULL CHECK (length(actor_issuer)>0),
    actor_subject text NOT NULL CHECK (length(actor_subject)>0),
    created_at timestamptz NOT NULL DEFAULT now(),
    CHECK (source_version IS NULL OR source_version > 0),
    CHECK (document_kind NOT IN ('APPROVED_PROTOCOL','SIGNED_COPY') OR (source_id IS NOT NULL AND source_version IS NOT NULL)),
    UNIQUE (workspace_id, document_kind, source_id, source_version)
);
CREATE INDEX archive_document_origin_workspace_meeting_idx ON archive_document_origin(workspace_id, meeting_id, document_kind);

CREATE FUNCTION prevent_archive_origin_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Archive provenance is immutable' USING ERRCODE='23514';
END;
$$;
CREATE TRIGGER archive_origin_immutable BEFORE UPDATE OR DELETE ON archive_document_origin
FOR EACH ROW EXECUTE FUNCTION prevent_archive_origin_change();
