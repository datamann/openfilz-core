# Test OpenFilz på Dokploy

Dette oppsettet bygger API-et og Keycloak-realm fra Git-branchen du velger i Dokploy.
Du trenger ikke publisere et API-image, bygge JAR lokalt eller kopiere initfiler til serveren.
Frontend bruker det publiserte `OPENFILZ_WEB_IMAGE`-imaget. Standardplattformen for dette imaget
er `linux/amd64`; ARM-servere trenger Docker-emulering eller et eget ARM-image og tilsvarende
`OPENFILZ_WEB_PLATFORM`. API og Keycloak bygges for serverens arkitektur.

Inkludert: webgrensesnitt, API, Keycloak, separate PostgreSQL-databaser og MinIO med
bucket-versjonering. Dette lar deg teste innlogging/roller, filer, mapper, papirkurv, TUS,
versjonshistorikk, kvoter, audit, workflows og signering. AI kan slås på med miljøvariabler.
OnlyOffice, OpenSearch og miniatyrbilder inngår ikke i dette oppsettet.

Sett av omtrent 4 GB RAM til kjøring, og gjerne 8 GB under første Maven-/imagebygging.
Det første bygget laster ned Java-avhengigheter; senere bygg bruker Maven-cache.

## 1. Opprett Compose-tjeneste

I Dokploy: opprett et prosjekt og en **Compose**-tjeneste med **Docker Compose** som type.
Velg **GitHub** eller **Git** som kilde, ikke en rå Compose-fil som limes inn uten Git-kontekst:

| Felt | Verdi |
|---|---|
| Repository | `https://github.com/datamann/openfilz-core.git` |
| Branch | `feature/dokploy-test-stack`, eller `developer` etter at PR-en er merget |
| Compose Path | `./deploy/docker-compose/dokploy/testing/compose.yaml` |

Behold hele repositoryet som checkout. API-ets build context peker tilbake til repositoryroten.
Bruk bygging ved deploy (`up -d --build`). **Docker Stack/Swarm** støtter ikke disse build-stegene.
Det eksterne nettverket `dokploy-network` må eksistere; dette opprettes av en vanlig Dokploy-installasjon.
Hvis nettverket ditt heter noe annet, sett `DOKPLOY_NETWORK`.

## 2. Miljøvariabler

Kopier [`.env.example`](.env.example) til **Environment** i Dokploy. Endre minst:

```dotenv
WEB_HOSTNAME=files-test.dittdomene.no
API_HOSTNAME=files-api-test.dittdomene.no
KEYCLOAK_HOSTNAME=files-auth-test.dittdomene.no
POSTGRES_PASSWORD=<tilfeldig-passord-1>
KEYCLOAK_DB_PASSWORD=<tilfeldig-passord-2>
KEYCLOAK_ADMIN_PASSWORD=<tilfeldig-passord-3>
MINIO_SECRET_KEY=<tilfeldig-passord-4>
```

Bruk fire forskjellige verdier, for eksempel fra `openssl rand -hex 24` kjørt fire ganger.
Hostname-verdiene skal ikke inneholde `https://` eller avsluttende skråstrek. Lag DNS A/AAAA-records
for alle tre navnene til Dokploy-serveren. `PUBLIC_SCHEME` har standardverdi `https`.
Ikke endre databasepassord etter første oppstart uten å endre passordet i databasen også.

## 3. Domener i Dokploy

Legg til disse under **Domains**, med HTTPS og Let's Encrypt aktivert:

| Domene | Service | Containerport | Path |
|---|---|---|---|
| `files-test.dittdomene.no` | `openfilz-web` | `8080` | `/` |
| `files-api-test.dittdomene.no` | `openfilz-api` | `8080` | `/` |
| `files-auth-test.dittdomene.no` | `keycloak` | `8080` | `/` |

