package org.openfilz.dms.archive;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.security.OidcActor;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ArchiveDocumentAccessTest {
    final ArchivePolicyClient policy=mock(ArchivePolicyClient.class);
    final ArchiveDocumentOrigins origins=mock(ArchiveDocumentOrigins.class);
    final DocumentRepository documents=mock(DocumentRepository.class);
    final ArchiveDocumentAccess access=new ArchiveDocumentAccess(policy,origins,documents);
    final UUID workspace=UUID.randomUUID(),meeting=UUID.randomUUID(),document=UUID.randomUUID();
    final ArchiveAccessContext context=new ArchiveAccessContext(new OidcActor("https://issuer",UUID.randomUUID().toString()),workspace,UUID.randomUUID(),Set.of("READER"));
    ArchiveDocumentOrigin origin(UUID tenant,ArchiveDocumentKind kind) {
        return new ArchiveDocumentOrigin(document,tenant,meeting,kind,UUID.randomUUID(),1,"a".repeat(64),"issuer","subject",null);
    }
    ArchivePolicyClient.Snapshot snapshot(boolean board) {
        return new ArchivePolicyClient.Snapshot(workspace,context.contextId(),UUID.fromString(context.actor().subject()),"Party","Reader",board,false,List.of(meeting),List.of());
    }
    @Test void annualReaderCannotReadAttachmentsOrForeignDocumentsEvenWithKnownIds() {
        when(policy.current(context)).thenReturn(Mono.just(snapshot(false)));
        for(var forbidden:List.of(origin(workspace,ArchiveDocumentKind.MEETING_ATTACHMENT),origin(UUID.randomUUID(),ArchiveDocumentKind.APPROVED_PROTOCOL))) {
            when(origins.find(workspace,document)).thenReturn(Mono.just(forbidden));
            assertThatThrownBy(()->access.read(context,document).block()).isInstanceOfSatisfying(ResponseStatusException.class,
                    error->assertThat(error.getStatusCode().value()).isEqualTo(404));
        }
        verifyNoInteractions(documents);
    }
    @Test void listingFiltersBeforeLookingUpFileDetails() {
        when(policy.current(context)).thenReturn(Mono.just(snapshot(false)));
        when(origins.inWorkspace(workspace)).thenReturn(Flux.just(origin(workspace,ArchiveDocumentKind.MEETING_ATTACHMENT),
                origin(workspace,ArchiveDocumentKind.SIGNED_COPY)));
        when(documents.findByIdAndActive(document,true)).thenReturn(Mono.just(Document.builder().id(document).name("Approved").build()));
        assertThat(access.list(context).collectList().block()).hasSize(1);
        verify(documents,times(1)).findByIdAndActive(document,true);
    }
    @Test void revocationOrPolicyFailurePreventsStorageLookup() {
        when(policy.current(context)).thenReturn(Mono.error(new ResponseStatusException(org.springframework.http.HttpStatus.UNAUTHORIZED)));
        assertThatThrownBy(()->access.read(context,document).block()).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(origins,documents);
    }
    @Test void roleAloneNeverReplacesWorkspaceAndMeetingPolicy() {
        assertThat(snapshot(true).allows(origin(UUID.randomUUID(),ArchiveDocumentKind.WORKING_DOCUMENT))).isFalse();
        assertThat(snapshot(true).allows(origin(workspace,ArchiveDocumentKind.WORKING_DOCUMENT))).isTrue();
        var noRole=new ArchiveAccessContext(context.actor(),workspace,context.contextId(),Set.of("AUDITOR"));
        assertThatThrownBy(()->access.scope(noRole).block()).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(policy);
    }
}
