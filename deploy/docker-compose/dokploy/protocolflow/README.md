# Dedicated Protokollflyt archive API on Dokploy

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
