# Oppfølging av backendgjennomgangen

Dato: 16. desember 2026.

Arbeidsbranch: [`developer`](https://github.com/datamann/openfilz-core/tree/developer).
Alle funn har eget issue, egen feature-branch, commits og åpen PR mot `developer`.
Ingen PR er merget, og auto-merge er ikke aktivert. `main` er uendret.

| Funn | Oppgave | Issue | PR |
|---|---|---|---|
| 1 | Varig filopprydding | [#1](https://github.com/datamann/openfilz-core/issues/1) | [#22](https://github.com/datamann/openfilz-core/pull/22) |
| 2 | MinIO-strømfeil | [#2](https://github.com/datamann/openfilz-core/issues/2) | [#16](https://github.com/datamann/openfilz-core/pull/16) |
| 3 | Mappehierarki og samtidighet | [#3](https://github.com/datamann/openfilz-core/issues/3) | [#23](https://github.com/datamann/openfilz-core/pull/23) |
| 4 | TUS-låsing | [#4](https://github.com/datamann/openfilz-core/issues/4) | [#24](https://github.com/datamann/openfilz-core/pull/24) |
| 5 | AI-nettverkspolicy | [#5](https://github.com/datamann/openfilz-core/issues/5) | [#20](https://github.com/datamann/openfilz-core/pull/20) |
| 6 | Atomiske kvoter | [#6](https://github.com/datamann/openfilz-core/issues/6) | [#26](https://github.com/datamann/openfilz-core/pull/26) |
| 7 | Kvoter ved versjonsrestore | [#7](https://github.com/datamann/openfilz-core/issues/7) | [#17](https://github.com/datamann/openfilz-core/pull/17) |
| 8 | JWT issuer og audience | [#8](https://github.com/datamann/openfilz-core/issues/8) | [#25](https://github.com/datamann/openfilz-core/pull/25) |
| 9 | Slettede dokumenter i RAG | [#9](https://github.com/datamann/openfilz-core/issues/9) | [#18](https://github.com/datamann/openfilz-core/pull/18) |
| 10 | Fil-I/O utenfor event loop | [#10](https://github.com/datamann/openfilz-core/issues/10) | [#19](https://github.com/datamann/openfilz-core/pull/19) |
| 11 | ZIP-opprydding ved avbrudd | [#11](https://github.com/datamann/openfilz-core/issues/11) | [#21](https://github.com/datamann/openfilz-core/pull/21) |
| 12 | CORS i deployoppsett | [#12](https://github.com/datamann/openfilz-core/issues/12) | [#15](https://github.com/datamann/openfilz-core/pull/15) |
| 13 | Compose-testskript | [#13](https://github.com/datamann/openfilz-core/issues/13) | [#14](https://github.com/datamann/openfilz-core/pull/14) |

## Viktig ved review og oppgradering

- PR #22 legger til migreringen `V1_202612160900__storage_cleanup_outbox.sql`.
  Fysisk sletting skjer asynkront fra `storage_cleanup`; overvåk køen og worker-loggene.
- PR #20 krever `OPENFILZ_AI_ALLOWED_BASE_URLS` / Helm `ai.allowedBaseUrls` for personlige
  OPENAI_COMPATIBLE-modellservere. Tom liste avviser brukerdefinerte adresser. Godkjenn lokale
  modellservere eksplisitt, og bruk egresskontroll for DNS-/redirect-grenser.
- PR #25 krever korrekt offentlig issuer og `openfilz-api` som token-audience. Eksisterende
  Keycloak-, MCP- og sync-klienter trenger audience-mapper før oppgradering.
- PR #26 bruker samme globale databaselås som audit for kvotekontroll frem til commit.
  Dokumentlagring serialiseres ved denne grensen; dette er et bevisst korrekthetsvalg.
- PR #14 gjenoppretter hele Compose-testløpet. Det avdekker eksisterende OnlyOffice-YAML-
  og portassertionsfeil: 33 kontroller består, 19 feiler, og skriptet returnerer korrekt status 1.
  Dette er dokumentert i PR-en og er ikke rapportert som et grønt Compose-testløp.

## Verifikasjon

De målrettede regresjonstestene er kjørt per fiks. PostgreSQL-testene bekrefter at motsatte
mappeflyttinger ikke lager sykluser, at én TUS-skriving per offset aksepteres, at kvoten ikke
overskrides ved parallelle DAO-/repository-skrivninger, og at rollback bevarer filinnhold.
Keycloak-integrasjonen for JWT-endringen består også.

En lokal `validation/backend-remediation`-branch kombinerer alle 13 fikser. Denne er ikke
pushet eller merget til `developer`. Samlet resultat: **1 690 testtilfeller, 0 feil, 0 kjørefeil,
1 hoppet over**. PostgreSQL-/Keycloak-regresjonene inngår i dette resultatet. Miljøvariabelkontrollen
består med **89 variabler i 3 deploymål**. Alle 13 PR-er er kontrollert som åpne, mergebare og uten
auto-merge ved ferdigstilling.

CI-workflowen [Backend remediation checks](https://github.com/datamann/openfilz-core/actions/workflows/backend-remediation.yml)
tester PR-er mot developer. **Linux-CI er grønn på alle 13 PR-er**, inkludert WebP-testene. CORS-PR-ens ekstra
miljøvariabelkontroll er også grønn. Lokal testlogg: `/private/tmp/openfilz-remediation/combined-tests.log`.

Den kjente WebP-bibliotekfeilen på macOS ARM er ikke en del av de 13 fiksene. `ImageUtilsTest`
utelates fra den lokale samlede kjøringen; Linux-CI kjører også denne klassen.

Den lokale endringen i `.gitignore` fra før arbeidet er bevart og er ikke tatt med i committene.
