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

## Meeting attachment uploads (OF4)

`POST /api/v1/archive/documents?meetingId=<uuid>` accepts exactly one multipart
`file`. It requires a verified CONTRIBUTOR token and fresh Protokollflyt secretary
permission for that exact workspace and meeting. Permission is checked before
storage and again after transfer. Names containing path separators/control
characters are rejected. No parent folder, authority metadata, artifact type,
source ID or version is accepted from the browser.

Uploads always create `MEETING_ATTACHMENT` provenance. The SHA-256 is calculated
from the transferred bytes, and the stable issuer-qualified actor key is used by
existing storage/quota/audit services. The original issuer and subject are also
retained separately in protected provenance. Existing actual-byte quota checks
remain active. Duplicate names are allowed across workspaces without probing the
global document namespace. Canonical artifacts can only enter via the separate
machine ingestion endpoint.

The document/audit/provenance writes share a reactive transaction. If the final
policy/provenance step fails, it rolls back and queues the captured storage object
for the existing durable orphan cleanup. No attachment becomes readable until
protected provenance exists. This route offers no replace/move/delete operation
and cannot modify an approved protocol or signed copy.

## Permission-filtered full-text search (OF5)

`GET /api/v1/archive/search?q=<text>&page=0&size=20` searches file names and
extracted content. Queries are bounded to 500 characters, pages to the first
10,000 hits and page size to 100. The live Protokollflyt decision and protected
catalog determine allowed document IDs before OpenSearch executes its query.
The query requires both the authorized-ID filter and `active=true`. Hits, plain
text excerpts, total counts and pagination therefore share the same permission
filter. No global suggestions, facets, dashboards or legacy GraphQL route is
available in archive mode.

If there are no permitted documents, search returns an empty result without
contacting OpenSearch. If search is disabled/unavailable, the request returns 503
instead of falling back to global search. More than 20,000 authorized catalog
entries also fails closed until a larger-scope indexing strategy is implemented;
the permission filter is never truncated or removed. As with existing OpenFile,
content appears after asynchronous extraction/indexing completes.

## Audit and bounded listing (OF6)

Authorized list/details/download/search operations insert append-only
`archive_access_audit` entries before returning data. Entries contain the actual
verified issuer/subject, workspace, access context and document ID where applicable;
queries, tokens and credentials are omitted. The action records authorization,
not confirmation that the client consumed a whole download. Database triggers
reject audit updates/deletes. Existing upload audit additionally uses the stable
issuer-qualified actor key, with issuer/subject preserved in provenance.

Listing accepts zero-based `page` and `size` (1..100, first 10,000 results) and
returns `{documents,hasMore,page,size}`. At most one extra authorized result is read
to determine `hasMore`; neither a global count nor another workspace's documents
are exposed. The web client must use this contract rather than the legacy API.

## Canonical machine ingestion (OF7)

Enable `openfilz.archive.ingest.enabled=true` only in the dedicated archive API.
Configure `openfilz.archive.policy.ingestion-uri` for Protokollflyt's internal
`/api/internal/openfile/ingestion` route and the expected
`openfilz.archive.ingest.client-id` (default `protocolflow-archive-worker`).

`POST /api/v1/archive/ingest/{job}` accepts one multipart file. A verified access
token must identify the dedicated worker, carry `archive.ingest`, and bind the
exact job, active lease and workspace. OpenFile independently obtains immutable
source metadata through its machine-authenticated policy client; browser fields
cannot choose workspace, meeting, kind, source/version, filename or initiator.
Policy is checked again before provenance is committed.

The shared upload transaction hashes the stored object as a bounded stream on the
blocking-I/O scheduler. It compares those bytes to Protokollflyt's frozen PDF hash,
so storage retries and multipart length declarations cannot change the reference.
Existing actual-byte quotas remain enforced. User attachments use the same stored
checksum path. Failed final writes roll back document/provenance and queue the
captured object for durable orphan cleanup.

Idempotency uses workspace, kind and stable source/version, with matching meeting
and checksum required. Matching retries return the existing document ID; differing
meeting or checksum returns 409. Concurrent deliveries rely on the protected unique
source constraint: the losing transaction rolls back, its object is cleaned up,
and the existing canonical ID is returned. No replace/delete route exists.

Append-only ingestion receipts retain both the worker issuer/subject and the
actual Protokollflyt initiator, job/lease, workspace, document and checksum. The
protected origin attributes the document to that initiator; storage/quota upload
audit identifies the technical worker. Approved PDF and signed copy are distinct
canonical sources. OAuth Basic credentials are form-encoded before Base64 so
random secrets containing `+` or `%` authenticate correctly.

Validation: seven real PostgreSQL/R2DBC ingestion tests cover simultaneous delivery,
lost acknowledgement, checksum rollback/orphan cleanup, workspace/meeting source
binding, forbidden user tokens, signed-copy separation and both actor identities.
Policy HTTP tests additionally reject lease substitution and verify special-character
credentials, alongside meeting attachment and secured-read regressions.
