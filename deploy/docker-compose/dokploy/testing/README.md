# Test OpenFilz på Dokploy med valgfri SSO

API-et bygges fra Git-branchen du velger i Dokploy. Innlogging skjer i din eksisterende Keycloak
på **https://sso.sbsivertsen.no**, eller kan slås av for testing som beskrevet nedenfor. Compose-filen oppretter ingen Keycloak-tjeneste eller SSO-database.

Inkludert: webgrensesnitt, API, PostgreSQL, MinIO med versjonering og OpenSearch for innholdssøk. Du kan teste filer, mapper,
papirkurv, TUS, versjoner, kvoter, audit, workflows og signering. AI kan slås på separat.
OnlyOffice og miniatyrbilder inngår ikke i dette oppsettet.

Frontend bruker `OPENFILZ_WEB_IMAGE` og standardplattform `linux/amd64`. ARM-servere trenger
Docker-emulering eller et eget ARM-image og tilsvarende `OPENFILZ_WEB_PLATFORM`.
Sett av omtrent 5–6 GB RAM til kjøring og gjerne 8 GB ved første imagebygging. Maven-avhengigheter
caches mellom bygg.

## 1. Kilde og Compose-fil

Opprett en **Compose**-tjeneste av type **Docker Compose** i Dokploy. Velg GitHub/Git som kilde:

| Felt | Verdi |
|---|---|
| Repository | `https://github.com/datamann/openfilz-core.git` |
| Branch | `feature/dokploy-test-stack`, eller `developer` når PR #28 er merget |
| Compose Path | `./deploy/docker-compose/dokploy/testing/compose.yaml` |

Behold hele repositoryet som checkout og bygg ved deploy (`up -d --build`). Docker Stack/Swarm
støtter ikke disse build-stegene. `dokploy-network` er standard eksternt nettverk;
`DOKPLOY_NETWORK` kan overstyre navnet.

## 2. Environment i Dokploy

Kopier [`.env.example`](.env.example) til **Environment** og tilpass:

```dotenv
WEB_HOSTNAME=files-test.dittdomene.no
API_HOSTNAME=files-api-test.dittdomene.no
SSO_ISSUER_URL=https://sso.sbsivertsen.no/realms/DITT_REALM
SSO_CLIENT_ID=openfilz-web
SSO_API_AUDIENCE=openfilz-api
SSO_ROLE_TOKEN_LOOKUP=GROUPS
SSO_ROOT_GROUP=OPENFILZ
POSTGRES_PASSWORD=<tilfeldig-databasepassord>
MINIO_SECRET_KEY=<et-annet-tilfeldig-passord>
```

Bruk navnet på **ditt eksisterende realm** i stedet for `DITT_REALM`. Miljømalens `openfilz` er
bare et eksempel. Issuer er hele realm-URL-en, uten avsluttende skråstrek; API og frontend får
samme verdi. Discovery finnes på `<SSO_ISSUER_URL>/.well-known/openid-configuration`, og feltet
`issuer` der skal stemme nøyaktig med innstillingen.

API-et henter normalt signeringsnøklene fra samme offentlige SSO-adresse over HTTPS. Hvis
serveren din trenger en intern adresse for akkurat dette, sett **hele** nøkkel-URL-en i
`SSO_JWK_SET_URI`; offentlig issuer og frontend-adresse endres ikke. Ingen Docker-tjeneste med
navnet `keycloak` brukes til oppslag.

Generer de to passordene hver for seg, for eksempel med `openssl rand -hex 24`.
Ingen OAuth client secret skal legges i frontend: dette er en offentlig SPA-klient med PKCE.
Ikke endre databasepassord etter første oppstart uten også å endre passordet i databasen.

### Test først uten SSO

Sett begge variablene i Dokploy **Environment**:

```dotenv
OPENFILZ_SECURITY_NO_AUTH=true
NG_APP_AUTHENTICATION_ENABLED=false
```

`SSO_ISSUER_URL`, `SSO_CLIENT_ID`, `SSO_API_AUDIENCE` og `SSO_JWK_SET_URI` kan da fjernes
eller stå tomme. Compose kan starte uten dem. Loopback-adressen i den rendrerte konfigurasjonen
er en ubrukt reserveverdi når autentisering er av; ingen Keycloak-container startes.
Redeploy etter at variablene er lagret. Begge verdiene må endres sammen.

Dette gir tilgang **uten innlogging**, ikke lokale brukere og passord. Begrens både web og API
til et privat testmiljø/VPN når dette er aktivert. Brukerkvoter og audit har heller ingen
innlogget bruker å skille på.

Denne compose-filen inkluderer allerede frontend: pek webdomenet til `openfilz-web`, port `8080`,
og API-domenet til `openfilz-api`, port `8080`. Unngå at en separat frontend-app også har samme
webdomene. Hvis du beholder en separat frontend, må dens compose-fil også sette
`NG_APP_AUTHENTICATION_ENABLED: 'false'` og slutte å kreve `KEYCLOAK_AUTHORITY` med `${VAR:?...}`
(for eksempel bruk `NG_APP_AUTHENTICATION_AUTHORITY: ${KEYCLOAK_AUTHORITY:-}`). Backendens
miljøvariabler endrer ikke en separat Dokploy-app.

