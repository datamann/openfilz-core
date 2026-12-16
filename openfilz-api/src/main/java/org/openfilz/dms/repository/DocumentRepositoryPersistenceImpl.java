package org.openfilz.dms.repository;
import lombok.RequiredArgsConstructor;
import org.openfilz.dms.entity.Document;
import org.openfilz.dms.service.quota.DocumentQuotaWriteGuard;
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
/** Repository fragments take precedence over the default save implementation. */
@RequiredArgsConstructor
public class DocumentRepositoryPersistenceImpl<T> implements DocumentRepositoryPersistence<T> {
    private final R2dbcEntityTemplate template;
    private final DocumentQuotaWriteGuard guard;
    @Override
    public <S extends T> Mono<S> save(S document) {
        return guard.withLock(() -> ((Document) document).getId() == null ? template.insert(document) : template.update(document));
    }
    @Override
    public <S extends T> Flux<S> saveAll(Iterable<S> documents) {
        return Flux.fromIterable(documents).concatMap(this::save);
    }
    @Override
    public <S extends T> Flux<S> saveAll(org.reactivestreams.Publisher<S> documents) {
        return Flux.from(documents).concatMap(this::save);
    }
}
