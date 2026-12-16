package org.openfilz.dms.service.impl;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.dto.request.DeleteRequest;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.enums.AccessType;
import org.openfilz.dms.enums.DocumentType;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.service.*;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import java.util.List;
import java.util.UUID;
import static org.mockito.Mockito.*;
class DocumentDeleteOutboxTest {
    @Test void failedDatabaseDeletionNeverRemovesThePhysicalFile() {
        var dao = mock(DocumentDAO.class);
        var tx = mock(TransactionalOperator.class);
        when(tx.transactional(org.mockito.ArgumentMatchers.<Mono<Void>>any())).thenAnswer(i -> i.getArgument(0));
        var storage = mock(StorageService.class);
        var audit = mock(AuditService.class);
        var outbox = mock(StorageCleanupService.class);
        var service = new DocumentDefaultDeleteService(dao, tx, storage, audit, mock(MetadataPostProcessor.class));
        service.storageCleanupService = outbox;
        UUID id = UUID.randomUUID();
        var doc = Document.builder().id(id).type(DocumentType.FILE).storagePath("keep").build();
        when(dao.findById(id, AccessType.RWD)).thenReturn(Mono.just(doc));
        when(outbox.enqueue("keep")).thenReturn(Mono.empty());
        when(dao.delete(doc)).thenReturn(Mono.error(new IllegalStateException("database rollback")));
        when(audit.logAction(any(), any(), eq(id))).thenReturn(Mono.empty());
        StepVerifier.create(service.deleteFiles(new DeleteRequest(List.of(id))))
                .expectErrorMessage("database rollback").verify();
        verify(outbox).enqueue("keep");
        verifyNoInteractions(storage);
    }
}