Bruk HTTP mellom Traefik og containerne. Unngå Strip Path og ekstra `/api/v1` i domeneregelen;
Compose-filen setter de riktige API- og GraphQL-adressene for frontend.
Dokploy genererer Traefik-labels fra domenene. Ikke legg til dupliserende manuelle router-labels.
Databaser og MinIO har ingen publiserte host-porter.

## 4. Deploy og opprett testbruker

Trykk **Deploy**. Vent til API og Keycloak er healthy; web starter når API er klart.

1. Åpne `https://files-auth-test.dittdomene.no/admin/`.
2. Logg inn med `KEYCLOAK_ADMIN` (standard `admin`) og `KEYCLOAK_ADMIN_PASSWORD`.
3. Velg realm **openfilz** → **Users** → opprett en bruker med brukernavn, fornavn, etternavn og e-post.
4. Under **Credentials**, sett passord og slå av **Temporary**.
5. Under **Role mapping**, velg **Assign role** → **Filter by realm roles**.
   Tildel `READER`, `CONTRIBUTOR`, `CLEANER` og `AUDITOR`. Legg til `ADMIN` for kvoteadministrasjon.
6. Åpne webdomenet og logg inn som testbrukeren.

Offentlig selvregistrering er av. Admin-kontoen i Keycloak er ikke automatisk en OpenFilz-bruker.
Realm-importen skjer ved første oppstart; senere imagebygg erstatter ikke et eksisterende realm.

## 5. Kontroller funksjonene

- `https://files-api-test.dittdomene.no/actuator/health` skal svare `UP`.
- Swagger finnes på `/swagger-ui/index.html`. Forespørsler til dokument-API krever innlogging/token.
- Opprett en mappe, last opp en fil, erstatt innholdet og sjekk versjonshistorikken.
- Flytt filen, slett den til papirkurven og gjenopprett den.
- Prøv en kvote via brukerens administrasjon/API og en TUS-opplasting.
- Test workflows og signering. Uten SMTP vises signeringslenker i API-loggen; e-post-OTP krever SMTP.

Valgfritt: fyll ut `SMTP_*` for e-post. For AI: sett `OPENFILZ_AI_ACTIVE=true`, en
`OPENFILZ_AI_MODEL`-verdi som støttes av prosjektet og `OPENFILZ_AI_API_KEY`. Da brukes lokale
transformer-embeddings, som hentes første gang og lagres i `model-cache`.
Brukerdefinerte OpenAI-kompatible adresser må godkjennes i `OPENFILZ_AI_ALLOWED_BASE_URLS`.
BYOK krever også `AI_USER_SETTINGS_ENABLED=true` og `AI_SETTINGS_ENCRYPTION_KEY`.

## Data, versjoner og nytt testmiljø

Named volumes bevarer API-data, Keycloak-data, dokumentversjoner og modellcache ved redeploy.
API-et kjører som UID/GID `10001`, og et lite initsteg gir cache-volumet riktig eier.
Bruk samme Compose-tjeneste ved oppdateringer. Hvis du vil starte helt på nytt, opprett en ny
Dokploy-tjeneste med egne volumes; ikke gjenbruk produksjonsdatabaser til denne testen.

Det eldre full-stack-oppsettet ligger fortsatt i `../compose.yaml`. Dette testoppsettet er separat
og bygger de nye fiksene fra checkoutet ditt, fremfor å bruke et eldre publisert API-image.

Referanser: [Dokploy Compose-domener](https://docs.dokploy.com/docs/core/docker-compose/domains),
[Keycloak realm-import](https://www.keycloak.org/server/importExport).

## Verifisert lokalt

Compose-konfigurasjon og realm-JSON validerer. Begge Dockerfiles er bygget, og hele stacken
har startet med healthy-tjenester. En isolert test bekreftet JWT-innlogging/roller/audience,
opplasting og nedlasting, innholdserstatning, MinIO-versjonshistorikk og versjonsrestore,
papirkurv/restore og CORS. API-et avviste også uautentiserte dokumentkall.
Testen brukte HTTP på localhost; DNS og TLS konfigureres gjennom Dokploy som beskrevet over.
