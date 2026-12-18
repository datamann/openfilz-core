package org.openfilz.dms.archive;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.dto.response.UploadResponse;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.security.OidcActor;
import org.openfilz.dms.service.*;
import org.springframework.core.io.buffer.*;
import org.springframework.http.*;
import org.springframework.http.codec.multipart.FilePart;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ArchiveUploadServiceTest {
    ArchiveDocumentAccess access=mock(ArchiveDocumentAccess.class);
    ArchiveDocumentOrigins origins=mock(ArchiveDocumentOrigins.class);
    DocumentService documents=mock(DocumentService.class);
    DocumentRepository repository=mock(DocumentRepository.class);
    TransactionalOperator tx=mock(TransactionalOperator.class);
    StorageCleanupService cleanup=mock(StorageCleanupService.class);
    StorageService storage=mock(StorageService.class);
    ArchiveUploadService uploads=new ArchiveUploadService(access,origins,documents,repository,storage,tx,cleanup);
    UUID workspace=UUID.randomUUID(),meeting=UUID.randomUUID(),id=UUID.randomUUID();
    ArchiveAccessContext context=new ArchiveAccessContext(new OidcActor("https://issuer",UUID.randomUUID().toString()),workspace,UUID.randomUUID(),Set.of("READER","CONTRIBUTOR"));
    FilePart file=mock(FilePart.class);
    ArchivePolicyClient.Snapshot scope(boolean uploader) {
        return new ArchivePolicyClient.Snapshot(workspace,context.contextId(),UUID.fromString(context.actor().subject()),"Party","Secretary",true,uploader,List.of(),
                uploader?List.of(new ArchivePolicyClient.MeetingChoice(meeting,"Meeting",null)):List.of());
    }
    @BeforeEach void setup() {
        when(file.filename()).thenReturn("attachment.txt");when(file.name()).thenReturn("file");when(file.headers()).thenReturn(new HttpHeaders());
        when(file.content()).thenReturn(Flux.defer(()->Flux.just(DefaultDataBufferFactory.sharedInstance.wrap("test".getBytes(StandardCharsets.UTF_8)))));
        when(tx.transactional(any(Mono.class))).thenAnswer(invocation->invocation.getArgument(0));
        when(access.scope(context)).thenReturn(Mono.just(scope(true)));
        doReturn(Mono.just(new org.springframework.core.io.ByteArrayResource("test".getBytes(StandardCharsets.UTF_8)))).when(storage).loadFile(anyString());
    }
    @Test void onlyMeetingScopedAttachmentsAreCreatedAndHashUsesActualBytes() {
        when(documents.uploadDocument(any(),isNull(),isNull(),eq(java.util.Map.of()),eq(true))).thenAnswer(invocation->{
            FilePart checked=invocation.getArgument(0);
            return DataBufferUtils.join(checked.content()).map(buffer->{DataBufferUtils.release(buffer);return new UploadResponse(id,"attachment.txt","text/plain",4L);});
        });
        var saved=Document.builder().id(id).name("attachment.txt").size(4L).storagePath("private-object").build();
        when(repository.findByIdAndActive(id,true)).thenReturn(Mono.just(saved));
        when(origins.recordVerifiedSource(eq(id),eq(context),eq(meeting),eq(ArchiveDocumentKind.MEETING_ATTACHMENT),isNull(),isNull(),anyString()))
                .thenAnswer(invocation->Mono.just(new ArchiveDocumentOrigin(id,workspace,meeting,ArchiveDocumentKind.MEETING_ATTACHMENT,null,null,
                        invocation.getArgument(6),context.actor().issuer(),context.actor().subject(),null)));
        assertThat(uploads.upload(context,meeting,file).block().kind()).isEqualTo(ArchiveDocumentKind.MEETING_ATTACHMENT);
        verify(origins).recordVerifiedSource(id,context,meeting,ArchiveDocumentKind.MEETING_ATTACHMENT,null,null,
                "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08");
        verify(access,times(2)).scope(context);
    }
    @Test void readerOrForeignMeetingCannotStartStorageUpload() {
        when(access.scope(context)).thenReturn(Mono.just(scope(false)));
        assertThatThrownBy(()->uploads.upload(context,meeting,file).block()).isInstanceOf(ResponseStatusException.class);
        when(access.scope(context)).thenReturn(Mono.just(scope(true)));
        assertThatThrownBy(()->uploads.upload(context,UUID.randomUUID(),file).block()).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(documents,origins,repository);
    }
    @Test void unsafeFileNamesCannotReachStorage() {
        for(String name:List.of("../private.txt","folder\\private.txt","header\r\nattack.txt")) {
            when(file.filename()).thenReturn(name);
            assertThatThrownBy(()->uploads.upload(context,meeting,file).block()).isInstanceOf(ResponseStatusException.class);
        }
        verifyNoInteractions(access,documents);
    }
    @Test void revokedPermissionAfterTransferPreventsProvenanceAndSchedulesCleanup() {
        when(documents.uploadDocument(any(),isNull(),isNull(),anyMap(),eq(true))).thenReturn(Mono.just(new UploadResponse(id,"attachment.txt","text/plain",4L)));
        when(repository.findByIdAndActive(id,true)).thenReturn(Mono.just(Document.builder().id(id).storagePath("orphan-object").build()));
        when(access.scope(context)).thenReturn(Mono.just(scope(true)),Mono.just(scope(false)));
        when(cleanup.enqueue("orphan-object")).thenReturn(Mono.empty());
        assertThatThrownBy(()->uploads.upload(context,meeting,file).block()).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(origins);verify(cleanup).enqueue("orphan-object");
    }
}
