package org.openfilz.dms.archive;

import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.service.DocumentService;
import org.openfilz.dms.service.StorageCleanupService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveUploadService {
    private final ArchiveDocumentAccess access;
    private final ArchiveDocumentOrigins origins;
    private final DocumentService documents;
    private final DocumentRepository repository;
    private final TransactionalOperator tx;
    private final StorageCleanupService cleanup;
    public ArchiveUploadService(ArchiveDocumentAccess access,ArchiveDocumentOrigins origins,DocumentService documents,
            DocumentRepository repository,TransactionalOperator tx,StorageCleanupService cleanup) {
        this.access=access;this.origins=origins;this.documents=documents;this.repository=repository;this.tx=tx;this.cleanup=cleanup;
    }
    Mono<ArchivePolicyClient.Snapshot> authorize(ArchiveAccessContext context,UUID meeting) {
        return access.scope(context).flatMap(scope->context.roles().contains("CONTRIBUTOR") && scope.uploader() &&
                scope.uploadMeetings().stream().anyMatch(choice->choice.id().equals(meeting)) ? Mono.just(scope):
                Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN)));
    }
    public Mono<ArchiveReadController.FileInfo> upload(ArchiveAccessContext context,UUID meeting,FilePart file) {
        if(meeting==null || file.filename().isBlank() || file.filename().length()>255 ||
                file.filename().chars().anyMatch(ch->ch<32 || ch==127 || ch=='/' || ch=='\\'))
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid file name or meeting"));
        return authorize(context,meeting).then(Mono.defer(()-> {
            MessageDigest digest;
            try {digest=MessageDigest.getInstance("SHA-256");}catch(java.security.NoSuchAlgorithmException e){return Mono.error(e);}
            var tracked=new AtomicReference<Document>();
            FilePart checked=new FilePart() {
                public String name(){return file.name();}
                public String filename(){return file.filename();}
                public HttpHeaders headers(){return file.headers();}
                public Flux<DataBuffer> content(){return file.content().doOnNext(buffer->{
                    try(var buffers=buffer.readableByteBuffers()){while(buffers.hasNext())digest.update(buffers.next().asReadOnlyBuffer());}
                });}
                public Mono<Void> delete(){return file.delete();}
                // Some storage implementations use transferTo rather than content(). The
                // decorator must still hash the bytes written, without retaining buffers.
                public Mono<Void> transferTo(Path destination){return org.springframework.core.io.buffer.DataBufferUtils.write(content(),destination);}
            };
            var actor=UsernamePasswordAuthenticationToken.authenticated(context.actor().storageKey(),null,java.util.List.of());
            return documents.uploadDocument(checked,null,null,Map.of(),true)
                    .flatMap(saved->{
                        if(saved.id()==null || saved.isError())return Mono.error(new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,"Archive upload failed"));
                        return repository.findByIdAndActive(saved.id(),true)
                                .switchIfEmpty(Mono.error(new IllegalStateException("Uploaded document missing")));
                    }).doOnNext(tracked::set)
                    // Recheck after bytes arrive, before publishing protected provenance.
                    .flatMap(saved->authorize(context,meeting).then(Mono.defer(()->origins.recordVerifiedSource(saved.getId(),context,meeting,
                            ArchiveDocumentKind.MEETING_ATTACHMENT,null,null,HexFormat.of().formatHex(digest.digest()))))
                            .map(origin->ArchiveReadController.FileInfo.of(new ArchiveDocumentAccess.AuthorizedDocument(saved,origin))))
                    .as(tx::transactional).contextWrite(ReactiveSecurityContextHolder.withAuthentication(actor))
                    .onErrorResume(error->{
                        var saved=tracked.get();
                        return (saved==null?Mono.<Void>empty():cleanup.enqueue(saved.getStoragePath()))
                                .onErrorResume(cleanupError->{error.addSuppressed(cleanupError);return Mono.empty();})
                                .then(Mono.error(error));
                    });
        }));
    }
}
