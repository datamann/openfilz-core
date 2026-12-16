package org.openfilz.dms.service.quota;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.enums.DocumentType;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import static org.mockito.Mockito.*;
class DocumentQuotaWriteGuardTest {
    @Test void quotaUsesFreshUsageOnlyAfterAcquiringTheCommitLock() {
        var quota = mock(StorageQuotaService.class);
        ObjectProvider<StorageQuotaService> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(quota);
        var acquired = Sinks.<Void>one();
        var guard = new DocumentQuotaWriteGuard(null, provider, null) {
            protected Mono<Void> acquireLock() { return acquired.asMono(); }
            protected Mono<Long> currentActiveSize(Document doc) { return Mono.just(80L); }
        };
        var doc = Document.builder().type(DocumentType.FILE).createdBy("owner").name("f").size(100L).build();
        when(quota.checkFileSize("f", 100L)).thenReturn(Mono.empty());
        when(quota.checkStorageForUser("owner", 20L)).thenReturn(Mono.error(new IllegalStateException("quota")));
        StepVerifier.create(guard.check(doc)).then(() -> {
            verifyNoInteractions(quota); acquired.tryEmitEmpty();
        }).expectErrorMessage("quota").verify();
        verify(quota).checkStorageForUser("owner", 20L);
    }
}
