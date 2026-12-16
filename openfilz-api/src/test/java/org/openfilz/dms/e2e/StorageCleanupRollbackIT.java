package org.openfilz.dms.e2e;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.enums.DocumentType;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.service.*;
import org.openfilz.dms.dto.request.DeleteRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class StorageCleanupRollbackIT extends TestContainersBaseConfig {
    @Autowired DocumentDAO dao;
    @Autowired DocumentService documents;
    @Autowired StorageService storage;
    @Autowired StorageCleanupService cleanup;
    @Autowired TransactionalOperator tx;
    StorageCleanupRollbackIT(WebTestClient client, JacksonJsonEncoder encoder) { super(client, encoder); }
    @Test void rollbackPreservesContentAndSuccessfulDeleteEventuallyReclaimsIt() {
        String path = UUID.randomUUID() + "#rollback.txt";
        storage.saveData(path, Flux.just(DefaultDataBufferFactory.sharedInstance.wrap(new byte[]{1,2,3}))).block();
        var doc = dao.create(Document.builder().type(DocumentType.FILE).name("rollback.txt")
                .storagePath(path).size(3L).createdBy("cleanup-test").build()).block();
        var request = new DeleteRequest(List.of(doc.getId()));
        StepVerifier.create(documents.deleteFiles(request)
                        .then(Mono.error(new IllegalStateException("forced rollback"))).as(tx::transactional))
                .expectErrorMessage("forced rollback").verify();
        cleanup.cleanupBatch().block();
        assertTrue(storage.loadFile(path).block().exists());
        assertNotNull(dao.findById(doc.getId(), org.openfilz.dms.enums.AccessType.RO).block());
        documents.deleteFiles(request).block();
        cleanup.cleanupBatch().block();
        StepVerifier.create(storage.loadFile(path)).expectError().verify();
    }
}
