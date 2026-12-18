# Protokollflyt archive deployment contract

Use a **separate** archive deployment and dataset for the Protokollflyt integration.
Existing Keycloak administration/test instances keep their current configuration and data.
Never enable archive mode against the legacy/shared dataset or automatically backfill it.

The complete Compose configuration, public gateway routing, operator instructions,
acceptance and restore drills live in Protokollflyt:
`deploy/openfile-integration/` (integration deployment PR, after the prerequisite stack).

Build the executable artifact before building the runtime image:

```sh
mvn -pl openfilz-api -am verify -DskipTests -DskipITs
docker build -t openfile-archive-api:pilot openfilz-api
```

The executable JAR has classifier `exec` and is produced during
`post-integration-test`. `package` alone produces a library JAR and cannot start the API.
The Dockerfile selects only `target/*-exec.jar`, even when both artifacts exist.

Required configuration includes `openfilz.archive.enabled=true`,
`openfilz.archive.ingest.enabled=true`, real JWT signature/issuer/audience validation,
`openfilz.security.no-auth=false`, `openfilz.security.custom-roles=false`, and
`openfilz.security.role-token-lookup=CLAIMS`. The web audience is `openfilz-api`.
The dedicated worker needs `archive.ingest`; user tokens cannot ingest canonical artifacts.
The archive security chain denies all legacy document/GraphQL/MCP/editor/public-link routes.
Only the BFF proxy publishes user archive routes; ingestion and machine policy stay private.

Machine token/authorization/ingestion URLs are fixed server configuration. HTTP is rejected
except loopback unless `openfilz.archive.policy.allow-internal-http=true` explicitly permits
unqualified Docker service hostnames on the isolated network. It never allows arbitrary
remote HTTP names or changes public browser-origin validation. Defaults remain HTTPS.

Run as UID/GID 10001 with a writable, dedicated persistent file volume, a read-only root
filesystem and writable `/tmp`. The JRE image has Bash but no curl; the integration health
probe uses Bash's loopback TCP support and checks the HTTP status from `/actuator/health`.
Do not disable Spring AI MCP auto-configuration: the existing transport depends on its
property bean. The application runtime flag `openfilz.mcp.active=false` and archive security
prevent tool access.

Persist and consistently back up both PostgreSQL databases, PF signing keys, OpenFile file
storage and the stopped OpenSearch data volume. Quiesce PF/core writers before taking the
checkpoint. Store keys/database dumps privately and encrypted off host. Test restore in an
isolated project. BFF sessions are deliberately memory-only and are not restored; users
must reopen the archive from Protokollflyt. No browser access or refresh token is retained.

Upload cancellation rolls back the catalog/origin transaction and queues any captured file
for cleanup outside the failed transaction. Source/version uniqueness makes canonical
retries idempotent, including concurrent transfers and lost acknowledgements. A failure
before the underlying document service returns a storage path retains its existing cleanup
semantics; without an archive origin it cannot become visible through archive APIs.
