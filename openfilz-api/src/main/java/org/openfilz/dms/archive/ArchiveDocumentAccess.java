package org.openfilz.dms.archive;

import java.util.UUID;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@Service
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveDocumentAccess {
    public record AuthorizedDocument(Document document,ArchiveDocumentOrigin origin) { }
    private final ArchivePolicyClient policy;
    private final ArchiveDocumentOrigins origins;
    private final DocumentRepository documents;
    public ArchiveDocumentAccess(ArchivePolicyClient policy,ArchiveDocumentOrigins origins,DocumentRepository documents) {
        this.policy=policy;this.origins=origins;this.documents=documents;
    }
    public Mono<ArchivePolicyClient.Snapshot> scope(ArchiveAccessContext context) {
        if(!context.roles().contains("READER") && !context.roles().contains("CONTRIBUTOR"))
            return Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN));
        return policy.current(context);
    }
    public Mono<AuthorizedDocument> read(ArchiveAccessContext context,UUID document) {
        return scope(context).flatMap(scope->origins.find(context.workspaceId(),document).filter(scope::allows))
                .flatMap(origin->documents.findByIdAndActive(origin.documentId(),true).map(file->new AuthorizedDocument(file,origin)))
                .switchIfEmpty(Mono.error(new ResponseStatusException(HttpStatus.NOT_FOUND)));
    }
    public Flux<AuthorizedDocument> list(ArchiveAccessContext context) {
        return scope(context).flatMapMany(scope->origins.inWorkspace(context.workspaceId()).filter(scope::allows))
                .concatMap(origin->documents.findByIdAndActive(origin.documentId(),true).map(file->new AuthorizedDocument(file,origin)));
    }
}
