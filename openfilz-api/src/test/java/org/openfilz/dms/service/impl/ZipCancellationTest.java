package org.openfilz.dms.service.impl;

import org.junit.jupiter.api.Test;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.service.*;
import org.openfilz.dms.service.quota.StorageQuotaService;
import org.openfilz.dms.utils.*;
import org.springframework.core.io.Resource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import java.nio.file.*;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ZipCancellationTest {
    @Test
    void cancellingGenerationRemovesItsTemporaryArchive() throws Exception {
        var service = new DocumentServiceImpl(mock(TransactionalOperator.class), mock(StorageService.class),
                mock(ObjectMapper.class), mock(AuditService.class), mock(JsonUtils.class), mock(DocumentDAO.class),
                mock(SaveDocumentService.class), mock(MetadataPostProcessor.class), mock(DocumentDeleteService.class),
                mock(BlankDocumentGenerator.class), mock(StorageQuotaService.class));
        Set<Path> before = archives();
        var started = new CountDownLatch(1);
        var created = new AtomicReference<Path>();
        Function<ZipArchiveOutputStream, Mono<Void>> writer = stream -> {
            try { created.set(archives().stream().filter(p -> !before.contains(p)).findFirst().orElseThrow()); }
            catch (Exception e) { return Mono.error(e); }
            started.countDown();
            return Mono.never();
        };
        Mono<Resource> zip = ReflectionTestUtils.invokeMethod(service, "createZip", writer);
        var subscription = zip.subscribe();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        subscription.dispose();
        for (int i = 0; i < 100 && Files.exists(created.get()); i++) Thread.sleep(10);
        assertFalse(Files.exists(created.get()), "cancel must clean the unfinished archive");
    }

    private static Set<Path> archives() throws Exception {
        try (var files = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return files.filter(p -> p.getFileName().toString().startsWith("openfilz-download-"))
                    .collect(Collectors.toSet());
        }
    }
}
