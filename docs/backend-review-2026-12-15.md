# Gjennomgang av OpenFilz Backend

Dato: 15. desember 2026. Grunnlag: `main`, commit `b6ccd6dd`, med lokal arbeidskopi som gjennomgått. Den eksisterende endringen i `.gitignore` er ikke endret.

## Vurdering og avgrensning

De viktigste risikoene ligger i samspillet mellom database og fillager, samtidige operasjoner og nettverkstilgang fra brukerstyrte AI-innstillinger. Disse bør behandles før prosjektet brukes til dokumenter med høye krav til tilgjengelighet og integritet. Rapporten inneholder 13 funn: 5 med høy prioritet (P1) og 8 med middels prioritet (P2).

Gjennomgangen har hele backendprosjektet som omfang, med risikobasert fordypning i sentrale kodebaner. Den er ikke en påstand om at samtlige linjer er kontrollert eller at systemet er penetrasjonstestet. Inventaret omfatter 709 Java-filer under API-modulens produksjonskode, 188 filer med navn `*Test.java`, 139 med navn `*IT.java` og 24 ordinære databasemigreringer. Testfiltall er ikke antall utførte tester eller et mål på dekningsgrad.

Områder kontrollert:

| Område | Kontroll og vurdering |
|---|---|
| Modulgrenser og avhengigheter | Maven-rot, API og SDK-generering; lagdelingen controller → service → repository/storage er tydelig. Ingen konkret syklisk Maven-avhengighet identifisert. SDK-ene er ikke funksjonstestet. |
| Mønsterkonsistens og vedlikehold | Reaktive transaksjoner, lagringsgrensesnitt, etterbehandling og utvidelsespunkter. Store tjenester og ulike strategier for `subscribe()`/feilhåndtering gjør livssyklus vanskelig å følge. Konkrete utslag beskrives nedenfor. |
| REST og GraphQL | Autorisasjonsruting, dokumentoperasjoner, søk, SQL-binding og introspeksjonsfilter. API-stabilitet vurdert mot nullable målmapper, versjonering og konfigurasjon; ingen påstand om full SDK-kompatibilitet. |
| Identitet og tilgang | JWT-dekoder, sesjonstilbakekalling, rollepolicy, nedlastingstokener og WORM. Community Edition har bevisst delt dokumenttilgang; dette er ikke klassifisert som en tilgangsfeil. |
| Database og lagring | Migreringer, audit-kjede, lokale filer, MinIO, opplasting, erstatning, sletting, versjoner og kvoter. Her ligger flere av hovedfunnene. |
| AI og MCP | Verktøyroller, tilgangspolicy, RAG, vektorindeksering, BYOK og modelloppslag. AI er valgfritt; relevante funn krever at funksjonen er aktiv. |
| Signering og arbeidsflyt | Signeringslenker, OTP, transaksjonsgrenser og låsing ved signering/oppgavefullføring. Det finnes konkrete atomiske OTP-begrensninger og radlåser i disse delene; ingen tilsvarende ny hovedfeil konkludert her. |
| Dokumentbehandling | ZIP-generering og utpakking, begrensninger mot arkivbomber, OnlyOffice callback-kontroller og bakgrunnsbehandling. |
| Drift og CI | Docker/Compose, Helm, bygge- og sikkerhetsarbeidsflyter, miljøvariabelkobling og testoppsett. Ingen ny CVE-skanning er utført. |

## Prioriterte funn

P1 = høy prioritet: rett før produksjonsbruk i den berørte konfigurasjonen. P2 = middels prioritet: konkret feil eller manglende kontroll som bør planlegges. Kategoriene viser hvilken del av gjennomgangen funnet tilhører. Kodefunnene er statisk underbygget med mindre en utført reproduksjon er eksplisitt oppgitt.

### 1. P1 – Fysisk sletting skjer før databasetransaksjonen er bekreftet

Kategori: dataintegritet.