For å slå på SSO igjen, sett `OPENFILZ_SECURITY_NO_AUTH=false`,
`NG_APP_AUTHENTICATION_ENABLED=true` og fyll inn en fungerende `SSO_ISSUER_URL` samt klient-ID
i begge appene. Standardverdiene beholder autentisering på når flaggene ikke er satt.

## 3. OAuth/OIDC-klient i eksisterende Keycloak

Åpne adminpanelet for `sso.sbsivertsen.no`, og velg realmet du vil bruke. Du kan opprette
klienten manuelt, eller importere **bare klienten** fra [`sso-client.example.json`](sso-client.example.json).
Bytt eksempelverdiene for web-/API-domener og eventuelt client-ID/audience før import.
Denne klientmalen er ikke en realm-import og erstatter ikke eksisterende brukere eller realm.
Miljøvariabler erstattes ikke automatisk i JSON når du importerer gjennom adminpanelet.

| Klientinnstilling | Verdi |
|---|---|
| Client type | OpenID Connect |
| Client ID | Samme som `SSO_CLIENT_ID`, standard `openfilz-web` |
| Client authentication | Off (public client) |
| Standard flow | On |
| Implicit flow / Direct access grants | Off |
| PKCE code challenge method | `S256` |
| Root/Home URL | `https://<WEB_HOSTNAME>` |
| Valid redirect URIs | `https://<WEB_HOSTNAME>/*` |
| Valid post logout redirect URIs | `https://<WEB_HOSTNAME>/*` |
| Web origins | `https://<WEB_HOSTNAME>` (uten `/*`) |
| Backchannel logout URL | `https://<API_HOSTNAME>/api/v1/auth/backchannel-logout` |
| Backchannel logout session required | On |

### Claims som API-et trenger

På klientens **dedicated client scope → Mappers** (eller et default client scope) legger du til:

1. **Audience**: Included Custom Audience = `openfilz-api` eller din `SSO_API_AUDIENCE`.
   **Add to access token = On**. Audience må ligge i access-tokenets `aud`, ikke bare i ID-tokenet.
2. **Group Membership**: Token Claim Name = `groups`, **Full group path = On**,
   **Add to access token = On**.
3. **Email**: bruk standard `email`-scope eller en **User Property**-mapper med User Attribute
   `email`, Token Claim Name `email`, JSON type `String` og **Add to access token = On**.
   Brukeren må ha en e-postadresse registrert. `profile`-scope kan beholdes for navn.

Klientmalen inkluderer disse tre mapperne. Den godkjenner ikke klienten automatisk i andre
applikasjoner: audience og OpenFilz-gruppene må være riktige for dette API-et.

### Tilgang med egne grupper

Opprett hovedgruppen **OPENFILZ** med undergrupper:

| Gruppe | Tilgang |
|---|---|
| `/OPENFILZ/READER` | Lese og laste ned |
| `/OPENFILZ/CONTRIBUTOR` | Laste opp, redigere og flytte |
| `/OPENFILZ/CLEANER` | Slette og håndtere papirkurv |
| `/OPENFILZ/AUDITOR` | Lese audit |
| `/OPENFILZ/ADMIN` | Administrere kvoter |

Tildel brukerne de undergruppene de skal ha. Gruppe-mapperen må sende de fulle stiene i
`groups`-claimet. Både API og frontend får `GROUPS` og rotnavnet fra de samme miljøvariablene.
Dette holder OpenFilz-tilgang adskilt fra generelle roller som `ADMIN` i andre apper.
Hvis du velger et annet rotnavn, endrer du `SSO_ROOT_GROUP` tilsvarende.

Alternativt: sett `SSO_ROLE_TOKEN_LOOKUP=REALM_ACCESS`, opprett/tildel realm-roller med de samme
navnene (`READER`, `CONTRIBUTOR`, osv.), og sørg for at en realm-role-mapper sender dem som
`realm_access.roles` i access-tokenet. Rene client roles i `resource_access` brukes ikke av dette oppsettet.

## 4. Domener og redeploy

Legg bare til OpenFilz-domenene i denne Compose-tjenestens **Domains**-fane:

| Domene | Service | Containerport | Path |
|---|---|---|---|
| `files-test.dittdomene.no` | `openfilz-web` | `8080` | `/` |
| `files-api-test.dittdomene.no` | `openfilz-api` | `8080` | `/` |

Bruk HTTPS/Let's Encrypt utad og HTTP til containerne. Unngå Strip Path. DNS må peke til
Dokploy-serveren. SSO-domenet **sso.sbsivertsen.no beholdes på den eksisterende SSO-appen**;
det skal ikke rutes til OpenFilz-stacken.

**Oppdaterer du fra den første testfilen?** Fjern denne OpenFilz-tjenestens gamle domain entry for
service `keycloak` før deploy. Ikke fjern domenet eller containeren til din eksisterende SSO-app.
Du kan fjerne `KEYCLOAK_HOSTNAME`, `KEYCLOAK_DB_PASSWORD`, `KEYCLOAK_ADMIN` og
`KEYCLOAK_ADMIN_PASSWORD` fra OpenFilz sitt Environment. De brukes ikke lenger.
Gamle SSO-volumes slettes ikke av denne endringen; OpenFilz-database og dokumentvolum bevares.

