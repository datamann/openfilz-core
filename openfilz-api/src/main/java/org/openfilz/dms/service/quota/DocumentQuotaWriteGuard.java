package org.openfilz.dms.service.quota;

import lombok.RequiredArgsConstructor;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.enums.DocumentType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import java.util.function.Supplier;

/** Last quota check and document persistence share a database lock until commit. */
@Component
@lombok.extern.slf4j.Slf4j
@RequiredArgsConstructor
public class DocumentQuotaWriteGuard {
    private final DatabaseClient databaseClient;
    private final ObjectProvider<StorageQuotaService> quotas;
    private final TransactionalOperator tx;

    protected Mono<Void> acquireLock() {
        // Share the audit lock: acquiring a second global lock after an audit entry can deadlock.
        return databaseClient.sql("SELECT pg_advisory_xact_lock(1)").then();
    }

    public <T> Mono<T> withLock(Supplier<Mono<T>> action) {
        return Mono.defer(this::acquireLock).then(Mono.defer(action)).as(tx::transactional);
    }

    /** Called inside the repository save transaction, after the shared lock has been acquired. */
    public Mono<Void> check(Document document) {
        log.debug("Quota persistence check for {} ({}, active={})", document.getCreatedBy(), document.getType(), document.getActive());
        if (document.getType() != DocumentType.FILE || !Boolean.TRUE.equals(document.getActive())) return Mono.empty();
        return Mono.defer(this::acquireLock).then(currentActiveSize(document)).flatMap(oldSize -> {
            long size = document.getSize() == null ? 0L : document.getSize();
            long growth = size - oldSize;
            log.debug("Quota persistence growth for {}: {}", document.getCreatedBy(), growth);
            if (growth <= 0) return Mono.empty();
            StorageQuotaService quota = quotas.getObject();
            String owner = document.getCreatedBy() == null ? "anonymousUser" : document.getCreatedBy();
            return quota.checkFileSize(document.getName(), size)
                    .then(Mono.defer(() -> quota.checkStorageForUser(owner, growth)));
        });
    }

    protected Mono<Long> currentActiveSize(Document document) {
        if (document.getId() == null) return Mono.just(0L);
        return databaseClient.sql("SELECT coalesce(size, 0) AS size FROM documents WHERE id = :id AND active = true")
                .bind("id", document.getId()).map(row -> row.get("size", Long.class)).one().defaultIfEmpty(0L);
    }
}
