# Protokollflyt archive foundation

Tracked by https://github.com/datamann/protocolflow/issues/44. This foundation does not enable a new public archive API or change standalone document access.

Integration authorization context is parsed only after signature, issuer, audience and timestamp verification. It requires a stable issuer/subject, canonical workspace/context UUIDs and a nonempty top-level roles array. Parsing the context is not a document permission decision.

`archive_document_origin` stores protected workspace, meeting, document kind, canonical source/version, SHA-256 and initiating actor separately from user-editable JSON metadata. Existing documents are not assigned an implicit workspace. Every catalog lookup requires a workspace. Database constraints reject duplicate canonical sources; a trigger prevents updating or deleting provenance.

The future integration controller must verify source and current permission with Protokollflyt before calling `recordVerifiedSource`. Ordinary metadata, folder names and caller-supplied party labels are never authoritative. Legacy APIs will be disabled in the isolated integration deployment before any user access is activated; standalone access remains a separate dataset and deployment.

This catalog does not itself prevent the old document APIs from changing content. The access/read/write/perimeter tasks must all be delivered and tested before integration mode is usable. Never activate a partially implemented tenant boundary.
