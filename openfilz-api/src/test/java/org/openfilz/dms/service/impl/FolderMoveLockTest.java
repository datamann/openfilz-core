package org.openfilz.dms.service.impl;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.service.*;
import org.openfilz.dms.service.quota.StorageQuotaService;
import org.openfilz.dms.utils.*;
import org.openfilz.dms.dto.request.MoveRequest;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import static org.mockito.Mockito.*;
class FolderMoveLockTest {
    @Test void hierarchyIsNotReadBeforeTheSharedLockIsAcquired() {
        var tx = mock(TransactionalOperator.class);
        when(tx.transactional(org.mockito.ArgumentMatchers.<Mono<Void>>any())).thenAnswer(i -> i.getArgument(0));
        var dao = mock(DocumentDAO.class);
        var db = mock(DatabaseClient.class);
        var sql = mock(DatabaseClient.GenericExecuteSpec.class);
        var acquired = Sinks.<Void>one();
        when(db.sql("SELECT pg_advisory_xact_lock(44003)")).thenReturn(sql);
        when(sql.then()).thenReturn(acquired.asMono());
        var service = new DocumentServiceImpl(tx, mock(StorageService.class), mock(ObjectMapper.class),
                mock(AuditService.class), mock(JsonUtils.class), dao, mock(SaveDocumentService.class),
                mock(MetadataPostProcessor.class), mock(DocumentDeleteService.class),
                mock(BlankDocumentGenerator.class), mock(StorageQuotaService.class));
        service.hierarchyDatabaseClient = db;
        StepVerifier.create(service.moveFolders(new MoveRequest(List.of(), null, false)))
                .then(() -> { verifyNoInteractions(dao); acquired.tryEmitEmpty(); }).verifyComplete();
    }
}
