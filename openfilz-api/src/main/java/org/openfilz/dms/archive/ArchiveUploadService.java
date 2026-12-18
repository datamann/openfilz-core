package org.openfilz.dms.archive;

import java.util.UUID;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.service.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@Service
@ConditionalOnProperty(name="openfilz.archive.enabled",havingValue="true")
public class ArchiveUploadService {
    private final ArchiveDocumentAccess access;
    private final ArchiveStoredUploads uploads;
    public ArchiveUploadService(ArchiveDocumentAccess access,ArchiveDocumentOrigins origins,DocumentService documents,
            DocumentRepository repository,StorageService storage,TransactionalOperator tx,StorageCleanupService cleanup) {
        this.access=access;this.uploads=new ArchiveStoredUploads(origins,documents,repository,storage,tx,cleanup);
    }
    Mono<ArchivePolicyClient.Snapshot> authorize(ArchiveAccessContext context,UUID meeting) {
        return access.scope(context).flatMap(scope->context.roles().contains("CONTRIBUTOR") && scope.uploader() &&
                scope.uploadMeetings().stream().anyMatch(choice->choice.id().equals(meeting)) ? Mono.just(scope):
                Mono.error(new ResponseStatusException(HttpStatus.FORBIDDEN)));
    }
    public Mono<ArchiveReadController.FileInfo> upload(ArchiveAccessContext context,UUID meeting,FilePart file) {
        if(meeting==null || !ArchiveStoredUploads.validFilename(file.filename()))
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid file name or meeting"));
        return authorize(context,meeting).then(Mono.defer(()->uploads.store(context,context.actor(),meeting,ArchiveDocumentKind.MEETING_ATTACHMENT,
                null,null,null,file,()->authorize(context,meeting).then())));
    }
}