Steder: [DocumentDefaultDeleteService.java:53](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentDefaultDeleteService.java#L53), [SaveDocumentServiceImpl.java:171](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/SaveDocumentServiceImpl.java#L171).

Ved sletting fjernes filen før dokumentraden slettes og transaksjonen committes. Ved innholdserstatning slettes gammel fil inne i transaksjonen, før senere audit-/commit-steg er ferdige. Filsystem og S3 deltar ikke i R2DBC-transaksjonen. En databasefeil eller rollback etter fysisk sletting kan derfor etterlate en aktiv dokumentrad som peker til innhold som er borte. Dette er særlig alvorlig med lokalt lager uten versjonshistorikk.

Anbefaling: behold gammelt innhold frem til commit, og utfør fysisk opprydding via en varig jobb/outbox med retry. Nye filer som aldri får en bekreftet dokumentrad trenger også opprydding. Verifiser med feilinjeksjon mellom fysisk sletting, databaseoppdatering og commit.

### 2. P1 – MinIO-opplasting kan lykkes selv om inngangsstrømmen feiler

Kategori: language-java / reaktiv feilhåndtering.

Steder: [MinioStorageService.java:212](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/MinioStorageService.java#L212), [MinioStorageService.java:368](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/MinioStorageService.java#L368).

Produsenten som skriver til `PipedOutputStream` startes med en separat `subscribe()`. Ved feil logges den og pipen lukkes. Konsumenten som gjør `putObject()` mottar da EOF, og returverdien er ikke koblet til produsentens feil. Dermed kan en delvis mottatt fil bli et vellykket MinIO-objekt. For TUS kan også `TusUploadLengthExceededException` fra strømbegrensningen ende i denne grenen, mens den ytre kjeden registrerer et nytt offset som om skrivingen lyktes.

Utført reproduksjon: en separat Java-probe kalte den faktiske `appendData()`-implementasjonen med en strøm som sendte `partial` (7 bytes) og deretter feilet. MinIO-klienten var mocket til å lese hele pipen og rapportere mottatt størrelse. Metoden returnerte suksess med offset 7. Proben bekrefter den frakoblede feilhåndteringen; det er ikke en test mot en kjørende MinIO-server.

Anbefaling: koble produsent og konsument i én livssyklus med delt feilsignal, kansellering og opprydding. Ikke returner suksess før begge har lykkes. Test en strøm som sender noen buffere og deretter feiler, samt en overstor TUS-strøm uten `Content-Length`.

### 3. P1 – Samtidige mappeflyttinger kan lage sykluser i hierarkiet

Kategori: dataintegritet / samtidighet.

Sted: [DocumentServiceImpl.java:407](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentServiceImpl.java#L407).

`isDescendant()` kjøres før transaksjonen som endrer `parent_id`. To forespørsler kan samtidig kontrollere to rotmapper A og B, godkjenne både «flytt A inn i B» og «flytt B inn i A», og deretter lagre hver sin endring. Foreign key-en hindrer ikke dette. Resultatet er en syklus som kan gjøre mapper usynlige fra roten og få rekursive spørringer eller tjenester til å løpe uten slutt.

Anbefaling: serialiser hierarkiendringer med en felles databaselås, eller bruk en annen transaksjonell strategi som beskytter hele sykluskontrollen. Å låse bare hver sin kildemappe er utilstrekkelig. Legg til en test med to koordinerte samtidige flyttinger.

### 4. P1 – TUS har ingen atomisk beskyttelse rundt offset og skriving

Kategori: samtidighet / protokollintegritet.

Sted: [TusUploadServiceImpl.java:182](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/TusUploadServiceImpl.java#L182).

To PATCH-kall kan lese samme metadataoffset, begge passere kontrollen og skrive ved samme posisjon. På lokalt lager skriver de i samme fil; på MinIO bruker de samme chunk-navn. Metadata oppdateres deretter uten compare-and-set. En retry som overlapper første forsøk kan derfor overskrive data og gi to vellykkede svar. `finalizing` beskytter bare finalize på én prosess, og beskytter ikke denne sekvensen.

Anbefaling: eksklusiv tilgang per upload gjennom kontroll → skriving → metadataoppdatering, også på tvers av instanser ved delt lager. Samordne PATCH med finalize og cancel. [TUS-spesifikasjonen](https://github.com/tus/tus-resumable-upload-protocol/blob/main/protocol.md) krever at et offset-avvik avvises med 409 uten å endre ressursen.

### 5. P1 – Brukerstyrt AI-baseadresse gir tilgang til backendens interne nettverk

Kategori: sikkerhet / SSRF.

Steder: [SchemeOnlyAiBaseUrlPolicy.java:12](../openfilz-api/src/main/java/org/openfilz/dms/service/ai/SchemeOnlyAiBaseUrlPolicy.java#L12), [AiSettingsServiceImpl.java:146](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/AiSettingsServiceImpl.java#L146), [AiModelDirectory.java:87](../openfilz-api/src/main/java/org/openfilz/dms/service/ai/AiModelDirectory.java#L87).

Når AI-chat er aktiv, kan brukere med blant annet READER-rolle sende inn en OPENAI_COMPATIBLE-baseadresse. Standardpolicyen sjekker bare `http://` eller `https://`; backend gjør deretter modelloppslag eller completion-kall fra sitt eget nettverk. Dette åpner for kall til loopback og interne tjenester på brukerens valgte vert/port, med de URL-stiene klienten legger til. Det er ikke dokumentert en vilkårlig lesing av alle interne URL-er, men den manglende nettverksgrensen er konkret.

At lokale modellservere skal støttes er en legitim funksjon. Anbefaling: la administrator godkjenne interne modellverter; gjør brukerens øvrige adresser underlagt verts-/IP-policy og egresskontroll. Test også DNS-svar og redirects. Eksponeringen gjelder særlig installasjoner med brukere som ikke skal ha nettverkstilgang tilsvarende backendens.

### 6. P2 – Lagringskvoter kan overskrides med samtidige operasjoner

Kategori: samtidighet / ressurskontroll.

Sted: [DefaultStorageQuotaService.java:145](../openfilz-api/src/main/java/org/openfilz/dms/service/quota/DefaultStorageQuotaService.java#L145).

Kvotene kontrollerer en SUM av allerede lagrede dokumenter, uten reservasjon eller lås som dekker den senere lagringen. Med 80 MB brukt av 100 MB kan to opplastinger på 15 MB begge godkjennes og ende på 110 MB. Det samme gjelder total kvote og samtidige kopieringer. Etterkontroll av faktisk filstørrelse løser ikke dette: begge transaksjoner kan kontrollere før den andre committer.

Anbefaling: atomisk reservasjon/forbruksoppdatering for bruker og instans, med frigivelse ved feil. Test to samtidige operasjoner som hver passer alene, men overskrider kvoten samlet.

### 7. P2 – Gjenoppretting av en eldre versjon omgår kvotekontroll

Kategori: forretningslogikk / grensesnittkonsistens.

Sted: [DocumentVersionServiceImpl.java:101](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentVersionServiceImpl.java#L101).

`restoreVersion()` oppretter ny gjeldende objektversjon og oppdaterer dokumentstørrelsen uten `StorageQuotaService`. En stor historisk versjon kan dermed bli gjeldende selv om bruker-/instanskvoten nå er brukt opp, eller en filgrense er senket siden originalopplastingen. Vanlig innholdserstatning sjekker tilsvarende vekst, så alternative API-veier håndhever ulike regler.

Anbefaling: kontroller målversjonens filstørrelse og veksten fra gjeldende versjon før restore, under samme reservasjonsmodell som andre innholdsendringer.

### 8. P2 – JWT-dekoderen validerer ikke forventet issuer eller audience

Kategori: sikkerhet / identitetsgrense.

Sted: [DefaultAuthSecurityConfig.java:72](../openfilz-api/src/main/java/org/openfilz/dms/config/DefaultAuthSecurityConfig.java#L72).

Dekoderen bygges direkte med `withJwkSetUri(...).build()` uten issuer-/audience-validator. Wrapperen tilfører sesjonskontroll, ikke kontroll av disse claims. Et token signert av samme betrodde nøkkel og med passende realm-roller kan derfor bli akseptert selv om det er utstedt til en annen ressurs. Dette forutsetter et slikt token; det gir ikke mulighet til å forfalske signaturen.

Anbefaling: eksplisitt issuer-validering og en administratorstyrt liste over tillatte audiences som støtter både web-, sync- og MCP-klientene. Fordi prosjektet definerer egen dekoder, må validatorene kobles til den. [Spring Security-dokumentasjonen](https://docs.spring.io/spring-security/reference/reactive/oauth2/resource-server/jwt.html) beskriver skillet mellom JWK-adresse, issuer og audience.

### 9. P2 – RAG kan fortsatt sende papirkurvens dokumentinnhold til modellen

Kategori: datalivssyklus / AI.

Steder: [AiChatServiceImpl.java:561](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/AiChatServiceImpl.java#L561), [DocumentSoftDeleteService.java:51](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentSoftDeleteService.java#L51).

Soft delete beholder vektorchunks med hensikt. RAG-søket filtrerer ikke på aktive dokumenter, og Community-policyens `permitAll()` gjør at den etterfølgende tilgangsfiltreringen hoppes over. Dermed kan innhold fra et dokument i papirkurven fortsatt inngå i prompten til modellleverandøren. Den vanlige dokumentlisten skjuler samme dokument med `active=true`-betingelser.

Anbefaling: kontroller at alle treff peker til aktive, eksisterende dokumenter før promptbygging, uavhengig av om per-dokument-autorisasjon er aktiv. Chunks kan fortsatt beholdes for rask restore. Test upload → embedding → soft delete → chat → restore.

### 10. P2 – Lokal filkopiering og sletting blokkerer abonnenttråden

Kategori: language-java / WebFlux-ytelse.

Sted: [FileSystemStorageService.java:79](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/FileSystemStorageService.java#L79).

`deleteFile()` og `copyFile()` bruker blokkerende Files-operasjoner i `Mono.fromRunnable()` uten scheduler. Kallene inngår direkte etter asynkrone repository-operasjoner og kan dermed utføres på reaktive I/O-tråder. `getFileLength()` utfører dessuten `Files.size()` umiddelbart ved metodekall. En stor filkopi eller treg disk kan forsinke andre forespørsler på samme event loop. Virtuelle tråder i Boot-konfigurasjonen flytter ikke automatisk disse operasjonene.

Anbefaling: utsett operasjonene til abonnement og flytt blokkerende fil-I/O til `boundedElastic`, konsistent med `loadFile()` og flere TUS-metoder. Verifiser trådbruk og responstid under en stor kopi.

### 11. P2 – Avbrutt ZIP-generering lekker midlertidig fil og åpen strøm

Kategori: language-java / ressurslivssyklus.

Steder: [DocumentServiceImpl.java:317](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentServiceImpl.java#L317), [DocumentServiceImpl.java:850](../openfilz-api/src/main/java/org/openfilz/dms/service/impl/DocumentServiceImpl.java#L850).

ZIP-strømmen lukkes med `doOnTerminate()` og filen slettes med `doOnError()`. Kansellering er ingen av disse signalene. Hvis klienten kobler fra mens arkivet bygges, overføres heller ikke oppryddingsansvaret til ressursen som først opprettes etter ferdig generering. Gjentatte avbrutte nedlastinger kan derfor etterlate både filbeskrivelser og diskbruk.

Anbefaling: `usingWhen` eller eksplisitt cancel-opprydding, med tydelig overføring av eierskap når ferdig arkiv sendes. Test ved å kansellere abonnementet mens en langsom fil kopieres inn i ZIP-en.

### 12. P2 – Miljøvariabelkoblingen for ekstra CORS-headere er ufullstendig

Kategori: scope / deploy- og grensesnittstabilitet.

Steder: [application.yml:577](../openfilz-api/src/main/resources/application.yml#L577), [docker-compose.yml:92](../deploy/docker-compose/docker-compose.yml#L92), [deployment.yaml:77](../deploy/helm/openfilz-api/templates/deployment.yaml#L77).

Utført kontroll: `python3 deploy/check-env-wiring.py` avslutter med kode 1 og rapporterer `OPENFILZ_SECURITY_CORS_ALLOWED_HEADERS` som manglende i CE Compose, Dokploy og Helm. Applikasjonen støtter variabelen, men standardoppsettene fører den ikke gjennom. I Compose er det derfor utilstrekkelig å legge variabelen i vertens `.env`; den kommer ikke automatisk inn i containeren. Helm har en generell `extraEnv`-omvei.

Anbefaling: legg inn eksplisitt mapping og en chart-verdi, og kjør eksisterende kontroll i CI slik at nye applikasjonsinnstillinger ikke glipper mellom deployvariantene.

### 13. P2 – Compose-testskriptet avbrytes etter første vellykkede kontroll

Kategori: scope / testpålitelighet.

Sted: [test-compose.sh:29](../deploy/docker-compose/test-compose.sh#L29).

Utført reproduksjon: `bash deploy/docker-compose/test-compose.sh` skriver at basefilen består og avslutter deretter med kode 1. Skriptet bruker `set -e`, og `((PASSED++))` returnerer status 1 når tidligere verdi er 0. De øvrige kontrollene blir ikke kjørt. Samme mønster finnes for feiltelleren.

Anbefaling: bruk eksempelvis `PASSED=$((PASSED + 1))`, og tilsvarende for øvrige tellere. Verifiser at skriptet når sluttoppsummeringen både med beståtte og feilede kontroller.

## Positive observasjoner og viktige forutsetninger

- Lagringsgrensesnittet skiller den logiske dokumentmodellen fra fysisk backend. Utvidelsespunkter for roller og tilgang er eksplisitte.
- SQL-verdier bindes i sentrale metadata-/søkeveier. Det ble ikke identifisert en konkret SQL-injeksjon i de kontrollerte veiene.
- GraphQL-introspeksjonsfilteret parser dokumentet og avviser blandede toppnivåoperasjoner, fremfor å stole på en tekstmatch. Uautentisert forespørselsinnhold begrenses.
- ZIP-utpakking har både forhåndsplanlegging og løpende størrelses-/kompresjonskontroller. OnlyOffice har signerte callback-kontroller og begrensninger på nedlastingsvert.
- Signering og arbeidsflyt bruker atomiske databaseoperasjoner/radlåser i flere utsatte overganger. Testkoden dekker mange viktige sikkerhets- og feiltilfeller.
- Standard `no-auth=true` i applikasjonen og base-Compose er dokumentert for utvikling/evaluering. Auth-overlay og Dokploy slår på autentisering. Det er en viktig deployforutsetning, ikke her presentert som en skjult feil.
- CI har egne sikkerhetsskanninger og omfattende integrasjonstester. At disse er konfigurert betyr ikke at de er kjørt eller bestått i denne gjennomgangen.

## Verifikasjon

| Kontroll | Resultat |
|---|---|
| Java | Java 25 finnes lokalt. |
| Kompilering og enhetstester | Maven 3.9.12, Java 25, `mvn -B -pl openfilz-api -am -Dmaven.repo.local=/private/tmp/openfilz-review-cached-m2 test`. Kompilering lyktes. Surefire: **1 677 tester, 0 assertion-feil, 19 kjørefeil, 1 hoppet over**; altså 1 657 bestått. Bygget er rødt. |
| Årsak til testfeil | Alle 19 kjørefeil ligger i `ImageUtilsTest`. `libwebp-imageio.dylib` er x86_64, mens vertsmaskinen er ARM. Første feil er `UnsatisfiedLinkError`; de øvrige følger av at WebP-klassen ikke kan initialiseres. Dette verifiserer en plattformbegrensning i gjeldende avhengighetsoppsett, ikke en feil i en Linux-container. |
| MinIO-feilprobe | Reprodusert mot faktisk tjeneste og mocket MinIO-klient: innkommende strøm feiler, men `appendData()` returnerer suksess med offset 7. |
| Miljøvariabler | Feiler: 1 av 88 variabler mangler i 3 deploymål, se funn 12. |
| Compose-testskript | Feiler med kode 1 rett etter første beståtte kontroll, se funn 13. |
| Docker/Testcontainers | Docker-daemonen er utilgjengelig også med utvidet tilgang. Integrasjonstestene er ikke kjørt. |
| Helm | Helm CLI er ikke installert; chartene er lest, ikke rendret lokalt. |
| CVE-/containeranalyse | Ikke utført som en ny skanning; eksisterende CI-oppsett er gjennomgått. Ingen påstand om fravær av sårbare avhengigheter. |

Maven og avhengigheter ligger i midlertidige mapper. Rapportene fra enhetstestene ligger under `openfilz-api/target/surefire-reports/`. Hele Maven-loggen ligger i `/private/tmp/openfilz-review-tests-cached.log`, og reproduksjonen i `/private/tmp/OpenfilzMinioFailureProbe.java` med logg `/private/tmp/openfilz-review-minio-probe-agent.log`. Ingen produksjons- eller testkilde er endret.

## Anbefalt rekkefølge

1. Rett tap av innhold ved rollback og MinIOs frakoblede strømfeil (1–2).
2. Gjør hierarki- og TUS-operasjoner atomiske ved samtidighet (3–4).
3. Avgrens brukerstyrt nettverkstilgang når AI tilbys mindre betrodde brukere (5).
4. Samordne kvoter, JWT-validering og slettestatus i RAG (6–9).
5. Rett ressurslivssyklus og deploy-/testfeil (10–13).

Ingen av feilene er rettet som del av denne gjennomgangen. Rapporten er ment som et konkret grunnlag for separate rettinger med målrettede regresjonstester.
