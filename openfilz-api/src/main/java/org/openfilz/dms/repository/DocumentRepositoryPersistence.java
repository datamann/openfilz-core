package org.openfilz.dms.repository;
import org.openfilz.dms.entity.Document;
import reactor.core.publisher.Mono;
/** Explicit transaction boundary for every document save. */
public interface DocumentRepositoryPersistence<T> {
    <S extends T> Mono<S> save(S document);
    <S extends T> reactor.core.publisher.Flux<S> saveAll(Iterable<S> documents);
    <S extends T> reactor.core.publisher.Flux<S> saveAll(org.reactivestreams.Publisher<S> documents);
}
