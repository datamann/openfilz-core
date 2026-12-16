package org.openfilz.dms.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import java.util.concurrent.atomic.AtomicBoolean;

/** Enqueued in the document transaction; physical deletion only observes committed jobs. */
@Service
@RequiredArgsConstructor
@Slf4j
public class StorageCleanupService {
    private final DatabaseClient databaseClient;
    private final StorageService storageService;
    private final TransactionalOperator tx;
    private final AtomicBoolean running = new AtomicBoolean();

    public Mono<Void> enqueue(String storagePath) {
        if (storagePath == null) return Mono.empty();
        return databaseClient.sql("INSERT INTO storage_cleanup(storage_path) VALUES (:path) ON CONFLICT DO NOTHING")
                .bind("path", storagePath).then();
    }

    public Mono<Void> cleanupBatch() {
        return databaseClient.sql("""
                SELECT storage_path FROM storage_cleanup
                ORDER BY requested_at LIMIT 100 FOR UPDATE SKIP LOCKED
                """)
                .map(row -> row.get("storage_path", String.class)).all()
                .concatMap(path -> databaseClient.sql("SELECT EXISTS (SELECT 1 FROM documents WHERE storage_path = :path) AS held")
                        .bind("path", path).map(row -> row.get("held", Boolean.class)).one()
                        .flatMap(held -> held ? Mono.empty() :
                                storageService.deleteFile(path)
                                        .then(databaseClient.sql("DELETE FROM storage_cleanup WHERE storage_path = :path")
                                                .bind("path", path).then())
                                        .onErrorResume(error -> {
                                            log.warn("Storage cleanup will retry {}: {}", path, error.toString());
                                            return Mono.empty();
                                        })))
                .then().as(tx::transactional);
    }

    @Scheduled(fixedDelayString = "${openfilz.storage-cleanup.interval:PT1M}")
    public void runCleanup() {
        if (!running.compareAndSet(false, true)) return;
        cleanupBatch().doFinally(signal -> running.set(false))
                .subscribe(null, error -> log.warn("Storage cleanup failed; jobs retained for retry", error));
    }
}
