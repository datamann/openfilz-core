package org.openfilz.dms.e2e;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.core.publisher.Flux;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class ConcurrentFolderMoveIT extends TestContainersBaseConfig {
    @Autowired org.openfilz.dms.service.DocumentService service;
    @Autowired org.openfilz.dms.repository.DocumentRepository repository;
    ConcurrentFolderMoveIT(WebTestClient client, JacksonJsonEncoder encoder) { super(client, encoder); }
    @Test void oppositeMovesCannotCreateACycle() {
        var a = service.createFolder(new org.openfilz.dms.dto.request.CreateFolderRequest("a-" + UUID.randomUUID(), null)).block().id();
        var b = service.createFolder(new org.openfilz.dms.dto.request.CreateFolderRequest("b-" + UUID.randomUUID(), null)).block().id();
        try {
            var result = Flux.merge(
                    service.moveFolders(new org.openfilz.dms.dto.request.MoveRequest(List.of(a), b, false))
                            .thenReturn(true).onErrorReturn(org.openfilz.dms.exception.OperationForbiddenException.class, false),
                    service.moveFolders(new org.openfilz.dms.dto.request.MoveRequest(List.of(b), a, false))
                            .thenReturn(true).onErrorReturn(org.openfilz.dms.exception.OperationForbiddenException.class, false))
                    .collectList().block(Duration.ofSeconds(20));
            assertEquals(1, result.stream().filter(Boolean::booleanValue).count());
            assertEquals(1, result.stream().filter(v -> !v).count());
        } finally { repository.deleteAllById(List.of(a, b)).block(); }
    }
}
