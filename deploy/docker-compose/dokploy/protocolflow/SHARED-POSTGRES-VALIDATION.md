# Shared PostgreSQL validation

Checked on 2026-12-19:

- `docker compose -f compose.shared-postgres.yaml config --format json` with
  synthetic environment values succeeds. The resolved model has only API,
  search and storage-owner services; no PostgreSQL service or database volume.
- API joins the external database network, external archive network and private
  search network. Search remains private. No host ports are published.
- API uses the configured database host/name/user/port. Search and storage volume
  keys and the archive API alias match the existing deployment.
- Started the existing built archive API image against a temporary stock
  `postgres:17-alpine` instance, with a separate OpenFile database and login
  (`NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT`). An administrator installed
  `uuid-ossp` in the OpenFile database before startup.
- API health returned HTTP 200; all 25 standard Flyway migrations succeeded.
  No vector extension was installed. A sentinel in a separate synthetic
  Protokollflyt database on that instance was unchanged.
- The database compatibility check disabled full-text, archive/OIDC integration
  and other optional features, using no-auth only inside the isolated test
  network without published ports. The shipped Compose file retains secure
  authentication, policy checks, ingestion and full-text settings unchanged.
  This check does not repeat the earlier complete archive acceptance suite.
- Removed only the temporary test API/database containers and their test network.

The actual Dokploy PostgreSQL version, hostname, network, credentials and grants
must be checked during operator setup. No live data was changed or production
services deployed by this validation.
