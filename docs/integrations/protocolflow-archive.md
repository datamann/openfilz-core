# Protokollflyt archive foundation

Tracked by https://github.com/datamann/protocolflow/issues/44. This foundation does not enable a new public archive API or change standalone document access.

Integration authorization context is parsed only after signature, issuer, audience and timestamp verification. It requires a stable issuer/subject, canonical workspace/context UUIDs and a nonempty top-level roles array. Parsing the context is not a document permission decision.

`archive_document_origin` stores protected workspace, meeting, document kind, canonical source/version, SHA-256 and initiating actor separately from user-editable JSON metadata. Existing documents are not assigned an implicit workspace. Every catalog lookup requires a workspace. Database constraints reject duplicate canonical sources; a trigger prevents updating or deleting provenance.

The future integration controller must verify source and current permission with Protokollflyt before calling `recordVerifiedSource`. Ordinary metadata, folder names and caller-supplied party labels are never authoritative. Legacy APIs will be disabled in the isolated integration deployment before any user access is activated; standalone access remains a separate dataset and deployment.

This catalog does not itself prevent the old document APIs from changing content. The access/read/write/perimeter tasks must all be delivered and tested before integration mode is usable. Never activate a partially implemented tenant boundary.

## Archive-only HTTP boundary (OF3)

`openfilz.archive.enabled=true` enables dedicated `/api/v1/archive` context,
listing, details and attachment download routes. It requires `security.no-auth=false`,
`security.custom-roles=false` and `security.role-token-lookup=CLAIMS`. The highest
priority security chain rejects every legacy route, including GraphQL, MCP,
public signing, token downloads and editor callbacks. Only minimal health routes
remain public. Keep the separate admin/test installation on separate data.

Configure `openfilz.archive.policy.token-uri`, `authorization-uri`, `client-id`
(default `openfilz-policy`) and `client-secret`. Endpoints require HTTPS (HTTP is
allowed only on loopback for testing). These credentials belong only to the API
server. Machine tokens are cached briefly; user decisions are never cached.

Every read validates the token context and calls Protokollflyt. The returned actor,
workspace and context must match exactly. Foreign/inaccessible document IDs return
404 before file details or storage are accessed. Ordinary readers see only approved
annual meeting artifacts permitted by the fresh policy. A revoked context returns
401; unavailable or malformed policy returns 503. Neither permits document access.

No classic GUI or migration into a shared legacy dataset is supported in this mode.
Uploads, full-text search, canonical ingestion and the confidential browser client
are separate dependent changes. Do not enable a partially assembled deployment.
