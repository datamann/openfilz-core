package org.openfilz.dms.service.impl;

import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.dto.response.DocumentVersionInfo;
import org.openfilz.dms.enums.AccessType;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.service.*;
import org.openfilz.dms.service.quota.StorageQuotaService;
import org.openfilz.dms.utils.JsonUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import java.time.OffsetDateTime;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.openfilz.dms.enums.DocumentType.FILE;

class DocumentVersionRestoreQuotaTest {
    @Test
    void restoreChecksGrowthBeforeWritingStorage() {
        var dao = mock(DocumentDAO.class);
        var storage = mock(StorageService.class);
        var quota = mock(StorageQuotaService.class);
        var service = new DocumentVersionServiceImpl(dao, storage, mock(AuditService.class),
                mock(MetadataPostProcessor.class), mock(TransactionalOperator.class), mock(JsonUtils.class),
                mock(ObjectProvider.class), mock(DocumentIntegrityService.class), quota);
        var id = UUID.randomUUID();
        var doc = Document.builder().id(id).type(FILE).name("report.pdf").size(10L).storagePath("object").build();
        when(dao.findById(id, AccessType.RWD)).thenReturn(Mono.just(doc));
        when(storage.listFileVersions("object")).thenReturn(Flux.just(
                new DocumentVersionInfo("old", OffsetDateTime.now(), 100L, false)));
        when(quota.checkFileSize("report.pdf", 100L)).thenReturn(Mono.empty());
        when(quota.checkStorage(90L)).thenReturn(Mono.error(new IllegalStateException("quota exceeded")));
        StepVerifier.create(service.restoreVersion(id, "old"))
                .expectErrorMessage("quota exceeded").verify();
        verify(storage, never()).restoreFileVersion(anyString(), anyString());
    }
}
