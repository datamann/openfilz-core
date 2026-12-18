package org.openfilz.dms.archive;

import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.security.OidcActor;
import org.openfilz.dms.service.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** Shared storage transaction. Callers must supply verified provenance and a fresh pre-commit authorization check. */
final class ArchiveStoredUploads {
    private final ArchiveDocumentOrigins origins;
    private final DocumentService documents;
    private final DocumentRepository repository;
    private final StorageService storage;
    private final TransactionalOperator tx;
    private final StorageCleanupService cleanup;
    ArchiveStoredUploads(ArchiveDocumentOrigins origins,DocumentService documents,DocumentRepository repository,
            StorageService storage,TransactionalOperator tx,StorageCleanupService cleanup) {
        this.origins=origins;this.documents=documents;this.repository=repository;this.storage=storage;this.tx=tx;this.cleanup=cleanup;
    }
    static boolean validFilename(String filename) {
        return filename!=null && !filename.isBlank() && filename.length()<=255 &&
                filename.chars().noneMatch(ch->ch<32 || ch==127 || ch=='/' || ch=='\\');
    }
    Mono<ArchiveReadController.FileInfo> store(ArchiveAccessContext provenance,OidcActor technicalActor,UUID meeting,
            ArchiveDocumentKind kind,UUID source,Integer version,String expectedChecksum,FilePart file,Supplier<Mono<Void>> authorize) {
        return Mono.defer(()-> {
            if(!validFilename(file.filename()))return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid archive filename"));
            var tracked=new AtomicReference<Document>();
            var actor=UsernamePasswordAuthenticationToken.authenticated(technicalActor.storageKey(),null,List.of());
            Mono<ArchiveReadController.FileInfo> transfer=documents.uploadDocument(file,null,null,Map.of(),true).flatMap(saved->{
                if(saved.id()==null || saved.isError())return Mono.error(new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,"Archive upload failed"));
                return repository.findByIdAndActive(saved.id(),true).switchIfEmpty(Mono.error(new IllegalStateException("Uploaded document missing")));
            }).doOnNext(tracked::set).flatMap(saved->storedChecksum(saved.getStoragePath()).flatMap(hash->{
                if(expectedChecksum!=null && !expectedChecksum.equals(hash))return Mono.error(new ResponseStatusException(HttpStatus.CONFLICT,"Archive checksum mismatch"));
                return Mono.defer(authorize).then(Mono.defer(()->origins.recordVerifiedSource(saved.getId(),provenance,meeting,kind,source,version,hash)))
                        .map(origin->ArchiveReadController.FileInfo.of(new ArchiveDocumentAccess.AuthorizedDocument(saved,origin)));
            })).as(tx::transactional).contextWrite(ReactiveSecurityContextHolder.withAuthentication(actor));
            return Mono.usingWhen(Mono.just(tracked),ignored->transfer,
                    ignored->Mono.empty(),
                    (ignored,error)->cleanup(tracked).onErrorResume(cleanupError->{error.addSuppressed(cleanupError);return Mono.empty();}),
                    ignored->cleanup(tracked));
        });
    }
    private Mono<Void> cleanup(AtomicReference<Document> tracked) {
        var saved=tracked.get();
        return saved==null?Mono.empty():cleanup.enqueue(saved.getStoragePath());
    }
    /** Hash stored bytes, including storage retry behavior; never aggregate the object in memory. */
    private Mono<String> storedChecksum(String path) {
        return storage.loadFile(path).switchIfEmpty(Mono.error(new IllegalStateException("Stored archive object missing"))).flatMap(resource->Mono.fromCallable(()-> {
            var digest=MessageDigest.getInstance("SHA-256");
            try(var input=resource.getInputStream();var output=new DigestOutputStream(java.io.OutputStream.nullOutputStream(),digest)) { input.transferTo(output); }
            return HexFormat.of().formatHex(digest.digest());
        }).subscribeOn(Schedulers.boundedElastic()));
    }
}
