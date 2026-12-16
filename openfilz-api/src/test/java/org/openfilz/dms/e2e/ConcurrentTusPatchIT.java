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
class ConcurrentTusPatchIT extends TestContainersBaseConfig {
    @Autowired org.openfilz.dms.service.TusUploadService service;
    ConcurrentTusPatchIT(WebTestClient client, JacksonJsonEncoder encoder) { super(client, encoder); }
    @Test void onlyOnePatchAtTheSameOffsetIsAccepted() {
        String id = service.createUpload(3L, "filename cmFjZS50eHQ=").block();
        try {
            var result = Flux.range(0, 2).flatMap(i -> service.uploadChunk(id, 0L,
                    Flux.just(org.springframework.core.io.buffer.DefaultDataBufferFactory.sharedInstance.wrap(new byte[]{1,2,3})))
                    .map(offset -> true).onErrorReturn(org.openfilz.dms.exception.TusUploadException.class, false), 2)
                    .collectList().block(Duration.ofSeconds(20));
            assertEquals(1, result.stream().filter(Boolean::booleanValue).count());
            assertEquals(1, result.stream().filter(v -> !v).count());
            assertEquals(3L, service.getUploadOffset(id).block());
        } finally { service.cancelUpload(id).block(); }
    }
}
