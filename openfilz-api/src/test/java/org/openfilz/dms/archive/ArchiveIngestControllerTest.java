package org.openfilz.dms.archive;

import java.sql.DriverManager;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.openfilz.dms.dto.response.UploadResponse;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.security.OidcActor;
import org.openfilz.dms.service.*;
import org.springframework.core.io.*;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.r2dbc.connection.R2dbcTransactionManager;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import io.r2dbc.spi.*;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import reactor.core.publisher.*;
import reactor.core.scheduler.Schedulers;
import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@Testcontainers
class ArchiveIngestControllerTest {
    @Container static final PostgreSQLContainer<?> postgres=new PostgreSQLContainer<>("postgres:18.6-trixie");
    static DatabaseClient database;static TransactionalOperator tx;
    @BeforeAll static void schema() throws Exception {
        try(var connection=DriverManager.getConnection(postgres.getJdbcUrl(),postgres.getUsername(),postgres.getPassword());var sql=connection.createStatement()) {
            sql.execute("CREATE TABLE documents(id uuid PRIMARY KEY,storage_path text,metadata jsonb DEFAULT '{}'::jsonb); CREATE TABLE storage_cleanup(storage_path text PRIMARY KEY,requested_at timestamptz DEFAULT now())");
            for(String migration:List.of("V1_202612180900__archive_document_origins.sql","V1_202612181000__archive_access_audit.sql","V1_202612181100__archive_ingestion_receipts.sql"))
                try(var input=new ClassPathResource("db/migration/"+migration).getInputStream()){sql.execute(new String(input.readAllBytes(),StandardCharsets.UTF_8));}
        }
        var factory=ConnectionFactories.get(ConnectionFactoryOptions.builder().option(DRIVER,"postgresql").option(HOST,postgres.getHost())
                .option(PORT,postgres.getFirstMappedPort()).option(USER,postgres.getUsername()).option(PASSWORD,postgres.getPassword()).option(DATABASE,postgres.getDatabaseName()).build());
        database=DatabaseClient.create(factory);tx=TransactionalOperator.create(new R2dbcTransactionManager(factory));
    }
    final UUID workspace=UUID.randomUUID(),meeting=UUID.randomUUID(),source=UUID.randomUUID(),job=UUID.randomUUID(),lease=UUID.randomUUID(),initiator=UUID.randomUUID();
    final String issuer="https://issuer.example.test";
    final byte[] approved="%PDF-approved-original".getBytes(StandardCharsets.US_ASCII);
    final Map<UUID,Document> rows=new ConcurrentHashMap<>();final Map<String,byte[]> objects=new ConcurrentHashMap<>();
    final AtomicReference<String> technicalActor=new AtomicReference<>();
    ArchivePolicyClient policy;DocumentService documents;DocumentRepository repository;StorageService storage;StorageCleanupService cleanup;
    ArchiveIngestController controller;ArchiveDocumentOrigins origins;ArchivePolicyClient.Ingestion metadata;
    volatile CountDownLatch uploadBarrier;
    @BeforeEach void setup() {
        database.sql("TRUNCATE archive_ingestion_receipt,archive_access_audit,archive_document_origin,documents,storage_cleanup").then().block();
        policy=mock(ArchivePolicyClient.class);documents=mock(DocumentService.class);repository=mock(DocumentRepository.class);storage=mock(StorageService.class);
        origins=new ArchiveDocumentOrigins(database);cleanup=new StorageCleanupService(database,storage,tx);
        controller=new ArchiveIngestController(policy,origins,documents,repository,storage,tx,cleanup,database,"protocolflow-archive-worker");
        metadata=new ArchivePolicyClient.Ingestion(job,lease,workspace,meeting,"APPROVED_PROTOCOL",source,1,"approved.pdf",checksum(approved),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(metadata));
        when(repository.findByIdAndActive(any(),eq(true))).thenAnswer(invocation->Mono.justOrEmpty(rows.get((UUID)invocation.getArgument(0))));
        doAnswer(invocation->Mono.defer(()->{
            byte[] bytes=objects.get((String)invocation.getArgument(0));
            return bytes==null?Mono.empty():Mono.just(new ByteArrayResource(bytes));
        })).when(storage).loadFile(anyString());
        when(storage.deleteFile(anyString())).thenAnswer(invocation->Mono.fromRunnable(()->objects.remove((String)invocation.getArgument(0))));
        when(documents.uploadDocument(any(),isNull(),isNull(),eq(Map.of()),eq(true))).thenAnswer(invocation->{
            FilePart file=invocation.getArgument(0);
            return Mono.defer(()->DataBufferUtils.join(file.content()).flatMap(buffer->{
                byte[] bytes=new byte[buffer.readableByteCount()];buffer.read(bytes);DataBufferUtils.release(buffer);
                UUID id=UUID.randomUUID();String path="object-"+id;objects.put(path,bytes);
                rows.put(id,Document.builder().id(id).name(file.filename()).storagePath(path).size((long)bytes.length).build());
                Mono<Void> barrier=Mono.fromRunnable(()->{
                    if(uploadBarrier!=null)try{uploadBarrier.countDown();if(!uploadBarrier.await(5,TimeUnit.SECONDS))throw new IllegalStateException("Race barrier timed out");}
                    catch(InterruptedException e){Thread.currentThread().interrupt();throw new IllegalStateException(e);}
                }).subscribeOn(Schedulers.boundedElastic()).then();
                return barrier.then(ReactiveSecurityContextHolder.getContext()).doOnNext(context->technicalActor.set(context.getAuthentication().getName()))
                        .then(database.sql("INSERT INTO documents(id,storage_path) VALUES(:id,:path)").bind("id",id).bind("path",path).then())
                        .thenReturn(new UploadResponse(id,file.filename(),"application/pdf",(long)bytes.length));
            }));
        });
    }
    static String checksum(byte[] bytes) {try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));}catch(Exception e){throw new IllegalStateException(e);}}
    FilePart file(byte[] bytes) {
        var file=mock(FilePart.class);when(file.name()).thenReturn("file");when(file.filename()).thenReturn("browser-cannot-choose-authority.pdf");
        when(file.content()).thenReturn(Flux.defer(()->Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(bytes))));return file;
    }
    Jwt jwt(String subject) {return Jwt.withTokenValue("verified-machine-token").header("alg","RS256").issuer(issuer).subject(subject)
            .claim("scope",List.of("archive.ingest")).claim("archive_job",job.toString()).claim("archive_lease",lease.toString()).claim("workspace_id",workspace.toString()).build();}
    long count(String table) {return database.sql("SELECT count(*) AS count FROM "+table).map(row->row.get("count",Long.class)).one().block();}
    UUID ingest(byte[] bytes) {return controller.ingest(jwt("protocolflow-archive-worker"),job,file(bytes)).block().getBody().id();}
    @Test void meetingAttachmentUsesVerifiedFilenameAndOriginalBytesWithoutBroadeningAnnualAccess() {
        byte[] bytes="original office bytes".getBytes(StandardCharsets.UTF_8);
        metadata=new ArchivePolicyClient.Ingestion(job,lease,workspace,meeting,"MEETING_ATTACHMENT",source,1,"budget.xlsx",checksum(bytes),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(metadata));
        UUID id=ingest(bytes);
        assertThat(ingest(bytes)).isEqualTo(id);
        var origin=origins.find(workspace,id).block();
        assertThat(origin.kind()).isEqualTo(ArchiveDocumentKind.MEETING_ATTACHMENT);
        assertThat(origin.sourceId()).isEqualTo(source);
        assertThat(origin.sourceVersion()).isEqualTo(1);
        assertThat(objects.get(rows.get(id).getStoragePath())).isEqualTo(bytes);
        var captured=org.mockito.ArgumentCaptor.forClass(FilePart.class);
        verify(documents).uploadDocument(captured.capture(),isNull(),isNull(),eq(Map.of()),eq(true));
        assertThat(captured.getValue().filename()).isEqualTo("budget.xlsx");
        assertThat(captured.getValue().headers().getContentType().toString()).isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        var scope=new ArchivePolicyClient.Snapshot(workspace,UUID.randomUUID(),UUID.randomUUID(),"Workspace","Reader",false,false,List.of(meeting),List.of());
        assertThat(scope.allows(origin)).isFalse();
        assertThat(count("documents")).isEqualTo(1);
    }
    @Test void workerCannotIngestWorkingDocuments() {
        metadata=new ArchivePolicyClient.Ingestion(job,lease,workspace,meeting,"WORKING_DOCUMENT",source,1,"notes.docx",checksum(approved),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(metadata));
        assertThatThrownBy(()->ingest(approved)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(documents);
    }
    @Test void oauthStandardSpaceDelimitedScopesAlsoRemainSupported() {
        var token=Jwt.withTokenValue("verified-machine-token").header("alg","RS256").issuer(issuer).subject("protocolflow-archive-worker")
                .claim("scope","archive.ingest archive.read").claim("archive_job",job.toString()).claim("archive_lease",lease.toString()).claim("workspace_id",workspace.toString()).build();
        assertThat(controller.ingest(token,job,file(approved)).block().getBody().id()).isNotNull();
    }
    @Test void canonicalUploadRecordsVerifiedProvenanceAndBothServiceAndActualInitiator() {
        UUID id=ingest(approved);var origin=origins.find(workspace,id).block();
        assertThat(origin.kind()).isEqualTo(ArchiveDocumentKind.APPROVED_PROTOCOL);assertThat(origin.sourceId()).isEqualTo(source);
        assertThat(origin.actorSubject()).isEqualTo(initiator.toString());assertThat(origin.checksum()).isEqualTo(checksum(approved));
        assertThat(rows.get(id).getName()).isEqualTo("approved.pdf");
        assertThat(technicalActor.get()).isEqualTo(new OidcActor(issuer,"protocolflow-archive-worker").storageKey());
        var receipt=database.sql("SELECT * FROM archive_ingestion_receipt").fetch().one().block();
        assertThat(receipt).containsEntry("service_subject","protocolflow-archive-worker").containsEntry("initiator_subject",initiator.toString());
        verify(policy,times(2)).ingestion(job,lease);
    }
    @Test void lostAcknowledgementRetryReusesTheSameDocumentAndConflictingSourceHashIsRejected() {
        UUID first=ingest(approved);assertThat(ingest(approved)).isEqualTo(first);assertThat(count("documents")).isEqualTo(1);
        verify(documents,times(1)).uploadDocument(any(),isNull(),isNull(),anyMap(),eq(true));
        var changed=new ArchivePolicyClient.Ingestion(job,lease,workspace,meeting,"APPROVED_PROTOCOL",source,1,"approved.pdf","b".repeat(64),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(changed));
        assertThatThrownBy(()->ingest(approved)).isInstanceOfSatisfying(ResponseStatusException.class,error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(count("documents")).isEqualTo(1);assertThat(count("archive_ingestion_receipt")).isEqualTo(1);
    }
    @Test void mismatchedStoredBytesRollBackCatalogDocumentAndAuditAndQueueOrphanCleanup() {
        assertThatThrownBy(()->ingest("%PDF-wrong-content".getBytes())).isInstanceOfSatisfying(ResponseStatusException.class,error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(count("documents")).isZero();assertThat(count("archive_document_origin")).isZero();assertThat(count("archive_ingestion_receipt")).isZero();
        assertThat(count("storage_cleanup")).isEqualTo(1);cleanup.cleanupBatch().block();assertThat(objects).isEmpty();
    }
    @Test void userTokensAndForeignPolicyWorkspaceCannotCreateCanonicalArtifacts() {
        assertThatThrownBy(()->controller.ingest(jwt(initiator.toString()),job,file(approved)).block()).isInstanceOf(ResponseStatusException.class);
        var foreign=new ArchivePolicyClient.Ingestion(job,lease,UUID.randomUUID(),meeting,"APPROVED_PROTOCOL",source,1,"approved.pdf",checksum(approved),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(foreign));
        assertThatThrownBy(()->ingest(approved)).isInstanceOf(ResponseStatusException.class);assertThat(count("documents")).isZero();verifyNoInteractions(documents);
    }
    @Test void simultaneousDeliveryCommitsOneSourceAndCleansTheLosingObject() throws Exception {
        uploadBarrier=new CountDownLatch(2);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(()->ingest(approved));var second=executor.submit(()->ingest(approved));
            assertThat(first.get(20,TimeUnit.SECONDS)).isEqualTo(second.get(20,TimeUnit.SECONDS));
        }
        assertThat(count("documents")).isEqualTo(1);assertThat(count("archive_document_origin")).isEqualTo(1);assertThat(count("archive_ingestion_receipt")).isEqualTo(1);
        assertThat(count("storage_cleanup")).isEqualTo(1);cleanup.cleanupBatch().block();assertThat(objects).hasSize(1);
    }
    @Test void signedCopyAndApprovedProtocolRemainSeparateImmutableSources() {
        UUID approvedId=ingest(approved),signedJob=UUID.randomUUID(),signedLease=UUID.randomUUID(),signedSource=UUID.randomUUID();
        byte[] signed="%PDF-original-signed-copy".getBytes();
        var signedMetadata=new ArchivePolicyClient.Ingestion(signedJob,signedLease,workspace,meeting,"SIGNED_COPY",signedSource,1,"signed.pdf",checksum(signed),issuer,initiator);
        when(policy.ingestion(signedJob,signedLease)).thenReturn(Mono.just(signedMetadata));
        var token=Jwt.withTokenValue("verified-signed-copy-job").header("alg","RS256").issuer(issuer).subject("protocolflow-archive-worker")
                .claim("scope","archive.ingest").claim("archive_job",signedJob.toString()).claim("archive_lease",signedLease.toString()).claim("workspace_id",workspace.toString()).build();
        UUID signedId=controller.ingest(token,signedJob,file(signed)).block().getBody().id();
        assertThat(signedId).isNotEqualTo(approvedId);assertThat(count("documents")).isEqualTo(2);
        assertThat(origins.find(workspace,signedId).block().kind()).isEqualTo(ArchiveDocumentKind.SIGNED_COPY);
        assertThat(origins.find(workspace,approvedId).block().kind()).isEqualTo(ArchiveDocumentKind.APPROVED_PROTOCOL);
        assertThat(origins.find(workspace,signedId).block().checksum()).isEqualTo(checksum(signed));
    }
    @Test void sameSourceCannotBeReboundToADifferentMeetingEvenWithIdenticalBytes() {
        ingest(approved);
        var changed=new ArchivePolicyClient.Ingestion(job,lease,workspace,UUID.randomUUID(),"APPROVED_PROTOCOL",source,1,"approved.pdf",checksum(approved),issuer,initiator);
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(changed));
        assertThatThrownBy(()->ingest(approved)).isInstanceOfSatisfying(ResponseStatusException.class,error->assertThat(error.getStatusCode().value()).isEqualTo(409));
        assertThat(count("documents")).isEqualTo(1);
    }

    @Test void cancelledTransferRollsBackAndQueuesTheCapturedObjectForCleanup() throws Exception {
        var ready=Sinks.<Void>empty();
        when(policy.ingestion(job,lease)).thenReturn(Mono.just(metadata),Mono.defer(()->{ready.tryEmitEmpty();return Mono.never();}));
        reactor.test.StepVerifier.create(controller.ingest(jwt("protocolflow-archive-worker"),job,file(approved)))
                .then(()->ready.asMono().block(java.time.Duration.ofSeconds(5))).thenCancel().verify();
        for(int attempt=0;attempt<50 && count("storage_cleanup")==0;attempt++)Thread.sleep(20);
        assertThat(count("documents")).isZero();assertThat(count("archive_document_origin")).isZero();
        assertThat(count("storage_cleanup")).isEqualTo(1);cleanup.cleanupBatch().block();assertThat(objects).isEmpty();
    }

}
