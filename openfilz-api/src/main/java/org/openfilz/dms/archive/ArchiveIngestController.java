package org.openfilz.dms.archive;

import java.nio.file.Path;
import java.util.*;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.security.OidcActor;
import org.openfilz.dms.service.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.*;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/archive/ingest")
@ConditionalOnProperty(name={"openfilz.archive.enabled","openfilz.archive.ingest.enabled"},havingValue="true")
public class ArchiveIngestController {
    public record Receipt(UUID id) { }
    private final ArchivePolicyClient policy;
    private final ArchiveDocumentOrigins origins;
    private final ArchiveStoredUploads uploads;
    private final DatabaseClient database;
    private final String worker;
    public ArchiveIngestController(ArchivePolicyClient policy,ArchiveDocumentOrigins origins,DocumentService documents,
            DocumentRepository repository,StorageService storage,TransactionalOperator tx,StorageCleanupService cleanup,DatabaseClient database,
            @Value("${openfilz.archive.ingest.client-id:protocolflow-archive-worker}") String worker) {
        this.policy=policy;this.origins=origins;this.uploads=new ArchiveStoredUploads(origins,documents,repository,storage,tx,cleanup);this.database=database;this.worker=worker;
    }
    @PostMapping(value="/{job}",consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Mono<ResponseEntity<Receipt>> ingest(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID job,@RequestPart("file") FilePart file) {
        try {
            if(!worker.equals(jwt.getSubject()) || new org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter().convert(jwt).stream().noneMatch(authority->"SCOPE_archive.ingest".equals(authority.getAuthority())))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            if(!job.toString().equals(jwt.getClaimAsString("archive_job")))throw new ResponseStatusException(HttpStatus.FORBIDDEN);
            UUID lease=UUID.fromString(jwt.getClaimAsString("archive_lease")),workspace=UUID.fromString(jwt.getClaimAsString("workspace_id"));
            var service=OidcActor.fromVerifiedJwt(jwt);
            return policy.ingestion(job,lease).flatMap(metadata->{
                validate(metadata,workspace,service);
                return existing(metadata).switchIfEmpty(Mono.defer(()->create(metadata,service,file)))
                        .onErrorResume(DataIntegrityViolationException.class,error->existing(metadata).switchIfEmpty(Mono.error(error)))
                        .flatMap(document->receipt(metadata,service,document).thenReturn(ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Receipt(document))));
            });
        }catch(IllegalArgumentException | NullPointerException malformed){throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Invalid ingestion context");}
    }
    private void validate(ArchivePolicyClient.Ingestion metadata,UUID workspace,OidcActor service) {
        try {
            if(!workspace.equals(metadata.workspaceId()) || !service.issuer().equals(metadata.initiatorIssuer()) || metadata.meetingId()==null || metadata.sourceId()==null
                    || metadata.initiatorId()==null || metadata.sourceVersion()<1 || !(ArchiveDocumentKind.valueOf(metadata.kind()).immutableArtifact() || ArchiveDocumentKind.valueOf(metadata.kind()) == ArchiveDocumentKind.MEETING_ATTACHMENT)
                    || !ArchiveStoredUploads.validFilename(metadata.filename()) || metadata.checksum()==null || !metadata.checksum().matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid verified source");
        }catch(IllegalArgumentException | NullPointerException invalid){throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Invalid ingestion policy");}
    }
    private Mono<UUID> existing(ArchivePolicyClient.Ingestion metadata) {
        return origins.bySource(metadata.workspaceId(),ArchiveDocumentKind.valueOf(metadata.kind()),metadata.sourceId(),metadata.sourceVersion()).flatMap(origin->
                metadata.meetingId().equals(origin.meetingId()) && metadata.checksum().equals(origin.checksum())?Mono.just(origin.documentId()):Mono.error(new ResponseStatusException(HttpStatus.CONFLICT,"Archive source checksum conflict")));
    }
    private Mono<UUID> create(ArchivePolicyClient.Ingestion metadata,OidcActor service,FilePart original) {
        FilePart file=new FilePart() {
            public String name(){return original.name();} public String filename(){return metadata.filename();}
            public HttpHeaders headers(){var headers=new HttpHeaders();headers.setContentType(ArchiveDocumentKind.valueOf(metadata.kind()) == ArchiveDocumentKind.MEETING_ATTACHMENT
                    ? org.springframework.http.MediaTypeFactory.getMediaType(metadata.filename()).orElse(MediaType.APPLICATION_OCTET_STREAM) : MediaType.APPLICATION_PDF);return headers;}
            public Flux<DataBuffer> content(){return original.content();} public Mono<Void> delete(){return original.delete();}
            public Mono<Void> transferTo(Path path){return original.transferTo(path);}
        };
        var actor=new OidcActor(metadata.initiatorIssuer(),metadata.initiatorId().toString());
        var provenance=new ArchiveAccessContext(actor,metadata.workspaceId(),metadata.jobId(),Set.of("CONTRIBUTOR"));
        return uploads.store(provenance,service,metadata.meetingId(),ArchiveDocumentKind.valueOf(metadata.kind()),metadata.sourceId(),metadata.sourceVersion(),metadata.checksum(),file,
                ()->policy.ingestion(metadata.jobId(),metadata.leaseId()).flatMap(current->metadata.equals(current)?Mono.empty():Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED))))
                .map(ArchiveReadController.FileInfo::id);
    }
    private Mono<Void> receipt(ArchivePolicyClient.Ingestion metadata,OidcActor service,UUID document) {
        return database.sql("""
                INSERT INTO archive_ingestion_receipt(id,workspace_id,job_id,lease_id,document_id,service_issuer,service_subject,initiator_issuer,initiator_subject,checksum)
                VALUES(:id,:workspace,:job,:lease,:document,:issuer,:service,:initiatorIssuer,:initiator,:checksum)
                ON CONFLICT(workspace_id,job_id) DO NOTHING
                """).bind("id",UUID.randomUUID()).bind("workspace",metadata.workspaceId()).bind("job",metadata.jobId()).bind("lease",metadata.leaseId()).bind("document",document)
                .bind("issuer",service.issuer()).bind("service",service.subject()).bind("initiatorIssuer",metadata.initiatorIssuer()).bind("initiator",metadata.initiatorId().toString())
                .bind("checksum",metadata.checksum()).then();
    }
}
