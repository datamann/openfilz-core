# Protokollflyt og OpenFile – arkitektur

Dokumentert 19. desember 2026. Beskriver integrasjonen etter overgang til delt
PostgreSQL-instans. Arkivering, innholdssøk og nedlasting er bekreftet av eier i
Dokploy. Miljø og faktisk containerinventar er ikke inspisert direkte av agenten.

- [Arkitekturdokument som PDF](arkitektur.pdf) – fire sider, A3 liggende.
- [Selvstendig nettleserversjon](arkitektur.html) – figurer, dokumentflyt,
  rettigheter, lagring, nettverk og oppslag for drift. Ingen eksterne ressurser.
- [Driftsarkitektur som SVG](driftsarkitektur.svg).
- [Innloggingsflyt som SVG](innlogging.svg).

## Oversikt

![Driftsarkitektur med Traefik, frontend, arkiv-gateway, Protokollflyt Backend, OpenFile API og Web, delt PostgreSQL, OpenSearch og filvolum.](driftsarkitektur.svg)

De fem Dokploy-kortene er **Frontend**, **Backend**, **Protocolflow**
(PostgreSQL), **Dokumentarkiv API** og **Dokumentarkiv Web**. Backend-kortet
inneholder flere containere: Spring Boot-backend, PDF-tjeneste, arkiv-gateway og
en engangsjobb for signeringsnøkkelen. Figuren samler backendens støttefunksjoner
for å holde oversikten lesbar; den er ikke en én-til-én-liste over containere.

Protokollflyt eier kontoer, arbeidsområder, medlemskap, verv og møtetilgang.
OpenFile eier dokumentlagring, metadata, søkeindeks og arkivets revisjonsspor.
De to bruker forskjellige databaser og brukere på samme PostgreSQL-instans.
Partiskille håndheves i applikasjonens tilgangskontroll, ikke med én fysisk
database per parti. Dokumentfiler ligger i et eget volum, ikke i OpenFiles
PostgreSQL-database.

## Innlogging

![Sekvens for lokal innlogging, validert arkivoppstart, Authorization Code med PKCE og serverbasert BFF-sesjon.](innlogging.svg)

Spring Authorization Server (AS) og Backend for Frontend (BFF) kjører som logiske
komponenter i Protokollflyt Backend. Nettleseren får en HttpOnly-sesjonscookie;
OAuth access-/refresh-token håndteres på serveren. Det finnes ingen separat
Keycloak-brukerregistrering for denne arkivintegrasjonen. Den klassiske
OpenFile/Keycloak-installasjonen for administrasjon/test ligger utenfor denne
tegningen og deler ikke automatisk dokumentdata.

Innloggingsdiagrammet viser lykkelig flyt; gateway-ruting, refresh, feilsituasjoner
og utlogging er utelatt fra pilene. De er ikke nye komponenter eller deployer.
Tilgang til hvert dokument og søk krever også aktuell Protokollflyt-policy etter
innlogging. Valgt møte er bare et visningsfilter.

## Vedlikehold og kilder

Stilvalget er godkjent av eier: blått fra Protokollflyt og lilla fra OpenFile.
[Stilreferanse](style-guide.md). SVG-er og HTML er redigerbare kilder. PDF er
utskriftsversjonen av HTML med dokumentets A3-utskriftsstil. Ved endringer skal
figurer, HTML og PDF oppdateres sammen.

Kildegrunnlag:

| Repo | Kontrollert revisjon | Relevante filer |
|---|---|---|
| [protocolflow](https://github.com/datamann/protocolflow) | `8b06fae` | `compose.frontend.yaml`, `compose.backend.openfile.yaml`, `deploy/dokploy-openfile/archive-gateway.conf`, `ArchiveBffConfiguration`, `ArchiveLaunchController`, `ArchiveTransferWorker`, `ArchiveArtifacts`, `ArchivePolicyController` |
| [openfilz-core](https://github.com/datamann/openfilz-core) | `6eb45f5a` | `deploy/docker-compose/dokploy/protocolflow/compose.shared-postgres.yaml`, `application.yml` |
| [openfilz-web](https://github.com/datamann/openfilz-web) | `34c746e` | `compose.protocolflow.yaml`, `ArchiveClient`, `ArchiveComponent` |

Driftslogg etter byttet bekreftet PostgreSQL 18.6 og 25 vellykkede migreringer i
`openfile_archive`. Arkivets offentlige vertsnavn vises som `ARCHIVE_PUBLIC_URL`
fordi den endelige verdien ikke er bekreftet i materialet. Dokumentet inneholder
ikke passord, klienthemmeligheter eller private nøkler.

Det er ett Docker-vertsmiljø og én PostgreSQL-instans, ikke et HA-oppsett. En
helseindikator eller disse diagrammene bekrefter ikke at sikkerhetskopier er
konfigurert; databaser, filvolum og nødvendig nøkkelmateriale må inngå i den
faktiske driftsrutinen. Følg [Dokploy-veiledningen](../../../deploy/docker-compose/dokploy/protocolflow/README.md)
for konfigurasjon.

## Verifikasjon av leveransen

- Kontrollert kilder og Compose-porter/nettverk; ingen runtime-konfigurasjon endret.
- SVG/HTML kontrollert med diagram-skillens selvtest og SVG-XML-parser.
- Figurene inspisert visuelt i Chromium; ingen tekst utenfor SVG-flaten.
- PDF eksportert med dokumentets A3-utskriftsstil; fire sideobjekter bekreftet.
- Relative dokumentasjonslenker kontrollert. HTML kan åpnes lokalt og skrives ut
  til PDF; aktiver bakgrunnsgrafikk og bruk dokumentets sidestørrelse.
