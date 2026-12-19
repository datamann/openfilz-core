# Dedicated Protokollflyt archive API on Dokploy

### Isolert nettverksprofil

`compose.isolated.yaml` er et alternativ for samme eksisterende Dokploy-app med
samme service-/volumnavn og delt PostgreSQL. API-et kobles bare til
`protocolflow-api`, `protocolflow-db` og det private søkenettet. Ingen offentlig
port/domain eller dokploy-network brukes. Databasen må allerede være tilkoblet
protocolflow-db med uendret DB-vertsnavn/rolle/database.

Følg den koordinerte [migreringsveiledningen i Protokollflyt](https://github.com/datamann/protocolflow/blob/development/deploy/dokploy-openfile/ISOLATION.md)
før bytte. Ikke fjern gamle DB-nett før begge API-er er testet. Behold eksisterende
Dokploy-appnavn slik at dokument- og søkevolumer ikke skifter identitet.


Create a NEW Compose application from `datamann/openfilz-core` using
`./deploy/docker-compose/dokploy/protocolflow/compose.yaml`. This builds the API
from this repository and creates new, project-scoped PostgreSQL, filesystem and
OpenSearch volumes. It never reuses a classic OpenFile/Keycloak deployment.

Required Environment:

```dotenv
PROTOCOLFLOW_PUBLIC_URL=https://your-existing-protokollflyt-host
ARCHIVE_NETWORK=protocolflow-archive
OPENFILE_DB_PASSWORD=your-new-random-archive-database-password
ARCHIVE_POLICY_SECRET=same-policy-secret-as-protokollflyt-backend
```

Create the dedicated external Docker network once on the same server; the PF
backend and archive web deploy share it. Do not publish ports or add Domains to
this app. Database/search remain only on the private Compose network. Only the
API joins the archive network as `openfile-archive-api`. It trusts the PF issuer
and reads public signing keys / current policy from `pf-archive-authority`.

Use the matching deployment changes in `protocolflow` and `openfilz-web`.
The complete instructions (including preserving the EXISTING PF database, mail
key, local accounts and ingress) are in
[Protokollflyt's existing-install runbook](https://github.com/datamann/protocolflow/blob/development/deploy/dokploy-openfile/README.md).
Review Preview Compose to ensure Dokploy did not add private stores to a shared
network. Do not change or delete the existing classic OpenFile services/volumes.

## Share the existing Protokollflyt PostgreSQL instance

Use `./deploy/docker-compose/dokploy/protocolflow/compose.shared-postgres.yaml`
on the **existing Dokumentarkiv API app** to avoid starting a second PostgreSQL
container. This variant retains the same OpenFile storage and search volume
names, API archive alias, policy configuration and private search network. Only
the API joins the existing database network; search remains private.

Create a **separate database and non-superuser login** on the existing PostgreSQL
instance. Do not use Protokollflyt's database or application credentials: the two
applications have independent Flyway histories and schemas.

In the existing PostgreSQL administrator's `psql` session, run once (these names
must be unused):

```sql
CREATE ROLE openfile_archive LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
\password openfile_archive
CREATE DATABASE openfile_archive OWNER openfile_archive;
REVOKE CONNECT ON DATABASE openfile_archive FROM PUBLIC;
GRANT CONNECT ON DATABASE openfile_archive TO openfile_archive;
\connect openfile_archive
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
```

The `\password` prompt avoids putting the new password in SQL history. Run these
commands against the PostgreSQL service, not the Protokollflyt backend container.
Do not change existing Protokollflyt database privileges. With AI disabled in
this deployment, `pgvector` is not required; the standard migration set requires
`uuid-ossp`. The shared setup was checked with stock PostgreSQL 17.

Keep the existing four archive environment variables and add:

```dotenv
OPENFILE_DB_HOST=the-existing-postgres-internal-hostname
OPENFILE_DB_PORT=5432
OPENFILE_DB_NAME=openfile_archive
OPENFILE_DB_USER=openfile_archive
OPENFILE_DB_NETWORK=the-existing-postgres-docker-network
```

Set `OPENFILE_DB_PASSWORD` to the new login's password. The hostname and network
are the same internal host/network already used by Protokollflyt Backend's
`DB_HOST` and `DB_NETWORK` (default network `dokploy-network`). Confirm the
PostgreSQL service is attached to that network on the same Docker server. No
public database port or Domain is needed. Save Environment, change Compose Path,
save and deploy the **Dokumentarkiv API** app. Other apps need no redeploy.

### Switching when the old archive contains only disposable test data

This is a **fresh database**, not a migration. Existing archive documents will
not appear in the new database. Keep the old database volume until the new setup
is verified; Compose `--remove-orphans` removes the old `openfile-db` container
when switching, without deleting its named volume. Do not run `down -v`, and do
not delete the Protokollflyt database service or any of its volumes.

Protokollflyt may still mark earlier transfers as archived, even though their
records exist only in the old OpenFile database. For this test-data reset, use
a **new test meeting and approved protocol** to verify send, search and download.
Do not expect the existing Send button to recreate already acknowledged jobs.
The unchanged file/search volumes may contain stale test artifacts; they do not
recreate missing database records or authorize access. A future production move
must migrate the database instead of following this reset procedure.

Before switching, record the old Compose Path and environment values. To roll
back this test reset, restore those values and redeploy the original
`compose.yaml`; its old database volume remains available. After verification,
remove only the retired OpenFile database volume if desired. Include the new
OpenFile database in backups of the shared PostgreSQL instance.

### Sikkerhetslogger

Arkiv-API-et skriver `archive_denied` ved 401/403 og øvrige 4xx/5xx etter
sikkerhetskontrollen, inkludert maskerte 404 og utilgjengelig policy (503).
Felt er status, fast rutekategori og verifiserte aktør-/arbeidsområde-UUID-er.
Uverifiserte avslag har anonym aktør. Rå URL, query, token, filnavn og søketekst
utelates. Godkjent tilgang blir fortsatt registrert i eksisterende databaseaudit.
Docker-loggene roteres (10 MB × 3 per tjeneste); samle dem eksternt hvis lengre
oppbevaring/varsling er nødvendig. Ikke aktiver HTTP wire-/request-debuglogging
for å feilsøke autentisering i drift.

## Architecture

See [Protokollflyt/OpenFile architecture](../../../../docs/architecture/protocolflow/README.md)
for deployment and sign-in diagrams, data ownership, network routes and backup
responsibilities in the shared PostgreSQL setup.
