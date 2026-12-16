package org.openfilz.dms.e2e;
import org.junit.jupiter.api.Test;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.enums.DocumentType;
import org.openfilz.dms.exception.UserQuotaExceededException;
import org.openfilz.dms.repository.DocumentDAO;
import org.openfilz.dms.repository.DocumentRepository;
import org.openfilz.dms.service.quota.StorageQuotaService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
@org.testcontainers.junit.jupiter.Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ConcurrentQuotaIT extends TestContainersBaseConfig {
    @Autowired DocumentDAO dao;
    @Autowired DocumentRepository repository;
    @Autowired StorageQuotaService quota;
    ConcurrentQuotaIT(WebTestClient client, JacksonJsonEncoder encoder) { super(client, encoder); }
    private reactor.core.publisher.Mono<Document> save(boolean direct, Document document) {
        return direct ? repository.save(document) : dao.create(document);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void concurrentInsertsCannotBothConsumeTheLastMegabyte(boolean directRepository) {
        String owner = "quota-race-" + UUID.randomUUID();
        quota.setUserQuota(owner, 1).block();
        try {
            var result = Flux.range(0, 2).flatMap(i -> save(directRepository, Document.builder()
                    .name("race-" + i).type(DocumentType.FILE).size(768L * 1024)
                    .storagePath(UUID.randomUUID().toString()).createdBy(owner).build())
                    .map(doc -> true).onErrorReturn(UserQuotaExceededException.class, false), 2)
                    .collectList().block(Duration.ofSeconds(20));
            assertEquals(1, result.stream().filter(Boolean::booleanValue).count());
            assertEquals(1, result.stream().filter(v -> !v).count());
        } finally {
            repository.findAll().filter(d -> owner.equals(d.getCreatedBy()))
                    .flatMap(repository::delete).then().block();
            quota.clearUserQuota(owner).block();
        }
    }
}