Deploy med nytt bygg. Ved SSO: logg inn med en eksisterende bruker som har OpenFilz-gruppene.
Ved testing uten SSO: webgrensesnittet skal åpne uten innlogging. Det opprettes ingen lokal testbruker.

### Innholdssøk

`OPENFILZ_FULLTEXT_ACTIVE=true` er standard i denne compose-filen. API-et bruker OpenSearch
på privat nettverk og venter til den er klar før oppstart. OpenSearch har eget volum `search-index`,
ingen publisert port og ingen domenekobling. Den bruker én node og 512 MB Java-heap med
minnegrense 1536 MB. `OPENSEARCH_JAVA_OPTS` og `OPENSEARCH_MEM_LIMIT` kan justeres sammen.
Mmap er avslått for dette testoppsettet, så ingen endring av vertens `vm.max_map_count` er nødvendig.

Etter oppgradering: redeploy fra siste commit i branchen. Last opp en **ny** TXT, PDF med tekst
eller DOCX som inneholder et unikt ord som ikke finnes i filnavnet. Vent noen sekunder før du
søker etter ordet i webgrensesnittet; tekstuthenting og indeksering skjer asynkront. Innholdssøk
krever ikke SSO eller AI. Skannede bilder/PDF-er uten tekstlag trenger OCR, som ikke er satt opp her.

Filer som ble lastet opp mens innholdssøk var avslått, blir ikke automatisk etterindeksert ved
redeploy. For denne testen: last opp en ny fil eller en kopi med nytt filnavn. En senere
innholdsendring utløser også indeksering. Å erstatte med nøyaktig samme innhold kan bli hoppet over
av checksum-kontrollen og skal ikke brukes som etterindeksering.
Ikke slett database-, dokument- eller indeksvolumer for å aktivere søk.

`OPENFILZ_FULLTEXT_ACTIVE=false` slår av API-ets innholdsindeksering, men OpenSearch-containeren
beholdes i dette oppsettet. Da søker API-et i feltene som støttes av databasesøket, ikke filinnhold.

## 5. Kontroll og valgfrie funksjoner

- API-health: `https://<API_HOSTNAME>/actuator/health` → `UP`.
- Åpne webgrensesnittet: ved SSO skal innlogging gå til **sso.sbsivertsen.no** og tilbake.
  Uten SSO skal grensesnittet åpne uten å kontakte Keycloak.
- `401` ved gyldig innlogging: kontroller issuer, access-tokenets audience og JWK-adresse.
- `403`: kontroller `groups`, fulle gruppestier og gruppetildeling, eller realm-roller ved alternativ modus.
- Test opplasting, erstatning, versjonsrestore, papirkurv/restore, kvoter og TUS.
- Workflows og signering er på som standard. Uten SMTP logges signeringslenker; e-post-OTP krever SMTP.

Valgfritt: sett `SMTP_*` for e-post. AI trenger `OPENFILZ_AI_ACTIVE=true`, en støttet
`OPENFILZ_AI_MODEL` og `OPENFILZ_AI_API_KEY`. Lokale transformer-embeddings caches i `model-cache`.
Brukerdefinerte AI-servere må godkjennes i `OPENFILZ_AI_ALLOWED_BASE_URLS`.
BYOK krever også `AI_USER_SETTINGS_ENABLED=true` og `AI_SETTINGS_ENCRYPTION_KEY`.

Named volumes beholder PostgreSQL-data, dokumenter, versjoner, søkeindeks og modellcache ved redeploy.
API-et bygges fra checkoutet ditt, fremfor å bruke et eldre publisert API-image.
Det eldre full-stack-oppsettet i `../compose.yaml` er separat og blir ikke endret her.

Validering av no-auth-oppsettet: stacken startet med tom `SSO_ISSUER_URL` og uten Keycloak.
API-health, frontend-HTML og miljøkonfigurasjon, opplasting/nedlasting uten token og CORS ble
verifisert mot en isolert lokal Docker-stack. CI kontrollerer både no-auth og SSO-konfigurasjon
med `python3 deploy/docker-compose/dokploy/testing/validate-compose.py`.
Etter at OpenSearch ble inkludert, ble en TXT og en PDF med tekstlag lastet opp i en ny isolert
stack. GraphQL `searchDocuments` fant begge på unike ord som bare fantes i innholdet, og et
ukjent ord ga ingen treff. Testen brukte verken SSO eller AI.

Referanser: [OpenSearch Docker-oppsett](https://docs.opensearch.org/latest/install-and-configure/install-opensearch/docker/),
[Keycloak OIDC-endepunkter](https://www.keycloak.org/securing-apps/oidc-layers),
[Keycloak klienter og mappere](https://www.keycloak.org/docs/latest/server_admin/index.html),
[Dokploy Compose-domener](https://docs.dokploy.com/docs/core/docker-compose/domains).
